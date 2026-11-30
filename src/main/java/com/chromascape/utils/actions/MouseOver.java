package com.chromascape.utils.actions;

import static org.bytedeco.opencv.global.opencv_core.CV_8UC1;
import static org.bytedeco.opencv.global.opencv_core.CV_8UC3;

import com.chromascape.base.BaseScript;
import com.chromascape.utils.core.screen.colour.ColourObj;
import com.chromascape.utils.core.screen.topology.ColourContours;
import com.chromascape.utils.core.screen.topology.TemplateMatching;
import com.chromascape.utils.core.screen.window.ScreenManager;
import com.chromascape.utils.domain.ocr.Ocr;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Scalar;

/**
 * An actions utility to provide a high level API for MouseOverText. Allows the user to get the text
 * of the MouseOverText zone regardless of colour.
 *
 * <p>Allows the user to grab the MouseOverText as a string, excluding spaces.
 */
public class MouseOver {

  // A text shadow pixel has no channel brighter than this. The client blends the hover text a
  // little, so shadows read as near-black (up to ~20 over a light floor) rather than pure black.
  private static final int SHADOW_MAX = 50;

  // A text pixel is far brighter than its shadow, and text colours are never dull
  private static final int TEXT_MIN_CHANNEL = 120;

  // A text colour must sit above a shadow at least this many times. Each letter gives several, but
  // a background colour that happens to touch something dark rarely does.
  private static final int MIN_SHADOW_HITS = 3;

  // A text colour covers at most ~20 pixels per shadow hit (letters are thin, so most of their
  // pixels border a shadow); a background colour that sits next to a few dark pixels covers
  // hundreds. A light floor just over TEXT_MIN_CHANNEL otherwise joins the palette and, being
  // solid, gets every letter drawn over it removed as a blob.
  private static final int MAX_PIXELS_PER_HIT = 60;

  // Lower -> stricter tolerance on similar colours
  private static final int COLOUR_TOLERANCE = 20;

  // Looser tolerance for pixels touching text, which OCR treats as unsure: text tinted by the
  // background behind it
  private static final int UNSURE_TOLERANCE = 40;

  // The smallest solid square that cannot be part of a letter: the Bold 12 glyphs hold 3x3 squares
  // (k, N, V) but none 4x4
  private static final int BLOB_SIZE = 4;

  // Text pieces next to a blob smaller than this are scraps of it, not letters
  private static final int SCRAP_PIXELS = 10;

  private static final ColourObj ORANGE =
      new ColourObj("Orange", new Scalar(16, 224, 255, 0), new Scalar(16, 224, 255, 0));

  private static final Mat OLIVE = new Mat(1, 1, CV_8UC3, new Scalar(17, 73, 73, 0));

  /**
   * Extracts text from the MouseOverText zone. Does not include spaces.
   *
   * @param baseScript {@code this} the script that the user is running.
   * @return a String of all text found.
   */
  public static String getText(BaseScript baseScript) {
    // Get image of MouseOverText
    Rectangle zone = baseScript.controller().zones().getMouseOver();
    return getText(ScreenManager.captureZone(zone));
  }

  /**
   * Extracts text from an image of the MouseOverText zone, such as a saved frame. Does not include
   * spaces.
   *
   * @param capture an image of the MouseOverText zone.
   * @return a String of all text found.
   */
  public static String getText(BufferedImage capture) {
    Mat mask = textMask(capture);
    try {
      return Ocr.extractTextFromMask(mask, "Bold 12", true);
    } finally {
      mask.release();
    }
  }

  /**
   * Builds the text mask that is read by OCR: 255 where text is, {@link Ocr#UNSURE} where it may
   * be, 0 elsewhere.
   *
   * @param capture an image of the MouseOverText zone.
   * @return a CV_8UC1 mask, which the caller must release.
   */
  static Mat textMask(BufferedImage capture) {
    // BGR image of the zone
    Mat image = TemplateMatching.bufferedImageToMat(capture);
    try {
      // Replace orange to olive to exclude interface colours near zone
      Mat orangeMask = ColourContours.extractColours(image, ORANGE);
      image.setTo(OLIVE, orangeMask);
      orangeMask.release();
      // Extract possible character colours based on shadow
      Object[] uniqueTextColours = extractTextPalette(image);
      // Set non character pixels to black
      return maskText(uniqueTextColours, image);
    } finally {
      image.release();
    }
  }

