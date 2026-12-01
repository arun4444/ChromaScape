package com.chromascape.utils.core.screen.topology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chromascape.utils.core.screen.viewport.Viewport;
import com.chromascape.utils.core.screen.viewport.ViewportManager;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The debug viewport shows the searched frame with the match drawn on it, not the template. */
class TemplateMatchingViewportTest {

  private final Viewport original = ViewportManager.getInstance();
  private BufferedImage shown;

  @AfterEach
  void restoreViewport() {
    ViewportManager.setInstance(original);
  }

  private void recordViewport() {
    ViewportManager.setInstance(mat -> shown = TemplateMatching.matToBufferedImage(mat));
  }

  private static BufferedImage frameWithPatch() {
    BufferedImage frame = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = frame.createGraphics();
    g.setColor(new Color(60, 50, 40));
    g.fillRect(0, 0, 300, 200);
    g.setColor(new Color(200, 180, 30));
    g.fillRect(120, 80, 30, 20);
    g.setColor(new Color(20, 90, 160));
    g.fillRect(130, 85, 10, 10);
    g.dispose();
    return frame;
  }

  @Test
  void showsFrameWithGreenBoxOnMatch() {
    recordViewport();
    BufferedImage frame = frameWithPatch();
    BufferedImage template = frame.getSubimage(115, 75, 40, 30);

    MatchResult result = TemplateMatching.match(template, frame, 0.05);

    assertTrue(result.success());
    assertNotNull(shown);
    assertEquals(300, shown.getWidth());
    assertEquals(200, shown.getHeight());
    Color edge = new Color(shown.getRGB(115, 90));
    assertTrue(edge.getGreen() > 150 && edge.getRed() < 60, "box edge should be green: " + edge);
  }

  @Test
  void showsBlankFrameWithRedBoxOnMiss() {
    recordViewport();
    BufferedImage black = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
    BufferedImage template = frameWithPatch().getSubimage(115, 75, 40, 30);

    MatchResult result = TemplateMatching.match(template, black, 0.05);

    assertTrue(!result.success());
    assertNotNull(shown);
    assertEquals(300, shown.getWidth());
    Color centre = new Color(shown.getRGB(150, 150));
    assertEquals(Color.BLACK, centre, "the blank frame itself should be visible");
  }
}
