package com.chromascape.scripts.herbcleaner;

import com.chromascape.base.BaseScript;
import com.chromascape.utils.actions.HumanTarget;
import com.chromascape.utils.actions.MouseOver;
import com.chromascape.utils.core.screen.colour.ColourObj;
import com.chromascape.utils.core.screen.topology.ChromaObj;
import com.chromascape.utils.core.screen.topology.ColourContours;
import com.chromascape.utils.core.screen.topology.MatchResult;
import com.chromascape.utils.core.screen.topology.TemplateMatching;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.bytedeco.opencv.opencv_core.Scalar;

/**
 * Dry run for {@link HerbCleanerScript}: checks inventory matching, banker detection and hover text
 * against the live client. It hovers a banker but never clicks. Start with the bank closed.
 */
public class HerbCleanerCheck extends BaseScript {

  /** A one-off or diagnostic script: no breaks. */
  @Override
  protected boolean takesScheduledBreaks() {
    return false;
  }

  private static final Logger logger = LogManager.getLogger(HerbCleanerCheck.class);
  private static final String TPL = "/images/user/herbcleaner/";
  private static final ColourObj BANKER_RED =
      new ColourObj("BankerRed", new Scalar(0, 220, 190, 0), new Scalar(2, 255, 255, 0));

  @Override
  protected void cycle() {
    BufferedImage window = ScreenManager.captureWindow();
    List<Rectangle> slots = controller().zones().getInventorySlots();
    logger.info(
        "CHECK window {}x{}, slot0={}, slot27={}",
        window.getWidth(),
        window.getHeight(),
        slots.get(0),
        slots.get(27));

    StringBuilder scores = new StringBuilder();
    int grimy = 0;
    for (int i = 0; i < slots.size(); i++) {
      Rectangle s = slots.get(i);
      MatchResult m =
          TemplateMatching.match(
              TPL + "grimy_cadantine.png", window.getSubimage(s.x, s.y, s.width, s.height), 1.0);
      scores.append(String.format("%.3f ", m.score()));
      if (m.score() <= 0.015) {
        grimy++;
      }
    }
    logger.info("CHECK grimy herbs in inventory: {} / 28; scores: {}", grimy, scores);

    for (String t : new String[] {"deposit_inventory.png", "bank_close.png"}) {
      MatchResult m = TemplateMatching.match(TPL + t, window, 1.0);
      logger.info(
          "CHECK {} best score {} at {} (bank closed => expect > 0.015)",
          t,
          String.format("%.4f", m.score()),
          m.bounds());
    }

    List<ChromaObj> objs =
        ColourContours.getChromaObjsInColour(controller().zones().getGameView(), BANKER_RED);
    ChromaObj banker = null;
    for (ChromaObj o : objs) {
      logger.info("CHECK red object bbox {}", o.boundingBox());
      Rectangle b = o.boundingBox();
      if (b.height >= 40 && b.width >= 20 && banker == null) {
        banker = o;
      }
    }
    if (banker != null) {
      ChromaObj chosen = banker;
      HumanTarget target = new HumanTarget();
      Point from = controller().mouse().getCurrentPosition();
      Point p =
          target.pick(
              "banker",
              chosen.boundingBox(),
              from,
              pt -> ColourContours.isPointInContour(pt, chosen.contour()));
      logger.info("CHECK hovering banker at {} (no click)", p);
      controller().mouse().moveTo(p, "medium");
      waitRandomMillis(300, 500);
      logger.info("CHECK hover text: '{}'", MouseOver.getText(this));
    } else {
      logger.warn("CHECK no banker-sized red outline found");
    }
    for (ChromaObj o : objs) {
      o.release();
    }
    stop();
  }
}