  /**
   * Compares each pixel in an image against a palette of unique colours that represent text colours
   * in an image. Creates a mask with white pixels where text should be and the background black.
   *
   * <p>The client draws hover text slightly blended with what is behind it, so letter pixels over a
   * bright or colourful background (a player's arm) drift from the palette colour. Pixels within
   * {@link #COLOUR_TOLERANCE} are text (255). Pixels within {@link #UNSURE_TOLERANCE} that touch
   * text may be tinted letter pixels or background touching a letter, so they are marked {@link
   * Ocr#UNSURE} for OCR to ignore.
   *
   * @param colours a list of unique colours not within the colour threshold of each other.
   * @param image the image containing text to mask.
   * @return a CV_8UC1 mask: 255 for text, {@link Ocr#UNSURE} for unsure, 0 for background.
   */
  private static Mat maskText(Object[] colours, Mat image) {
    int rows = image.rows();
    int cols = image.cols();
    // 2 = text, 1 = near-text colour, 0 = background
    byte[] level = new byte[rows * cols];
    UByteIndexer img = image.createIndexer();
    for (int y = 0; y < rows; y++) {
      for (int x = 0; x < cols; x++) {
        int b = img.get(y, x, 0) & 0xFF;
        int g = img.get(y, x, 1) & 0xFF;
        int r = img.get(y, x, 2) & 0xFF;
        int packed = (r << 16) | (g << 8) | b;
        int best = Integer.MAX_VALUE;
        for (Object colour : colours) {
          best = Math.min(best, distanceSquared((Integer) colour, packed));
        }
        if (best <= COLOUR_TOLERANCE * COLOUR_TOLERANCE) {
          level[y * cols + x] = 2;
        } else if (best <= UNSURE_TOLERANCE * UNSURE_TOLERANCE) {
          level[y * cols + x] = 1;
        }
      }
    }
    img.release();

    // Near-text pixels touching text may be tinted letter pixels, or background touching a letter
    for (int i = 0; i < level.length; i++) {
      if (level[i] == 1 && !touchesText(level, i, rows, cols)) {
        level[i] = 0;
      }
    }

    removeBlobs(level, rows, cols);

    Mat mask = new Mat(rows, cols, CV_8UC1, new Scalar(0));
    UByteIndexer out = mask.createIndexer();
    for (int i = 0; i < level.length; i++) {
      if (level[i] != 0) {
        out.put(i / cols, i % cols, level[i] == 2 ? 255 : Ocr.UNSURE);
      }
    }
    out.release();
    return mask;
  }

