package com.chromascape.utils.actions;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class ChatDialogTest {

  private static BufferedImage load(String name) throws IOException {
    try (InputStream in = ChatDialogTest.class.getResourceAsStream("/ocr/" + name)) {
      BufferedImage img = ImageIO.read(in);
      BufferedImage bgr =
          new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
      Graphics2D g = bgr.createGraphics();
      g.drawImage(img, 0, 0, null);
      g.dispose();
      return bgr;
    }
  }

  @Test
  void readsTheChatHistory() throws IOException {
    // The chat box after a failed attempt to make potions without the Herblore level
    String text = ChatDialog.read(load("chat_history.png"));
    assertTrue(text.contains("WelcometoOldSchoolRuneScape"), text);
    assertFalse(ChatDialog.needsLevel(text), text);
  }

  @Test
  void recognisesLevelRequirement() {
    assertTrue(ChatDialog.needsLevel("YouneedaHerblorelevelof66tomakethispotion."));
    assertTrue(ChatDialog.needsLevel("ooo | You need a Herblore level of 72 to make this."));
    assertFalse(ChatDialog.needsLevel("Congratulations,you'vejustadvancedyourHerblorelevel."));
    assertFalse(ChatDialog.needsLevel("Youputthedwarfweedintothevialofwater."));
  }
}
