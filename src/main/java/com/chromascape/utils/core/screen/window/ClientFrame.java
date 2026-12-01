package com.chromascape.utils.core.screen.window;

import com.chromascape.base.BaseScript;
import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Checks that the captured client frame shows the game before anything looks for UI elements in it.
 * Right after the client starts, the capture can be missing or entirely black. Every template match
 * then fails at once, which looks like a missing interface even though the client has not drawn
 * anything yet.
 */
public final class ClientFrame {

  private static final Logger logger = LogManager.getLogger(ClientFrame.class);

  /** The client area in the fixed-size layout, at logical (UI scale 1) size. */
  public static final Dimension FIXED_SIZE = new Dimension(765, 503);

  /** A pixel whose channels are all at or below this counts as black. */
  private static final int BLACK_LEVEL = 8;

  /** The share of sampled pixels that may be non-black in a frame still counted as blank. */
  private static final double MAX_LIT_FRACTION = 0.005;

  /** Sample every this many pixels in each direction; the UI chrome is far larger than this. */
  private static final int SAMPLE_STEP = 4;

  /** How often to re-capture while waiting for the client to draw. */
  private static final long POLL_MILLIS = 1000;

  /**
   * What to do when the frame stays blank. RemoteInput can latch onto the client while it is still
   * starting up and never see the game canvas; later runs reuse that injection, so only a client
   * restart clears it.
   */
  public static final String STUCK_ADVICE =
      "the screen capture is stuck; close RuneLite, start it again and log in before starting"
          + " the script";

  private ClientFrame() {}

  /**
   * Whether a frame is (almost) entirely black, as captured before the client has drawn anything.
   * The fixed-size layout's stone borders, minimap and side panel are never black, so a frame
   * showing the game is never blank, even in a dark area.
   *
   * @param frame the captured frame
   * @return {@code true} if nearly every sampled pixel is black
   */
  public static boolean isBlank(BufferedImage frame) {
    int sampled = 0;
    int lit = 0;
    for (int y = 0; y < frame.getHeight(); y += SAMPLE_STEP) {
      for (int x = 0; x < frame.getWidth(); x += SAMPLE_STEP) {
        int rgb = frame.getRGB(x, y);
        int r = (rgb >> 16) & 0xff;
        int g = (rgb >> 8) & 0xff;
        int b = rgb & 0xff;
        sampled++;
        if (r > BLACK_LEVEL || g > BLACK_LEVEL || b > BLACK_LEVEL) {
          lit++;
        }
      }
    }
    return sampled == 0 || lit <= sampled * MAX_LIT_FRACTION;
  }

  /**
   * Describes why a frame cannot be used to find UI elements.
   *
   * @param frame the captured frame, possibly {@code null}
   * @return the problem, or {@code null} if the frame shows something
   */
  public static String problem(BufferedImage frame) {
    if (frame == null) {
      return "no client frame could be captured";
    }
    if (isBlank(frame)) {
      return "the client frame is blank (" + sizeOf(frame) + ", all black)";
    }
    return null;
  }

  /**
   * Waits for the client to draw a usable frame, re-capturing about once a second. Logs once when
   * it starts waiting and once when the frame appears.
   *
   * @param timeout how long to wait at most
   * @return {@code null} once a usable frame is captured, otherwise the last problem seen
   * @throws com.chromascape.utils.core.runtime.exception.ScriptStoppedException if the script is
   *     stopped while waiting
   */
  public static String awaitDrawn(Duration timeout) {
    Instant deadline = Instant.now().plus(timeout);
    boolean waited = false;
    while (true) {
      String problem = problem(ScreenManager.captureWindow());
      if (problem == null) {
        if (waited) {
          logger.info("The client frame is showing now");
        }
        return null;
      }
      if (!Instant.now().isBefore(deadline)) {
        return problem;
      }
      if (!waited) {
        logger.warn(
            "Waiting up to {}s for the client to draw: {} (is it still loading?)",
            timeout.toSeconds(),
            problem);
        waited = true;
      }
      BaseScript.waitMillis(POLL_MILLIS);
    }
  }

  /**
   * Notes a frame size other than the fixed-size layout's, to append to an error message.
   *
   * @param frame the captured frame, possibly {@code null}
   * @return {@code "; the client frame is WxH, not ..."}, or an empty string if the size is right
   *     or unknown
   */
  public static String sizeNote(BufferedImage frame) {
    if (frame == null
        || (frame.getWidth() == FIXED_SIZE.width && frame.getHeight() == FIXED_SIZE.height)) {
      return "";
    }
    return "; the client frame is "
        + sizeOf(frame)
        + ", not the "
        + FIXED_SIZE.width
        + "x"
        + FIXED_SIZE.height
        + " fixed-size layout";
  }

  private static String sizeOf(BufferedImage frame) {
    return frame.getWidth() + "x" + frame.getHeight();
  }
}
