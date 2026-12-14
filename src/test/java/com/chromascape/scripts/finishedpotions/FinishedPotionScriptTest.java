package com.chromascape.scripts.finishedpotions;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chromascape.base.banking.KnownNames;
import com.chromascape.utils.actions.HoverPhrase;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class FinishedPotionScriptTest {

  private static BufferedImage load(String name) throws IOException {
    try (InputStream in = FinishedPotionScriptTest.class.getResourceAsStream("/ocr/" + name)) {
      return ImageIO.read(in);
    }
  }

  @Test
  void listsEachNameOnceInTheHoverFont() {
    BufferedImage blank = new BufferedImage(400, 26, BufferedImage.TYPE_INT_RGB);
    for (List<String> list :
        List.of(
            FinishedPotionScript.UNFINISHED_POTIONS,
            FinishedPotionScript.SECONDARIES,
            FinishedPotionScript.FINISHED_POTIONS)) {
      for (String name : list) {
        assertDoesNotThrow(() -> HoverPhrase.find(blank, "Use " + name), name);
      }
      assertEquals(list.size(), new HashSet<>(list).size());
    }
    assertTrue(FinishedPotionScript.FINISHED_POTIONS.contains("Antifire potion(3)"));
    assertTrue(FinishedPotionScript.FINISHED_POTIONS.contains("Serum 207 (4)"));
  }

  @Test
  void picksTheSuppliesFromTheirHoverText() throws IOException {
    assertEquals(
        "Cadantine potion (unf)",
        KnownNames.match(
            load("hover_cadantine_light_floor.png"),
            "Use",
            "eCadantepotion(u/op",
            FinishedPotionScript.UNFINISHED_POTIONS));
    assertEquals(
        "White berries",
        KnownNames.match(
            load("hover_berries_light_floor.png"),
            "Use",
            "UseWhiteberries/2moreoptions",
            FinishedPotionScript.SECONDARIES));
  }
}
