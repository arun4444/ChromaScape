package com.chromascape.utils.actions;

import com.chromascape.base.BaseScript;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;

/**
 * Checks whether the hover text shows an expected phrase, by drawing the phrase in the hover font
 * and comparing it with the screen, rather than reading the text with {@link MouseOver}.
 *
 * <p>Reading text letter by letter fails over busy backgrounds: the client blends hover text with
 * what is behind it, so letters break up and get dropped or swapped. Checking a known phrase is far
 * more forgiving. Every letter is drawn with a one-pixel black shadow down and to the right, so
 * each pixel of a drawn letter should be bright on screen and each pixel of its shadow near-black.
 * The phrase matches if nearly all of those hold. Letters may sit one pixel closer or further apart
 * than the font's widths suggest, which the search allows for.
 *
 * <p>On saved captures, true phrases score 1.0 even over players and light floors, where reading
 * the text failed; wrong phrases score under 0.9 even when they share most of their letters.
 */
public final class HoverPhrase {

  /** The share of pixel checks a phrase must pass to count as shown. */
  public static final double THRESHOLD = 0.95;

  /**
   * The share of its own pixel checks every letter must pass. Without it a long phrase whose start
   * matches can pass with a wrong ending: "Use Dwarf weed ->" over "Use Dwarf weed / 2 more
   * options".
   */
  public static final double LETTER_THRESHOLD = 0.8;

  /** A shadow pixel has no channel brighter than this; blending lifts it a little off black. */
  private static final int SHADOW_MAX = 50;

  /** A letter pixel has at least one channel this bright; text colours are never dull. */
  private static final int TEXT_MIN = 120;

  /** How far a letter may sit from where the previous letter's width puts it. */
  private static final int JITTER = 1;

  private static final String FONT_DIR = "/fonts/Bold 12/";

  private static final Map<Character, Glyph> GLYPHS = new ConcurrentHashMap<>();

  private HoverPhrase() {}

  /**
   * Where a phrase best matches the hover text, and how well.
   *
   * @param score the share of pixel checks passed, from 0 to 1
   * @param x the left edge of the phrase's first letter in the capture
   * @param text the phrase as matched; with {@link #findIgnoringSpaces}, where the spaces fell
   * @param worstLetter the lowest share of pixel checks passed by any one letter
   */
  public record Match(double score, int x, String text, double worstLetter) {

    /**
     * Whether the phrase is shown: the score reaches {@link #THRESHOLD} and every letter reaches
     * {@link #LETTER_THRESHOLD}.
     */
    public boolean shown() {
      return score >= THRESHOLD && worstLetter >= LETTER_THRESHOLD;
    }
  }

  /**
   * Whether the hover text currently on screen shows a phrase, anywhere along it.
   *
   * @param script the running script
   * @param phrase the exact phrase, with spaces, e.g. {@code "-> Vial of water"}
   * @return {@code true} if the phrase is shown
   */
  public static boolean shows(BaseScript script, String phrase) {
    return find(capture(script), phrase).shown();
  }

  /**
   * Captures the hover text zone.
   *
   * @param script the running script
   * @return an image of the zone, as {@link MouseOver} reads it
   */
  public static BufferedImage capture(BaseScript script) {
    Rectangle zone = script.controller().zones().getMouseOver();
    return ScreenManager.captureZone(zone);
  }

  /**
   * Finds a phrase in a hover text capture.
   *
   * @param capture an image of the hover text zone
   * @param phrase the exact phrase, with spaces
   * @return the best match; check {@link Match#shown()}
   * @throws IllegalArgumentException if the font has no letter for a character of the phrase
   */
  public static Match find(BufferedImage capture, String phrase) {
    return search(capture, phrase, false);
  }

