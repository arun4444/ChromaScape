package com.chromascape.utils.domain.zones;

import com.chromascape.utils.core.screen.topology.MatchResult;
import com.chromascape.utils.core.screen.topology.TemplateMatching;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Finds the side (control) panel in a client frame, even when part of it does not look like the
 * template.
 *
 * <p>The panel template is a picture of the panel's frame and both rows of tabs, with the inventory
 * tab selected. Its fit to a normal frame is close to the matching threshold already, so anything
 * that changes one row of tabs (another tab selected, a tooltip or interface drawn over it) can
 * push it past the threshold, and then no inventory slots get mapped. When the whole template does
 * not match, this tries two strips of it:
 *
 * <ul>
 *   <li>the top row of tabs with the inventory tab masked out, which does not depend on whether the
 *       inventory tab is selected and matches while the bottom row is changed;
 *   <li>the bottom row of tabs, which matches while the top row is changed.
 * </ul>
 *
 * <p>A strip match is converted back to the bounds the whole template would have had, so the rest
 * of the zone mapping is unchanged.
 */
public final class CtrlPanelLocator {

  private static final Logger logger = LogManager.getLogger(CtrlPanelLocator.class);

  /** Template of the whole panel, inventory tab selected. */
  public static final String TEMPLATE = "/images/ui/inv.png";

  /** Same threshold {@link ZoneManager} uses for its templates. */
  private static final double THRESHOLD = 0.05;

  /** Height of the top tab row strip; the inventory area starts just below it. */
  private static final int TOP_STRIP_HEIGHT = 35;

  /** First row of the bottom tab strip. */
  private static final int BOTTOM_STRIP_Y = 296;

  /** The inventory tab button inside the template, matching {@link SubZoneMapper#mapCtrlPanel}. */
  private static final Rectangle INVENTORY_TAB = new Rectangle(105, 0, 30, TOP_STRIP_HEIGHT);

  private static BufferedImage full;
  private static BufferedImage topStrip;
  private static BufferedImage bottomStrip;

  private CtrlPanelLocator() {}

  /**
   * Locates the side panel in a client frame.
   *
   * @param frame A client frame at logical size
   * @return The bounds of the whole panel (the size of {@link #TEMPLATE}), or {@code null} if the
   *     panel is not visible, e.g. logged out, the bank is open, or the window is not in the
   *     fixed-size layout
   */
  public static Rectangle locate(BufferedImage frame) {
    if (frame == null) {
      logger.warn("No client frame to find the side panel in");
      return null;
    }
    if (!loadTemplates()) {
      return null;
    }

    MatchResult whole = TemplateMatching.match(full, frame, THRESHOLD);
    if (whole.success()) {
      return whole.bounds();
    }

    // Another tab is selected: try the tab rows on their own
    MatchResult top = TemplateMatching.match(topStrip, frame, THRESHOLD);
    MatchResult bottom = TemplateMatching.match(bottomStrip, frame, THRESHOLD);
    Rectangle found = null;
    if (top.success() && (!bottom.success() || top.score() <= bottom.score())) {
      Rectangle b = top.bounds();
      found = new Rectangle(b.x, b.y, full.getWidth(), full.getHeight());
    } else if (bottom.success()) {
      Rectangle b = bottom.bounds();
      found = new Rectangle(b.x, b.y - BOTTOM_STRIP_Y, full.getWidth(), full.getHeight());
    }

    if (found != null) {
      logger.info(
          "Found the side panel by one row of its tabs (whole-panel match score {})",
          String.format("%.3f", whole.score()));
      return found;
    }
    logger.warn(
        "Side panel not found (match scores: whole {}, top tabs {}, bottom tabs {}; need <= {})."
            + " Is the game logged in, in the fixed-size layout, uncovered, with no bank or"
            + " other interface hiding the tabs?",
        String.format("%.3f", whole.score()),
        String.format("%.3f", top.score()),
        String.format("%.3f", bottom.score()),
        THRESHOLD);
    return null;
  }

  private static synchronized boolean loadTemplates() {
    if (full != null) {
      return true;
    }
    try (InputStream in = CtrlPanelLocator.class.getResourceAsStream(TEMPLATE)) {
      if (in == null) {
        logger.error("Side panel template {} is missing", TEMPLATE);
        return false;
      }
      BufferedImage img = toArgb(ImageIO.read(in));

      BufferedImage top = copy(img.getSubimage(0, 0, img.getWidth(), TOP_STRIP_HEIGHT));
      for (int y = INVENTORY_TAB.y; y < INVENTORY_TAB.y + INVENTORY_TAB.height; y++) {
        for (int x = INVENTORY_TAB.x; x < INVENTORY_TAB.x + INVENTORY_TAB.width; x++) {
          top.setRGB(x, y, 0); // fully transparent: ignored by the masked match
        }
      }
      BufferedImage bottom =
          copy(
              img.getSubimage(0, BOTTOM_STRIP_Y, img.getWidth(), img.getHeight() - BOTTOM_STRIP_Y));

      topStrip = top;
      bottomStrip = bottom;
      full = img;
      return true;
    } catch (IOException e) {
      logger.error("Could not read side panel template {}: {}", TEMPLATE, e.getMessage());
      return false;
    }
  }

  private static BufferedImage toArgb(BufferedImage src) {
    if (src.getType() == BufferedImage.TYPE_INT_ARGB) {
      return src;
    }
    return copy(src);
  }

  private static BufferedImage copy(BufferedImage src) {
    BufferedImage out =
        new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
    out.getGraphics().drawImage(src, 0, 0, null);
    return out;
  }
}