  /**
   * Removes background coloured like the text. No letter of the hover font holds a solid {@value
   * #BLOB_SIZE}x{@value #BLOB_SIZE} square, so every such square is background, such as a bright
   * wall or a player's arm behind the text. Those pixels are cleared, except where they meet other
   * text: pixels on either side of that seam may be letter pixels fused to the background, so they
   * become unsure, which OCR neither counts for nor against a letter.
   *
   * @param level per pixel: 2 = text, 1 = unsure, 0 = background; updated in place
   */
  private static void removeBlobs(byte[] level, int rows, int cols) {
    boolean[] blob = new boolean[level.length];
    boolean any = false;
    for (int y = 0; y + BLOB_SIZE <= rows; y++) {
      for (int x = 0; x + BLOB_SIZE <= cols; x++) {
        if (solidSquare(level, y, x, cols)) {
          any = true;
          for (int dy = 0; dy < BLOB_SIZE; dy++) {
            for (int dx = 0; dx < BLOB_SIZE; dx++) {
              blob[(y + dy) * cols + x + dx] = true;
            }
          }
        }
      }
    }
    if (!any) {
      return;
    }
    // Where a blob meets other text, the meeting pixels may belong to either: a letter's serif
    // lined up with the blob completes a solid square. Both sides of the seam become unsure.
    boolean[] seam = new boolean[level.length];
    boolean[] ring = new boolean[level.length];
    for (int i = 0; i < level.length; i++) {
      if (level[i] == 0) {
        continue;
      }
      int y = i / cols;
      int x = i % cols;
      for (int ny = Math.max(0, y - 1); ny <= Math.min(rows - 1, y + 1) && !seam[i]; ny++) {
        for (int nx = Math.max(0, x - 1); nx <= Math.min(cols - 1, x + 1); nx++) {
          int n = ny * cols + nx;
          if (level[n] != 0 && blob[n] != blob[i]) {
            seam[i] = true;
            break;
          }
        }
      }
    }
    for (int i = 0; i < level.length; i++) {
      if (seam[i]) {
        level[i] = 1;
        ring[i] = true;
      } else if (blob[i]) {
        level[i] = 0;
      }
    }
    demoteScraps(level, ring, rows, cols);
  }

  /**
   * Makes small pieces of text next to a removed blob unsure. A blob's ragged edge leaves scraps
   * that no square covered, which OCR would read as "," or "_". A real letter fused to the blob
   * keeps its sure pixels; only pieces smaller than {@value #SCRAP_PIXELS} pixels that touch the
   * blob's unsure ring are demoted.
   */
  private static void demoteScraps(byte[] level, boolean[] ring, int rows, int cols) {
    boolean[] seen = new boolean[level.length];
    int[] queue = new int[level.length];
    for (int start = 0; start < level.length; start++) {
      if (level[start] != 2 || seen[start]) {
        continue;
      }
      // Flood fill one piece of sure text
      int head = 0;
      int tail = 0;
      queue[tail++] = start;
      seen[start] = true;
      boolean nearRing = false;
      while (head < tail) {
        int i = queue[head++];
        int y = i / cols;
        int x = i % cols;
        for (int ny = Math.max(0, y - 1); ny <= Math.min(rows - 1, y + 1); ny++) {
          for (int nx = Math.max(0, x - 1); nx <= Math.min(cols - 1, x + 1); nx++) {
            int n = ny * cols + nx;
            if (ring[n]) {
              nearRing = true;
            } else if (level[n] == 2 && !seen[n]) {
              seen[n] = true;
              queue[tail++] = n;
            }
          }
        }
      }
      if (nearRing && tail < SCRAP_PIXELS) {
        for (int k = 0; k < tail; k++) {
          level[queue[k]] = 1;
        }
      }
    }
  }

  private static boolean solidSquare(byte[] level, int y, int x, int cols) {
    for (int dy = 0; dy < BLOB_SIZE; dy++) {
      for (int dx = 0; dx < BLOB_SIZE; dx++) {
        if (level[(y + dy) * cols + x + dx] != 2) {
          return false;
        }
      }
    }
    return true;
  }