  /**
   * Finds a phrase whose spacing is unknown, such as an item name read by OCR, which drops spaces.
   * A space may fall between any two characters; the returned {@link Match#text()} shows where they
   * fell, e.g. "Dwarfweed" matches as "Dwarf weed".
   *
   * @param capture an image of the hover text zone
   * @param phrase the phrase; any spaces in it are ignored
   * @return the best match, with the spaces found
   * @throws IllegalArgumentException if the font has no letter for a character of the phrase
   */
  public static Match findIgnoringSpaces(BufferedImage capture, String phrase) {
    return search(capture, phrase.replace(" ", ""), true);
  }

  private static Match search(BufferedImage capture, String phrase, boolean optionalSpaces) {
    if (phrase.isEmpty()) {
      throw new IllegalArgumentException("Empty phrase");
    }
    int n = phrase.length();
    Glyph[] glyphs = new Glyph[n];
    int checks = 0;
    int top = Integer.MAX_VALUE;
    int bottom = Integer.MIN_VALUE;
    for (int i = 0; i < n; i++) {
      glyphs[i] = glyph(phrase.charAt(i));
      checks += glyphs[i].checks();
      if (glyphs[i].checks() > 0) {
        top = Math.min(top, glyphs[i].top());
        bottom = Math.max(bottom, glyphs[i].bottom());
      }
    }
    if (checks == 0) {
      throw new IllegalArgumentException("Phrase has no visible letters: '" + phrase + "'");
    }
    int spaceWidth = glyph(' ').width();

    int width = capture.getWidth();
    int height = capture.getHeight();
    int[][] level = brightness(capture);

    // Letters are placed from x = -1 (a letter's blank first column may fall off the edge)
    final int shift = 1;
    int positions = width + shift;
    int bestGood = -1;
    int bestEnd = 0;
    int bestRow = 0;
    int[][] bestFrom = null;
    boolean[][] bestSpace = null;

    for (int row = -top; row + bottom <= height; row++) {
      int[] dp = new int[positions];
      int[][] from = new int[n][positions];
      boolean[][] space = new boolean[n][positions];
      for (int p = 0; p < positions; p++) {
        dp[p] = good(glyphs[0], level, p - shift, row);
      }
      for (int i = 1; i < n; i++) {
        int[] next = new int[positions];
        Arrays.fill(next, -1);
        int advance = glyphs[i - 1].width();
        for (int p = 0; p < positions; p++) {
          int best = -1;
          int bestP = -1;
          boolean bestS = false;
          for (int gap = 0; gap <= (optionalSpaces ? 1 : 0); gap++) {
            for (int d = -JITTER; d <= JITTER; d++) {
              int q = p - advance - gap * spaceWidth - d;
              if (q >= 0 && q < positions && dp[q] > best) {
                best = dp[q];
                bestP = q;
                bestS = gap == 1;
              }
            }
          }
          if (best < 0) {
            continue;
          }
          next[p] = best + good(glyphs[i], level, p - shift, row);
          from[i][p] = bestP;
          space[i][p] = bestS;
        }
        dp = next;
      }
      for (int p = 0; p < positions; p++) {
        if (dp[p] > bestGood) {
          bestGood = dp[p];
          bestEnd = p;
          bestRow = row;
          bestFrom = from;
          bestSpace = space;
        }
      }
    }
    if (bestGood < 0) {
      return new Match(0, 0, phrase, 0);
    }

    // Walk back from the last letter to find the first letter, where spaces fell and how well each
    // letter matched on its own
    StringBuilder text = new StringBuilder();
    double worst = letterScore(glyphs[n - 1], level, bestEnd - shift, bestRow);
    int p = bestEnd;
    for (int i = n - 1; i > 0; i--) {
      text.insert(0, phrase.charAt(i));
      if (bestSpace[i][p]) {
        text.insert(0, ' ');
      }
      p = bestFrom[i][p];
      worst = Math.min(worst, letterScore(glyphs[i - 1], level, p - shift, bestRow));
    }
    text.insert(0, phrase.charAt(0));
    return new Match((double) bestGood / checks, p - shift, text.toString(), worst);
  }

