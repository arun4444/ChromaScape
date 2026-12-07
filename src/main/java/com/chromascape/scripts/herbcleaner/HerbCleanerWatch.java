package com.chromascape.scripts.herbcleaner;

import com.chromascape.base.BaseScript;
import com.chromascape.utils.actions.HumanTarget;
import com.chromascape.utils.core.screen.topology.MatchResult;
import com.chromascape.utils.core.screen.topology.TemplateMatching;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Diagnostic: opens the inventory tab, clicks one grimy herb once, then records the inventory for
 * 40 seconds (frames to output/watch/, per-slot grimy map to the log). Never clicks again.
 */
public class HerbCleanerWatch extends BaseScript {

  /** A one-off or diagnostic script: no breaks. */
  @Override
  protected boolean takesScheduledBreaks() {
    return false;
  }

  private static final Logger logger = LogManager.getLogger(HerbCleanerWatch.class);
  private static final String GRIMY = "/images/user/herbcleaner/grimy_cadantine.png";

  @Override
  protected void cycle() {
    HumanTarget target = new HumanTarget();
    File dir = new File("output/watch");
    dir.mkdirs();

    Rectangle invTab = controller().zones().getCtrlPanel().get("inventoryTab");
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick("inventoryTab", invTab, from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    controller().mouse().leftClick();
    waitRandomMillis(800, 1200);
    // Zones are mapped at start-up; re-map now the inventory is showing
    controller().zones().mapper();
    record(dir, "before");

    List<Rectangle> slots = controller().zones().getInventorySlots();
    Rectangle slot = slots.get(0);
    Rectangle inner = new Rectangle(slot.x + 4, slot.y + 4, slot.width - 8, slot.height - 8);
    from = controller().mouse().getCurrentPosition();
    p = target.pick("inventoryHerb", inner, from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    controller().mouse().leftClick();
    long clickAt = System.currentTimeMillis();
    logger.info("WATCH clicked slot 0 at {}", p);

    int i = 0;
    while (System.currentTimeMillis() - clickAt < 40_000) {
      waitMillis(450);
      record(dir, String.format("%03d_t%05d", i++, System.currentTimeMillis() - clickAt));
    }
    stop();
  }

  private void record(File dir, String name) {
    BufferedImage window = ScreenManager.captureWindow();
    List<Rectangle> slots = controller().zones().getInventorySlots();
    StringBuilder map = new StringBuilder();
    int grimy = 0;
    for (int s = 0; s < slots.size(); s++) {
      Rectangle r = slots.get(s);
      MatchResult m =
          TemplateMatching.match(GRIMY, window.getSubimage(r.x, r.y, r.width, r.height), 1.0);
      boolean g = m.score() <= 0.015;
      grimy += g ? 1 : 0;
      map.append(g ? 'G' : '.');
      if (s % 4 == 3) {
        map.append('|');
      }
    }
    logger.info("WATCH {} grimy={} {}", name, grimy, map);
    try {
      ImageIO.write(window, "png", new File(dir, name + ".png"));
    } catch (Exception e) {
      logger.error("WATCH could not save frame: {}", e.getMessage());
    }
  }
}
