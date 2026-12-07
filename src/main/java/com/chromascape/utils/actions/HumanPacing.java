package com.chromascape.utils.actions;

import java.security.SecureRandom;
import java.util.Random;
import java.util.function.LongSupplier;

/**
 * Decides how long a person pauses: between steps, between tasks, and away from the game. One
 * instance lasts one script run, so its traits stay fixed within a session and differ between
 * sessions.
 *
 * <p>Fixed-rate breaks are easy to spot: an AFK of 1-4 minutes after every inventory, or a 1%
 * chance of a break after every action. Statistically both are memoryless and the same all session.
 * People are not. This models three things on top of each other:
 *
 * <ul>
 *   <li><b>Moods.</b> Attention comes in spells. {@link Mood#FOCUSED} spells are bursts of quick
 *       reactions with almost no idling between tasks. {@link Mood#STEADY} is ordinary play. In
 *       {@link Mood#DISTRACTED} spells the player is mostly doing something else, with long idles
 *       and slow, hesitant reactions. Each spell lasts minutes (log-normally distributed) before
 *       the next mood is drawn, so fast and slow stretches cluster instead of alternating at
 *       random.
 *   <li><b>Fatigue.</b> Over the session reactions slow down, idles lengthen and distracted spells
 *       grow more likely. The first few minutes are a little slow too, while the player settles in.
 *   <li><b>Absences.</b> Every so often, at an irregular interval that shortens with fatigue, the
 *       player is away for 5-20 minutes or so (food, phone, a cup of tea).
 * </ul>
 *
 * <p>Each session also draws its own traits: overall speed, how readily the player drifts off and
 * how quickly they tire. Durations come from log-normal mixtures rather than uniform ranges, so
 * there are no hard floors or ceilings for a histogram to show.
 *
 * <p>Scripts with a natural pause between tasks (banking scripts) call {@link #idleAfterTask()}.
 * Scripts that just repeat an action call {@link #scheduledBreak()} each cycle. {@link
 * com.chromascape.base.BaseScript} does the latter for every script by default and carries out the
 * breaks.
 */
public class HumanPacing {

  /** How attentive the player is during a spell of play. */
  public enum Mood {
    /** Quick reactions, banks as soon as an inventory is done. */
    FOCUSED(0.82, 0.5, 0.4, 10),
    /** Ordinary play. */
    STEADY(1.0, 1.0, 1.0, 18),
    /** Mostly doing something else; long idles and hesitant reactions. */
    DISTRACTED(1.25, 1.8, 2.0, 12);

    /** Multiplier on reaction times. */
    final double tempo;

    /** Multiplier on the chance of a hesitation. */
    final double hesitancy;

    /** Multiplier on the chance of a lapse of several seconds. */
    final double lapses;

    /** Median length of a spell, in minutes. */
    final double medianMinutes;

    Mood(double tempo, double hesitancy, double lapses, double medianMinutes) {
      this.tempo = tempo;
      this.hesitancy = hesitancy;
      this.lapses = lapses;
      this.medianMinutes = medianMinutes;
    }
  }

  /** What kind of break a pause is, which decides what the cursor does meanwhile. */
  public enum BreakKind {
    /** Noticed the task finished and carried on: a few seconds. */
    NOTICE,
    /** Looked away briefly: a quarter of a minute or so. */
    GLANCE,
    /** Did something else for a while: about a minute. */
    SHORT,
    /** Busy elsewhere: a few minutes. */
    LONG,
    /** Left the computer: many minutes, longer than the game's idle logout. */
    AWAY
  }

  /**
   * A break to take.
   *
   * @param kind what kind of break
   * @param millis how long, in milliseconds
   */
  public record Break(BreakKind kind, long millis) {
    @Override
    public String toString() {
      return kind.name().toLowerCase(java.util.Locale.ROOT)
          + " "
          + Math.round(millis / 1000.0)
          + "s";
    }
  }

  private static final long MINUTE = 60_000;