  /**
   * The share of a letter's pixel checks that pass at (x, y); 1 for a letter with none (a space).
   */
  private static double letterScore(Glyph g, int[][] level, int x, int y) {
    return g.checks() == 0 ? 1 : (double) good(g, level, x, y) / g.checks();
  }

  /** How many of a letter's pixel checks pass with its top-left corner at (x, y). */
  private static int good(Glyph g, int[][] level, int x, int y) {
    int height = level.length;
    int width = level[0].length;
    int good = 0;
    for (int k = 0; k < g.inkX().length; k++) {
      int px = x + g.inkX()[k];
      int py = y + g.inkY()[k];
      if (px >= 0 && px < width && py >= 0 && py < height && level[py][px] >= TEXT_MIN) {
        good++;
      }
    }
    for (int k = 0; k < g.shadowX().length; k++) {
      int px = x + g.shadowX()[k];
      int py = y + g.shadowY()[k];
      if (px >= 0 && px < width && py >= 0 && py < height && level[py][px] <= SHADOW_MAX) {
        good++;
      }
    }
    return good;
  }

  /** The brightest channel of every pixel. */
  private static int[][] brightness(BufferedImage image) {
    int width = image.getWidth();
    int height = image.getHeight();
    int[][] level = new int[height][width];
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        int rgb = image.getRGB(x, y);
        level[y][x] = Math.max((rgb >> 16) & 0xff, Math.max((rgb >> 8) & 0xff, rgb & 0xff));
      }
    }
    return level;
  }

  private static Glyph glyph(char c) {
    return GLYPHS.computeIfAbsent(c, HoverPhrase::loadGlyph);
  }

  /** Loads a letter of the hover font: its ink pixels, and the shadow pixels they cast. */
  private static Glyph loadGlyph(char c) {
    String path = FONT_DIR + (int) c + ".bmp";
    BufferedImage img;
    try (InputStream in = HoverPhrase.class.getResourceAsStream(path)) {
      if (in == null) {
        throw new IllegalArgumentException("The hover font has no letter '" + c + "'");
      }
      img = ImageIO.read(in);
    } catch (IOException e) {
      throw new UncheckedIOException("Could not load " + path, e);
    }
    int w = img.getWidth();
    int h = img.getHeight();
    boolean[][] ink = new boolean[h][w];
    List<int[]> inkPixels = new ArrayList<>();
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int rgb = img.getRGB(x, y);
        int grey = ((rgb >> 16) & 0xff) + ((rgb >> 8) & 0xff) + (rgb & 0xff);
        if (grey > 3 * 128) {
          ink[y][x] = true;
          inkPixels.add(new int[] {x, y});
        }
      }
    }
    List<int[]> shadowPixels = new ArrayList<>();
    for (int[] px : inkPixels) {
      int sx = px[0] + 1;
      int sy = px[1] + 1;
      if (sy >= h || sx >= w || !ink[sy][sx]) {
        shadowPixels.add(new int[] {sx, sy});
      }
    }
    int top = Integer.MAX_VALUE;
    int bottom = Integer.MIN_VALUE;
    for (int[] px : inkPixels) {
      top = Math.min(top, px[1]);
      bottom = Math.max(bottom, px[1] + 1);
    }
    return new Glyph(
        w,
        inkPixels.stream().mapToInt(p -> p[0]).toArray(),
        inkPixels.stream().mapToInt(p -> p[1]).toArray(),
        shadowPixels.stream().mapToInt(p -> p[0]).toArray(),
        shadowPixels.stream().mapToInt(p -> p[1]).toArray(),
        top,
        bottom);
  }

  /** A letter of the hover font: its width and the pixels to check, relative to its corner. */
  private record Glyph(
      int width, int[] inkX, int[] inkY, int[] shadowX, int[] shadowY, int top, int bottom) {

    int checks() {
      return inkX.length + shadowX.length;
    }
  }
}
