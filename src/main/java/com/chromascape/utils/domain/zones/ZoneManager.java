package com.chromascape.utils.domain.zones;

import com.chromascape.utils.core.screen.topology.MatchResult;
import com.chromascape.utils.core.screen.topology.TemplateMatching;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Manages the detection and mapping of key UI zones within the RuneLite client window, including
 * the minimap, control panel, chat tabs, and inventory slots.
 *
 * <p>Supports both fixed and resizable window modes, adjusting the mapped regions accordingly. Uses
 * template matching to locate UI elements within the game window for accurate zone detection.
 */
public class ZoneManager {

  private static final Logger logger = LogManager.getLogger(ZoneManager.class);

  /** Flag indicating whether the client window is in fixed (non-resizable) mode. */
  private final boolean isFixed;

  /** Map of minimap subcomponent names to their bounding rectangles. */
  private Map<String, Rectangle> minimap;

  /** Map of control panel tab names to their bounding rectangles. */
  private Map<String, Rectangle> ctrlPanel;

  /** Map of chat tab names to their bounding rectangles. */
  private Map<String, Rectangle> chatTabs;

  /** List of rectangles representing individual inventory slot locations. */
  private List<Rectangle> inventorySlots;

  /** Map of Rectangles defining the grid info box's location info. */
  private Map<String, Rectangle> gridInfo;

  /** Rectangle defining the location of the mouse-over text. */
  private Rectangle mouseOver;

  // Cached bounds for getGameView optimization
  private Rectangle minimapBounds;
  private Rectangle ctrlPanelBounds;
  private Rectangle chatBounds;

  /** Default template matching threshold to verify that an image is matched successfully. */
  private static final double THRESHOLD = 0.05;

  /** File paths to template images used for UI element detection. */
  private final String[] zoneTemplates = {
    "/images/ui/minimap.png",
    "/images/ui/inv.png",
    "/images/ui/chat.png",
    "/images/ui/minimap_fixed.png"
  };

  /** Constructs a new ZoneManager configured for either fixed or resizable mode. */
  public ZoneManager() {
    this.isFixed = checkIfFixed();
    mapper();
  }

  /**
   * Performs template matching to locate UI elements and maps their respective zones.
   *
   * <p>A UI element that cannot be seen right now (for example the side panel while the bank is
   * open) keeps its last mapping, since in the fixed-size layout nothing moves. An element that has
   * never been found stays unmapped, and its getters return {@code null}.
   *
   * @return {@code true} if the inventory slots are mapped afterwards, see {@link
   *     #isInventoryMapped()}
   */
  public boolean mapper() {
    BufferedImage screen = ScreenManager.captureWindow();
    if (screen == null) {
      logger.warn("No client frame captured; keeping the previous zone mapping");
      return isInventoryMapped();
    }

    Rectangle chat = locateUiElement(zoneTemplates[2], screen);
    if (chat != null) {
      chatBounds = chat;
      chatTabs = SubZoneMapper.mapChat(chat);
    } else {
      logger.warn("Chat box not found{}", chatTabs != null ? "; keeping its last position" : "");
    }

    Rectangle panel = CtrlPanelLocator.locate(screen);
    if (panel != null) {
      ctrlPanelBounds = panel;
      ctrlPanel = SubZoneMapper.mapCtrlPanel(panel);
      inventorySlots = SubZoneMapper.mapInventory(panel);
    } else if (inventorySlots != null) {
      logger.warn("Side panel not visible; keeping its last position");
    }

    mouseOver = new Rectangle(0, 0, 407, 26);

    Rectangle windowBounds = ScreenManager.getWindowBounds();
    gridInfo = SubZoneMapper.mapGridInfo(new Rectangle(5, windowBounds.height - 226, 129, 56));

    Rectangle map = locateUiElement(zoneTemplates[isFixed ? 3 : 0], screen);
    if (map != null) {
      minimapBounds = map;
      minimap = isFixed ? SubZoneMapper.mapFixedMinimap(map) : SubZoneMapper.mapMinimap(map);
    } else {
      logger.warn("Minimap not found{}", minimap != null ? "; keeping its last position" : "");
    }
    return isInventoryMapped();
  }

  /**
   * Whether the side panel has been found, so {@link #getInventorySlots()} and {@link
   * #getCtrlPanel()} are usable. It is not found while logged out, while an interface such as the
   * bank hides the side panel's tabs, or outside the fixed-size layout.
   *
   * @return {@code true} if the inventory slots and side panel tabs are mapped
   */
  public boolean isInventoryMapped() {
    return inventorySlots != null && ctrlPanel != null;
  }