  /** No absence before this far into the session. */
  private static final long FIRST_AWAY_AFTER = 20 * MINUTE;

  private final Random rng;

  private final LongSupplier clock;

  private final long start;

  /** Personal speed: above 1 reacts slower than average. */
  private final double speed;

  /** How readily this player drifts off: scales idle lengths and the weight of long idles. */
  private final double afkLean;

  /** Minutes of play to grow about two thirds tired. */
  private final double staminaMinutes;

  private Mood mood;

  private long moodUntil;

  private long nextAway;

  /** When the next absence was first planned; deferring it never goes far past this. */
  private long awayPlanned;

  private long nextPause;

  /** Creates a pacing model with fresh, securely seeded traits, starting now. */
  public HumanPacing() {
    this(new Random(new SecureRandom().nextLong()), System::currentTimeMillis);
  }

  /**
   * Creates a pacing model with the given random source and clock. Intended for tests and
   * simulations.
   *
   * @param rng the random source
   * @param clock the current time in milliseconds
   */
  public HumanPacing(Random rng, LongSupplier clock) {
    this.rng = rng;
    this.clock = clock;
    this.start = clock.getAsLong();
    this.speed = logNormal(1.0, 0.1);
    this.afkLean = logNormal(1.0, 0.22);
    this.staminaMinutes = logNormal(150, 0.25);
    this.mood = pick(new Mood[] {Mood.FOCUSED, Mood.STEADY, Mood.DISTRACTED}, 0.5, 0.4, 0.1);
    this.moodUntil = start + spellLength(mood);
    this.nextAway = start + FIRST_AWAY_AFTER + awayInterval();
    this.awayPlanned = nextAway;
    this.nextPause = start + pauseInterval();
  }

  // ---------------------------------------------------------------------------------------------
  // State
  // ---------------------------------------------------------------------------------------------

  /**
   * The current mood, moving on to the next spell if this one has run its course.
   *
   * @return the mood now
   */
  public Mood mood() {
    long now = clock.getAsLong();
    while (now >= moodUntil) {
      mood = nextMood(mood);
      moodUntil += spellLength(mood);
    }
    return mood;
  }

  /**
   * How tired the player is: 0 at the start, rising towards 1 over a few hours.
   *
   * @return fatigue, from 0 to 1
   */
  public double fatigue() {
    double minutes = (clock.getAsLong() - start) / (double) MINUTE;
    return 1 - Math.exp(-minutes / staminaMinutes);
  }

  /**
   * How slowly the player reacts right now, relative to an average player: personal speed, mood,
   * fatigue and settling in.
   *
   * @return a multiplier on reaction times, about 0.7-1.8
   */
  public double tempo() {
    double minutes = (clock.getAsLong() - start) / (double) MINUTE;
    double warmUp = 1 + 0.15 * Math.exp(-minutes / 4);
    return speed * mood().tempo * (1 + 0.3 * fatigue()) * warmUp;
  }

  // ---------------------------------------------------------------------------------------------
  // Short waits
  // ---------------------------------------------------------------------------------------------

  /**
   * A reaction delay between two steps of a task: about half a second, quicker when focused and
   * fresh. Now and then a hesitation of a second or two, and rarely a lapse of several seconds
   * (reading chat, glancing at another screen), both more often when distracted or tired.
   *
   * @return the delay in milliseconds
   */
  public long reactionMillis() {
    Mood m = mood();
    double f = fatigue();
    double tempo = tempo();
    double r = rng.nextDouble();
    double lapse = 0.004 * m.lapses * (1 + 2 * f);
    double hesitate = 0.035 * m.hesitancy * (1 + f);
    if (r < lapse) {
      return Math.round(logNormal(6_000, 0.55) * tempo);
    }
    if (r < lapse + hesitate) {
      return Math.round(logNormal(1_700, 0.4) * tempo);
    }
    double sigma = m == Mood.DISTRACTED ? 0.42 : 0.33;
    return Math.round(150 + logNormal(320, sigma) * tempo);
  }