  private static boolean touchesText(byte[] level, int i, int rows, int cols) {
    int y = i / cols;
    int x = i % cols;
    for (int ny = Math.max(0, y - 1); ny <= Math.min(rows - 1, y + 1); ny++) {
      for (int nx = Math.max(0, x - 1); nx <= Math.min(cols - 1, x + 1); nx++) {
        if (level[ny * cols + nx] == 2) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Compares the Euclidean distance between the RGB values of two pixels against a static tolerance
   * value to gauge if they are similar enough.
   *
   * @param colour1 one of the colours to compare.
   * @param colour2 one of the colours to compare.
   * @return whether the colours are similar enough to consider part of the same text colour.
   */
  private static boolean isInThreshold(int colour1, int colour2) {
    return distanceSquared(colour1, colour2) <= COLOUR_TOLERANCE * COLOUR_TOLERANCE;
  }

  /** Squared Euclidean distance between two packed RGB colours. */
  private static int distanceSquared(int colour1, int colour2) {
    // Unpack first colour
    int r = (colour1 >> 16) & 0xFF;
    int g = (colour1 >> 8) & 0xFF;
    int b = colour1 & 0xFF;
    // Unpack second
    int r2 = (colour2 >> 16) & 0xFF;
    int g2 = (colour2 >> 8) & 0xFF;
    int b2 = colour2 & 0xFF;
    // Calculate difference
    int dr = r - r2;
    int dg = g - g2;
    int db = b - b2;
    // Calculate distance^2
    return dr * dr + dg * dg + db * db;
  }

  private static boolean isShadow(int r, int g, int b) {
    return r <= SHADOW_MAX && g <= SHADOW_MAX && b <= SHADOW_MAX;
  }

  /**
   * Finds the colours of the text. Hover text has a 1px shadow down and to the right of every
   * letter pixel, so a colour counts as text when its pixels are bright and often sit just above
   * and left of a near-black shadow. Colours within {@link #COLOUR_TOLERANCE} of each other are
   * grouped, and a group needs {@link #MIN_SHADOW_HITS} such pixels. This keeps background colours
   * (a player's skin, the floor) out of the palette even when they happen to touch something dark.
   *
   * @param image the BGR input image which may contain text.
   * @return packed RGB integers, one per text colour group.
   */
  private static Object[] extractTextPalette(Mat image) {
    int width = image.cols();
    int height = image.rows();
    UByteIndexer indexer = image.createIndexer();

    Map<Integer, Integer> hits = new HashMap<>();
    for (int y = 1; y < height; y++) {
      for (int x = 1; x < width; x++) {
        int blue = indexer.get(y, x, 0) & 0xFF;
        int green = indexer.get(y, x, 1) & 0xFF;
        int red = indexer.get(y, x, 2) & 0xFF;
        if (!isShadow(red, green, blue)) {
          continue;
        }
        int b = indexer.get(y - 1, x - 1, 0) & 0xFF;
        int g = indexer.get(y - 1, x - 1, 1) & 0xFF;
        int r = indexer.get(y - 1, x - 1, 2) & 0xFF;
        if (Math.max(r, Math.max(g, b)) < TEXT_MIN_CHANNEL) {
          continue;
        }
        hits.merge((r << 16) | (g << 8) | b, 1, Integer::sum);
      }
    }

    // Group similar colours, most frequent first so each group is centred on a real text colour
    List<Map.Entry<Integer, Integer>> byCount = new ArrayList<>(hits.entrySet());
    byCount.sort((e1, e2) -> Integer.compare(e2.getValue(), e1.getValue()));
    List<int[]> groups = new ArrayList<>(); // {colour, hits}
    for (Map.Entry<Integer, Integer> e : byCount) {
      int[] home = null;
      for (int[] group : groups) {
        if (isInThreshold(group[0], e.getKey())) {
          home = group;
          break;
        }
      }
      if (home == null) {
        groups.add(new int[] {e.getKey(), e.getValue()});
      } else {
        home[1] += e.getValue();
      }
    }

    List<Integer> palette = new ArrayList<>();
    for (int[] group : groups) {
      if (group[1] >= MIN_SHADOW_HITS
          && countNear(indexer, width, height, group[0]) <= MAX_PIXELS_PER_HIT * group[1]) {
        palette.add(group[0]);
      }
    }
    indexer.release();
    return palette.toArray();
  }

  /** Counts the pixels within {@link #COLOUR_TOLERANCE} of a packed RGB colour. */
  private static int countNear(UByteIndexer indexer, int width, int height, int colour) {
    int count = 0;
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        int b = indexer.get(y, x, 0) & 0xFF;
        int g = indexer.get(y, x, 1) & 0xFF;
        int r = indexer.get(y, x, 2) & 0xFF;
        if (isInThreshold(colour, (r << 16) | (g << 8) | b)) {
          count++;
        }
      }
    }
    return count;
  }
}