  /**
   * Checks the two minimap images against the client window, compares them based on accuracy.
   *
   * @return {@code boolean} True if Fixed classic, false if Resizable classic.
   */
  private boolean checkIfFixed() {
    BufferedImage screen = ScreenManager.captureWindow();
    if (screen == null) {
      logger.warn("No client frame captured; assuming the fixed-size layout");
      return true;
    }

    MatchResult result = TemplateMatching.match(zoneTemplates[0], screen, THRESHOLD);
    double resizableMinVal = result.score();

    result = TemplateMatching.match(zoneTemplates[3], screen, THRESHOLD);
    double fixedMinVal = result.score();

    return fixedMinVal < resizableMinVal;
  }

  /**
   * Captures a screenshot of the current game viewport area.
   *
   * <p>Captures the full window and masks out UI zones such as minimap, control panel, and chat to
   * isolate the game viewport.
   *
   * <p>You are intended to use template matching on this image directly for sprite matching You are
   * also intended to use this as the image for colour detection.
   *
   * @return A {@link BufferedImage} representing the game viewport screenshot.
   */
  public BufferedImage getGameView() {
    BufferedImage gameViewMask = ScreenManager.captureWindow();
    if (ctrlPanelBounds != null) {
      gameViewMask = MaskZones.maskZones(gameViewMask, ctrlPanelBounds);
    }
    if (chatBounds != null) {
      gameViewMask = MaskZones.maskZones(gameViewMask, chatBounds);
    }
    if (minimapBounds != null) {
      gameViewMask = MaskZones.maskZones(gameViewMask, minimapBounds);
    }
    return gameViewMask;
  }

  /**
   * Locates the bounding rectangle of a UI element by matching a template image within the current
   * game window capture.
   *
   * @param templatePath The file path to the template image to match.
   * @return A {@link Rectangle} representing the bounds of the matched UI element.
   */
  public Rectangle locateUiElement(String templatePath) {
    return locateUiElement(templatePath, ScreenManager.captureWindow());
  }

  private Rectangle locateUiElement(String templatePath, BufferedImage screen) {
    if (screen == null) {
      return null;
    }
    return TemplateMatching.match(templatePath, screen, THRESHOLD).bounds();
  }

  /**
   * Returns the map of minimap zones and their bounding rectangles. See {@link SubZoneMapper} for
   * keys.
   *
   * @return A map where keys are minimap component names and values are their rectangles.
   */
  public Map<String, Rectangle> getMinimap() {
    return minimap;
  }

  /**
   * Returns the map of control panel tabs and their bounding rectangles. See {@link SubZoneMapper}
   * for keys.
   *
   * @return A map where keys are control panel tab names and values are their rectangles.
   */
  public Map<String, Rectangle> getCtrlPanel() {
    return ctrlPanel;
  }

  /**
   * Returns the map of chat tabs and their bounding rectangles. See {@link SubZoneMapper} for keys.
   *
   * @return A map where keys are chat tab names and values are their rectangles.
   */
  public Map<String, Rectangle> getChatTabs() {
    return chatTabs;
  }

  /**
   * Returns the list of rectangles corresponding to each inventory slot. You are intended to use
   * {@link ScreenManager} to take screenshots and template match against them. These slots are
   * mapped 0-27, left to right - top to bottom.
   *
   * @return A list of {@link Rectangle} objects representing inventory slot bounds, or {@code null}
   *     if the side panel has never been found; check {@link #isInventoryMapped()}.
   */
  public List<Rectangle> getInventorySlots() {
    return inventorySlots;
  }

  /**
   * Returns the list of rectangles corresponding to fields in the Grid info area that contain
   * location data. Useful for knowing the player's location in the game. Meant to be used by the
   * Walker utility.
   *
   * @return {@link Rectangle} of the Grid info area.
   */
  public Map<String, Rectangle> getGridInfo() {
    return gridInfo;
  }

  /**
   * Returns the mouse-over zone, where text will show if the user hovers over an interactable
   * object. Intended to be used alongside the OCR engine.
   *
   * @return {@link Rectangle} of the mouse-over area.
   */
  public Rectangle getMouseOver() {
    return mouseOver;
  }

  /**
   * {@link Boolean} defining whether the client is in fixed or resizable mode.
   *
   * @return True if fixed, false if resizable.
   */
  public boolean getIsFixed() {
    return isFixed;
  }
}
