package com.chromascape.base;

import com.chromascape.controller.Controller;
import com.chromascape.utils.actions.HumanPacing;
import com.chromascape.utils.actions.HumanPacing.Break;
import com.chromascape.utils.actions.HumanPacing.BreakKind;
import com.chromascape.utils.actions.HumanTarget;
import com.chromascape.utils.core.input.InputClock;
import com.chromascape.utils.core.runtime.exception.ScriptStoppedException;
import com.chromascape.utils.core.screen.window.ScreenManager;
import com.chromascape.utils.core.state.BotState;
import com.chromascape.utils.core.state.StateManager;
import com.chromascape.utils.core.statistics.StatisticsManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.security.SecureRandom;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Abstract base class representing a generic automation script with lifecycle management.
 *
 * <p>Provides a timed execution framework where the script runs cycles until the script is stopped
 * externally.
 *
 * <p>Manages the underlying Controller instance. Subclasses should override {@link #cycle()} to
 * define the script's main logic.
 *
 * <p>Every script is paced by a {@link HumanPacing} model: {@link #waitRandomMillis} leans towards
 * its shorter or longer end with the player's mood and fatigue, and between cycles the script takes
 * irregular breaks (see {@link #betweenCycles()}). Override {@link #takesScheduledBreaks()} to turn
 * the breaks off, e.g. for a one-off or diagnostic script.
 */
public abstract class BaseScript {
  private final Controller controller;
  private static final Logger logger = LogManager.getLogger(BaseScript.class);
  private volatile boolean running = true;
  private Thread scriptThread;
  private boolean initialised = false;

  /** The pacing of the script running on this thread, for the static wait helpers. */
  private static final ThreadLocal<HumanPacing> CURRENT_PACING = new ThreadLocal<>();

  /** Keep the gap between clicks or key presses under the game's 5 minute idle logout. */
  protected static final long MAX_IDLE_MS = 270_000;

  protected final Random rng = new Random(new SecureRandom().nextLong());

  protected final HumanTarget target = new HumanTarget();

  protected final HumanPacing pacing = new HumanPacing();

  /** Constructs a BaseScript. */
  public BaseScript() {
    controller = new Controller();
  }

  /**
   * Runs the script lifecycle.
   *
   * <p>Initializes the controller, logs start and stop events, then continuously invokes the {@link
   * #cycle()} method until the script is stopped. Checks for thread interruption and stops
   * gracefully if detected.
   *
   * <p>This method blocks until completion.
   */
  public final void run() {
    scriptThread = Thread.currentThread();
    CURRENT_PACING.set(pacing);
    controller.init();
    StatisticsManager.reset();

    try {
      while (running) {
        StatisticsManager.incrementCycles();
        if (Thread.currentThread().isInterrupted()) {
          logger.info("Thread interrupted, exiting.");
          break;
        }
        try {
          if (!initialised) {
            onFirstCycle();
            initialised = true;
          }
          cycle();
          if (running) {
            betweenCycles();
          }
        } catch (ScriptStoppedException e) {
          logger.error("Cycle interrupted: {}", e.getMessage());
          break;
        } catch (Exception e) {
          StateManager.setState(BotState.ERROR);
          logger.error("Exception in cycle: {}, {}", e.getMessage(), e.getStackTrace());
          break;
        }
      }
    } finally {
      logger.info("Stopping and cleaning up.");
      CURRENT_PACING.remove();
      controller.shutdown();
    }
    logger.info("Finished running script.");
  }

  /**
   * Will run operations on the first cycle and then never again. Useful for initialising data such
   * as custom zones, or for setup actions.
   */
  protected void onFirstCycle() {
    // override this
  }

  /**
   * Stops the script execution by interrupting the script thread.
   *
   * <p>Can be called externally (e.g., via UI controls or programmatically) to request an immediate
   * stop of the running script. If the script is already stopped, this method does nothing.
   */
  public void stop() {
    if (!running) {
      return;
    }
    logger.info("Stop requested");
    running = false;

    // Interrupt the script thread instead of throwing exception
    if (scriptThread != null) {
      scriptThread.interrupt();
    }
  }

  /**
   * Pauses the current thread for the specified number of milliseconds.
   *
   * <p>If the sleep is interrupted, this method throws ScriptStoppedException to enable immediate
   * stopping.
   *
   * @param ms the duration to sleep in milliseconds
   * @throws ScriptStoppedException if the thread is interrupted during sleep
   */
  public static void waitMillis(long ms) {
    StateManager.setState(BotState.WAITING);
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt(); // Restore interrupt status
      throw new ScriptStoppedException();
    }
  }

  /**
   * Pauses the current thread for a random duration between {@code min} and {@code max}
   * milliseconds (inclusive).
   *
   * <p>The duration is not uniform: it tapers off towards both ends, and on a script's thread it
   * leans towards {@code min} while the player is focused and fresh and towards {@code max} while
   * distracted or tired (see {@link HumanPacing#between}). It never leaves the range.
   *
   * @param min the minimum number of milliseconds to sleep (inclusive)
   * @param max the maximum number of milliseconds to sleep (inclusive)
   * @throws IllegalArgumentException if {@code min} is greater than {@code max}
   * @throws ScriptStoppedException if the thread is interrupted during sleep
   */
  public static void waitRandomMillis(long min, long max) throws ScriptStoppedException {
    if (min > max) {
      throw new IllegalArgumentException("min must be less than or equal to max");
    }
    HumanPacing pacing = CURRENT_PACING.get();
    waitMillis(
        pacing != null
            ? pacing.between(min, max)
            : HumanPacing.between(min, max, ThreadLocalRandom.current()));
  }

  /**
   * Checks if the current thread has been interrupted and throws ScriptStoppedException if so. Call
   * this method frequently in your cycle implementation, especially in loops.
   *
   * @throws ScriptStoppedException if the thread has been interrupted
   */
  public static void checkInterrupted() throws ScriptStoppedException {
    if (Thread.currentThread().isInterrupted()) {
      throw new ScriptStoppedException();
    }
  }

  /**
   * The core logic of the script.
   *
   * <p>This method is called repeatedly in a loop by {@link #run()} for the specified duration.
   * Subclasses must override this method to implement their specific bot behavior.
   *
   * <p>Note: This method is called synchronously on the running thread. Use the provided sleep
   * methods and call {@link #checkInterrupted()} frequently to enable immediate stopping.
   */
  protected void cycle() {
    // override this
  }

  // ---------------------------------------------------------------------------------------------
  // Human pacing and breaks
  // ---------------------------------------------------------------------------------------------

  /**
   * Runs after every cycle. By default takes a break when {@link HumanPacing#scheduledBreak()} says
   * one is due, if {@link #takesScheduledBreaks()}. Scripts that pace their own breaks between
   * tasks override this.
   */
  protected void betweenCycles() {
    if (!takesScheduledBreaks()) {
      return;
    }
    Break b = pacing.scheduledBreak();
    if (b != null) {
      takeBreak(b);
    }
  }

  /**
   * Whether {@link #betweenCycles()} takes breaks. Override to return {@code false} for scripts
   * that should run without them, e.g. a screenshot or a diagnostic.
   *
   * @return {@code true} by default
   */
  protected boolean takesScheduledBreaks() {
    return true;
  }

  /**
   * A human reaction delay between two steps: usually around half a second, varying with mood and
   * fatigue, occasionally a hesitation or a lapse of several seconds.
   */
  protected void reactionPause() {
    waitMillis(pacing.reactionMillis());
  }

  /**
   * Takes a break: leaves the cursor still, nudges it, or moves it off the client, depending on the
   * break's length. Breaks longer than the game's idle logout are split by a {@link #checkIn()}, as
   * when someone comes back for a moment before leaving again.
   *
   * @param b the break, e.g. from {@link HumanPacing#idleAfterTask()}
   */
  protected void takeBreak(Break b) {
    if (b.kind() != BreakKind.NOTICE) {
      logger.info(
          "Break: {} ({} mood)", b, pacing.mood().name().toLowerCase(java.util.Locale.ROOT));
    }
    long end = System.currentTimeMillis() + b.millis();
    double r = rng.nextDouble();
    switch (b.kind()) {
      case NOTICE -> {}
      case GLANCE -> {
        if (r < 0.3) {
          waitRandomMillis(300, 2500);
          driftWithinGame();
        }
      }
      case SHORT -> {
        waitRandomMillis(800, 5000);
        if (r < 0.4) {
          moveOffWindow();
        } else if (r < 0.75) {
          driftWithinGame();
        }
      }
      case LONG, AWAY -> {
        // Leave the cursor where it is for a moment before wandering off
        waitRandomMillis(1500, 6000);
        if (r < 0.7) {
          moveOffWindow();
        } else if (r < 0.9) {
          driftWithinGame();
        }
      }
      default -> {}
    }
    while (true) {
      long remaining = end - System.currentTimeMillis();
      if (remaining <= 0) {
        return;
      }
      // Come back before the idle logout, at a different point each time
      long budget = MAX_IDLE_MS - InputClock.sinceLastMillis();
      long checkInAt =
          pacing.between(Math.max(1_000, budget / 2), Math.max(1_000, budget - 15_000));
      if (remaining <= budget - 10_000) {
        waitMillis(remaining);
        return;
      }
      waitMillis(Math.max(0, checkInAt));
      checkIn();
    }
  }

  /**
   * A brief return during a long break that clicks or presses something harmless so the game does
   * not log out for idling. By default opens the skills tab, as if checking progress, then the
   * inventory tab again; with neither tab mapped it taps the Up arrow (camera pitch) instead.
   */
  protected void checkIn() {
    logger.info("Checking in to stay logged in");
    Rectangle skills = controller.zones().getCtrlPanel().get("skillsTab");
    Rectangle inventory = controller.zones().getCtrlPanel().get("inventoryTab");
    if (skills != null && inventory != null) {
      click("skillsTab", skills);
      waitMillis(pacing.reactionMillis() + pacing.between(800, 4000));
      click("inventoryTab", inventory);
    } else {
      pressKey(java.awt.event.KeyEvent.VK_UP);
    }
    waitRandomMillis(1000, 3000);
    if (rng.nextDouble() < 0.6) {
      moveOffWindow();
    }
  }

  /** Moves to a human-chosen point in {@code rect} and left-clicks it. */
  protected void click(String key, Rectangle rect) {
    Point from = controller.mouse().getCurrentPosition();
    Point p = target.pick(key, rect, from);
    controller.mouse().moveTo(p, target.speedFor(from, p));
    waitRandomMillis(40, 160); // settle before pressing
    controller.mouse().leftClick();
  }

  /** Presses and releases a key, with a human-length hold. */
  protected void pressKey(int keyCode) {
    controller.keyboard().sendKeyDown(keyCode);
    waitRandomMillis(60, 130);
    controller.keyboard().sendKeyRelease(keyCode);
  }

  /** Moves the cursor just outside the client, as when switching to another window. */
  protected void moveOffWindow() {
    Rectangle w = ScreenManager.getWindowBounds();
    Point p =
        switch (rng.nextInt(3)) {
          case 0 -> new Point(w.width + 15 + rng.nextInt(120), rng.nextInt(w.height));
          case 1 -> new Point(rng.nextInt(w.width), w.height + 15 + rng.nextInt(80));
          default -> new Point(rng.nextInt(w.width), -15 - rng.nextInt(60));
        };
    Point from = controller.mouse().getCurrentPosition();
    controller.mouse().moveTo(p, target.speedFor(from, p));
    // Switching to another window takes focus away from the client shortly after
    waitRandomMillis(200, 900);
    controller.mouse().releaseFocus();
  }

  /** Small idle drift inside the game view, like a hand resting on the mouse. */
  protected void driftWithinGame() {
    Point from = controller.mouse().getCurrentPosition();
    if (from == null) {
      return;
    }
    Rectangle w = ScreenManager.getWindowBounds();
    int x = Math.max(5, Math.min(w.width - 5, from.x + (int) (rng.nextGaussian() * 60)));
    int y = Math.max(5, Math.min(w.height - 5, from.y + (int) (rng.nextGaussian() * 40)));
    controller.mouse().moveTo(new Point(x, y), "slow");
  }

  /**
   * Exposes the local controller to children of this class.
   *
   * @return The controller object.
   */
  public Controller controller() {
    return controller;
  }
}