  /**
   * A duration between {@code min} and {@code max}, for waits whose bounds matter (a poll, a settle
   * before a click). The draw is logit-normal, so it tapers off towards both ends instead of
   * stopping at them like a uniform draw, and leans towards {@code min} while the player is quick
   * and towards {@code max} while slow.
   *
   * @param min the shortest duration
   * @param max the longest duration
   * @return a duration in {@code [min, max]}
   */
  public long between(long min, long max) {
    return between(min, max, Math.log(tempo()) * 1.6, rng);
  }

  /**
   * A duration between {@code min} and {@code max} with no pacing model: centred, tapering towards
   * both ends.
   *
   * @param min the shortest duration
   * @param max the longest duration
   * @param rng the random source
   * @return a duration in {@code [min, max]}
   */
  public static long between(long min, long max, Random rng) {
    return between(min, max, 0, rng);
  }

  private static long between(long min, long max, double lean, Random rng) {
    if (max <= min) {
      return min;
    }
    double z = Math.max(-1.6, Math.min(1.6, lean)) + 0.85 * rng.nextGaussian();
    double u = 1 / (1 + Math.exp(-z));
    return min + Math.round(u * (max - min));
  }

  // ---------------------------------------------------------------------------------------------
  // Breaks
  // ---------------------------------------------------------------------------------------------

  /**
   * The idle after a task finishes, e.g. after an inventory is made and before banking. When
   * focused this is usually a few seconds; when distracted usually minutes. Sometimes it is a long
   * absence instead.
   *
   * @return the break to take; never {@code null}
   */
  public Break idleAfterTask() {
    long now = clock.getAsLong();
    if (now >= nextAway) {
      return away(now);
    }
    Mood m = mood();
    double drift = afkLean * (1 + 0.6 * fatigue());
    double[] w =
        switch (m) {
          case FOCUSED -> new double[] {0.78, 0.14, 0.05 * drift, 0.03 * drift};
          case STEADY -> new double[] {0.30, 0.25, 0.27 * drift, 0.18 * drift};
          case DISTRACTED -> new double[] {0.08, 0.14, 0.30 * drift, 0.48 * drift};
        };
    BreakKind kind =
        pick(
            new BreakKind[] {BreakKind.NOTICE, BreakKind.GLANCE, BreakKind.SHORT, BreakKind.LONG},
            w);
    Break b = new Break(kind, length(kind));
    if (kind == BreakKind.SHORT || kind == BreakKind.LONG) {
      // A real break between tasks also counts as the pause a repetitive script would take
      nextPause = Math.max(nextPause, now + b.millis() + pauseInterval());
    }
    if (kind == BreakKind.LONG) {
      deferAway(now + b.millis());
    }
    return b;
  }

  /**
   * A break for a script with no natural pause between tasks, if one is due: called once per cycle,
   * it returns a break every few minutes (more often when distracted or tired), and {@code null}
   * the rest of the time. Breaks come at irregular, mood-dependent intervals rather than as a fixed
   * chance per action.
   *
   * @return the break to take, or {@code null} to carry on
   */
  public Break scheduledBreak() {
    long now = clock.getAsLong();
    if (now >= nextAway) {
      return away(now);
    }
    if (now < nextPause) {
      return null;
    }
    Mood m = mood();
    double drift = afkLean * (1 + 0.6 * fatigue());
    double[] w =
        switch (m) {
          case FOCUSED -> new double[] {0.75, 0.22 * drift, 0.03 * drift};
          case STEADY -> new double[] {0.55, 0.35 * drift, 0.10 * drift};
          case DISTRACTED -> new double[] {0.30, 0.45 * drift, 0.25 * drift};
        };
    BreakKind kind = pick(new BreakKind[] {BreakKind.GLANCE, BreakKind.SHORT, BreakKind.LONG}, w);
    Break b = new Break(kind, length(kind));
    nextPause = now + b.millis() + pauseInterval();
    if (kind == BreakKind.LONG) {
      deferAway(now + b.millis());
    }
    return b;
  }

