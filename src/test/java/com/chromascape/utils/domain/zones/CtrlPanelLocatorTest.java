package com.chromascape.utils.domain.zones;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.chromascape.utils.core.screen.topology.TemplateMatching;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class CtrlPanelLocatorTest {

  /** A fixed-size client frame with the inventory tab selected. */
  private static BufferedImage frame;

  /** Where the whole template matches in {@link #frame}. */
  private static Rectangle expected;

  @BeforeAll
  static void setUp() throws IOException {
    frame = load("fixed_inventory_tab.png");
    expected = CtrlPanelLocator.locate(frame);
    assertNotNull(expected, "the panel must be found with the inventory tab selected");
  }

  private static BufferedImage load(String name) throws IOException {
    try (InputStream in = CtrlPanelLocatorTest.class.getResourceAsStream("/zones/" + name)) {
      return bgr(ImageIO.read(in));
    }
  }

  private static BufferedImage bgr(BufferedImage img) {
    BufferedImage out =
        new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
    Graphics2D g = out.createGraphics();
    g.drawImage(img, 0, 0, null);
    g.dispose();
    return out;
  }

  /**
   * Fakes selecting another tab: the inventory tab gets an unselected tab's button and the given
   * tab gets the inventory's red, selected button.
   */
  private static BufferedImage selectTab(String tab, String unselectedDonor) {
    Map<String, Rectangle> tabs = SubZoneMapper.mapCtrlPanel(expected);
    BufferedImage out = bgr(frame);
    Rectangle inv = tabs.get("inventoryTab");
    Rectangle other = tabs.get(tab);
    Rectangle donor = tabs.get(unselectedDonor);
    int w = Math.min(inv.width, Math.min(other.width, donor.width));
    int h = Math.min(inv.height, Math.min(other.height, donor.height));
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        out.setRGB(other.x + x, other.y + y, frame.getRGB(inv.x + x, inv.y + y));
        out.setRGB(inv.x + x, inv.y + y, frame.getRGB(donor.x + x, donor.y + y));
      }
    }
    return out;
  }

  @Test
  void findsThePanelWithTheInventoryTabSelected() {
    assertEquals(new Rectangle(expected.x, expected.y, 241, 334), expected);
  }

  /** Paints over rows {@code from}..{@code to} of the panel, as an interface or tooltip might. */
  private static BufferedImage cover(int from, int to) {
    BufferedImage out = bgr(frame);
    for (int y = expected.y + from; y < expected.y + to; y++) {
      for (int x = expected.x; x < expected.x + expected.width; x++) {
        out.setRGB(x, y, 0x202020);
      }
    }
    return out;
  }

  @Test
  void wholeTemplateFailsWithTabRowCovered() {
    // Without the fallback, this is the "slots is null" crash
    for (BufferedImage f : new BufferedImage[] {cover(0, 35), cover(296, 334)}) {
      assertFalse(TemplateMatching.match(CtrlPanelLocator.TEMPLATE, f, 0.05).success());
    }
  }

  @Test
  void findsThePanelByItsBottomTabsWhenTheTopRowIsCovered() {
    assertEquals(expected, CtrlPanelLocator.locate(cover(0, 35)));
  }

  @Test
  void findsThePanelByItsTopTabsWhenTheBottomRowIsCovered() {
    assertEquals(expected, CtrlPanelLocator.locate(cover(296, 334)));
  }

  @Test
  void findsThePanelWithTopTabSelected() {
    assertEquals(expected, CtrlPanelLocator.locate(selectTab("skillsTab", "equipmentTab")));
  }

  @Test
  void findsThePanelWithBottomTabSelected() {
    assertEquals(expected, CtrlPanelLocator.locate(selectTab("settingsTab", "equipmentTab")));
  }

  @Test
  void findsNothingWithoutThePanel() {
    BufferedImage blank =
        new BufferedImage(frame.getWidth(), frame.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
    assertNull(CtrlPanelLocator.locate(blank));
    assertNull(CtrlPanelLocator.locate(null));
  }

  @Test
  void inventorySlotsComeFromTheLocatedPanel() {
    assertEquals(28, SubZoneMapper.mapInventory(expected).size());
    assertNull(SubZoneMapper.mapInventory(null));
  }
}
