package com.chromascape.utils.core.screen.window;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

class ClientFrameTest {

  private static BufferedImage frame(int width, int height) {
    return new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
  }

  @Test
  void allBlackFrameIsBlank() {
    BufferedImage black = frame(960, 600);
    assertTrue(ClientFrame.isBlank(black));
    assertEquals("the client frame is blank (960x600, all black)", ClientFrame.problem(black));
  }

  @Test
  void blackFrameWithAFewStrayPixelsIsBlank() {
    BufferedImage black = frame(765, 503);
    black.setRGB(0, 0, 0xffffff);
    black.setRGB(4, 4, 0x808080);
    assertTrue(ClientFrame.isBlank(black));
  }

  @Test
  void darkGameViewWithLitUiIsNotBlank() {
    BufferedImage game = frame(765, 503);
    Graphics2D g = game.createGraphics();
    // A black game view (e.g. a dark cave) beside the stone side panel and chat box
    g.setColor(new Color(0x3e, 0x35, 0x29));
    g.fillRect(519, 0, 246, 503);
    g.fillRect(0, 338, 519, 165);
    g.dispose();
    assertFalse(ClientFrame.isBlank(game));
    assertNull(ClientFrame.problem(game));
  }

  @Test
  void missingFrameIsAProblem() {
    assertNotNull(ClientFrame.problem(null));
  }

  @Test
  void sizeNoteOnlyForWrongSize() {
    assertEquals("", ClientFrame.sizeNote(frame(765, 503)));
    assertEquals("", ClientFrame.sizeNote(null));
    assertEquals(
        "; the client frame is 960x600, not the 765x503 fixed-size layout",
        ClientFrame.sizeNote(frame(960, 600)));
  }
}