  /**
   * Someone just back from a break does not usually leave again at once: puts the next absence off
   * for a while, but never more than half an hour past when it was planned, or frequent idles would
   * put it off for ever.
   */
  private void deferAway(long back) {
    long deferred = Math.max(nextAway, back + Math.round(logNormal(10 * MINUTE, 0.4)));
    nextAway = Math.min(deferred, Math.max(nextAway, awayPlanned + 30 * MINUTE));
  }

  /** A long absence, after which the player often comes back refreshed. */
  private Break away(long now) {
    long ms = Math.min(25 * MINUTE, length(BreakKind.AWAY));
    long back = now + ms;
    nextAway = back + awayInterval();
    awayPlanned = nextAway;
    nextPause = back + pauseInterval();
    mood = pick(new Mood[] {Mood.FOCUSED, Mood.STEADY, Mood.DISTRACTED}, 0.55, 0.35, 0.10);
    moodUntil = back + spellLength(mood);
    return new Break(BreakKind.AWAY, ms);
  }

  private long length(BreakKind kind) {
    double lean = Math.sqrt(afkLean);
    double ms =
        switch (kind) {
          case NOTICE -> 700 + logNormal(2_000, 0.55) * tempo();
          case GLANCE -> logNormal(13_000, 0.5) * lean;
          case SHORT -> logNormal(45_000, 0.45) * lean;
          case LONG -> logNormal(160_000, 0.35) * lean;
          case AWAY -> 3 * MINUTE + logNormal(6 * MINUTE, 0.5) * afkLean;
        };
    return Math.round(ms);
  }

  // ---------------------------------------------------------------------------------------------
  // Spells and intervals
  // ---------------------------------------------------------------------------------------------

  private Mood nextMood(Mood from) {
    double f = fatigue();
    return switch (from) {
      case FOCUSED -> pick(new Mood[] {Mood.STEADY, Mood.DISTRACTED}, 0.65, 0.35 * (1 + f));
      case STEADY -> pick(
          new Mood[] {Mood.FOCUSED, Mood.DISTRACTED}, 0.45 * (1 - 0.6 * f), 0.55 * (1 + 0.6 * f));
      case DISTRACTED -> pick(new Mood[] {Mood.FOCUSED, Mood.STEADY}, 0.35 * (1 - 0.5 * f), 0.65);
    };
  }

  private long spellLength(Mood m) {
    double minutes = logNormal(m.medianMinutes, 0.5);
    if (m == Mood.DISTRACTED) {
      minutes *= afkLean;
    }
    return Math.round(Math.max(1.5, minutes) * MINUTE);
  }

  /** Time between long absences: about an hour when fresh, sooner when tired. */
  private long awayInterval() {
    return Math.round(logNormal(55 * MINUTE, 0.4) / (afkLean * (1 + 0.8 * fatigue())));
  }

  /** Time between breaks of a repetitive script, by mood. */
  private long pauseInterval() {
    double median =
        switch (mood) {
          case FOCUSED -> 9 * MINUTE;
          case STEADY -> 5 * MINUTE;
          case DISTRACTED -> 2.5 * MINUTE;
        };
    return Math.round(logNormal(median, 0.6) / (1 + 0.5 * fatigue()));
  }

  // ---------------------------------------------------------------------------------------------
  // Sampling
  // ---------------------------------------------------------------------------------------------

  private double logNormal(double median, double sigma) {
    return median * Math.exp(sigma * rng.nextGaussian());
  }

  private <T> T pick(T[] options, double... weights) {
    double total = 0;
    for (double w : weights) {
      total += w;
    }
    double r = rng.nextDouble() * total;
    for (int i = 0; i < options.length; i++) {
      r -= weights[i];
      if (r <= 0) {
        return options[i];
      }
    }
    return options[options.length - 1];
  }
}
