package com.chromascape.scripts.herbcleaner;

import com.chromascape.base.BaseScript;
import com.chromascape.utils.actions.MouseOver;
import com.chromascape.utils.core.screen.colour.ColourObj;
import com.chromascape.utils.core.screen.topology.ChromaObj;
import com.chromascape.utils.core.screen.topology.ColourContours;
import com.chromascape.utils.core.screen.topology.TemplateMatching;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.bytedeco.opencv.opencv_core.Scalar;

/**
 * Diagnostic for the native memory crash: repeats the herb script's screen reading (frame capture,
 * banker contours, template matching, hover OCR) many times with forced garbage collection. Sends
 * no mouse or keyboard input. Each phase can be run alone via the PHASE constant's order in the
 * log, so a crash can be attributed to the phase that was running.
 */
public class HerbCleanerStress extends BaseScript {

  /** A one-off or diagnostic script: no breaks. */
  @Override
  protected boolean takesScheduledBreaks() {
    return false;
  }

  private static final Logger logger = LogManager.getLogger(HerbCleanerStress.class);
  private static final String TPL = "/images/user/herbcleaner/";
  private static final String[] TEMPLATES = {
    "grimy_cadantine.png", "clean_cadantine.png", "deposit_inventory.png", "bank_close.png"
  };
  private static final ColourObj BANKER_RED =
      new ColourObj("BankerRed", new Scalar(0, 220, 190, 0), new Scalar(2, 255, 255, 0));
  private static final int ROUNDS = 400;

  @Override
  protected void cycle() {
    List<Rectangle> slots = controller().zones().getInventorySlots();
    BufferedImage bankerFrame;
    try {
      bankerFrame = javax.imageio.ImageIO.read(new java.io.File("output/stress_frame.png"));
    } catch (java.io.IOException e) {
      throw new IllegalStateException("missing output/stress_frame.png", e);
    }
    long contoursSeen = 0;
    for (int round = 1; round <= ROUNDS; round++) {
      checkInterrupted();

      phase(round, "capture");
      BufferedImage window = ScreenManager.captureWindow();

      phase(round, "contours");
      // A saved frame with two red-outlined bankers, so contours are exercised whatever the
      // live game is showing
      List<ChromaObj> objs = ColourContours.getChromaObjsInColour(bankerFrame, BANKER_RED);
      contoursSeen += objs.size();
      // In the real script a mouse move and hover OCR happen here; give the garbage collector
      // the same chance to free the contour vector before the contours are used and released
      System.gc();
      waitMillis(30);
      for (ChromaObj o : objs) {
        ColourContours.isPointInContour(
            new java.awt.Point(
                (int) o.boundingBox().getCenterX(), (int) o.boundingBox().getCenterY()),
            o.contour());
      }
      for (ChromaObj o : objs) {
        o.release();
      }

      phase(round, "templates-window");
      for (String t : TEMPLATES) {
        TemplateMatching.match(TPL + t, window, 1.0);
      }

      phase(round, "templates-slots");
      for (Rectangle s : slots == null ? List.<Rectangle>of() : slots) {
        BufferedImage slot = window.getSubimage(s.x, s.y, s.width, s.height);
        TemplateMatching.match(TPL + TEMPLATES[0], slot, 1.0);
        TemplateMatching.match(TPL + TEMPLATES[1], slot, 1.0);
      }

      phase(round, "mouseover");
      MouseOver.getText(this);

      if (round % 10 == 0) {
        phase(round, "gc");
        System.gc();
        waitMillis(50);
        logger.info("STRESS round {} ok ({} contours processed so far)", round, contoursSeen);
      }
    }
    logger.info("STRESS completed {} rounds without a crash", ROUNDS);
    stop();
  }

  /** Logs the phase about to run, so a crash can be attributed from the last line written. */
  private static void phase(int round, String name) {
    if (round <= 3) {
      logger.info("STRESS round {} phase {}", round, name);
    }
  }
}
