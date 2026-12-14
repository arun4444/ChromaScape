package com.chromascape.scripts.unfpotions;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.chromascape.base.banking.KnownNames;
import com.chromascape.utils.actions.HoverPhrase;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class UnfPotionScriptTest {

  @Test
  void listsEachHerbOnceInTheHoverFont() {
    BufferedImage blank = new BufferedImage(400, 26, BufferedImage.TYPE_INT_RGB);
    for (String name : UnfPotionScript.CLEAN_HERBS) {
      assertDoesNotThrow(() -> HoverPhrase.find(blank, "Use " + name), name);
    }
    assertEquals(
        UnfPotionScript.CLEAN_HERBS.size(), new HashSet<>(UnfPotionScript.CLEAN_HERBS).size());
  }

  @Test
  void picksTheHerbFromMisreadText() throws IOException {
    try (InputStream in =
        getClass().getResourceAsStream("/ocr/hover_dwarf_weed_misread_name.png")) {
      assertEquals(
          "Dwarf weed",
          KnownNames.match(
              ImageIO.read(in), "Use", "UseDwrfweed/2moreoptions", UnfPotionScript.CLEAN_HERBS));
    }
  }
}
