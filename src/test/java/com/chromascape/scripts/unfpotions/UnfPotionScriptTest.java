package com.chromascape.scripts.unfpotions;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class UnfPotionScriptTest {

  @Test
  void acceptsVialHoverTextDespiteOcrMisreads() {
    for (String hover :
        new String[] {
          "uselantadyme->vialofwater",
          "uselantadyme->vilofwater",
          "uselantadyme->vlofwater",
          "uselantadyme->valofwater",
          "use lantadyme -> vial of water",
          "uselntadyme->vxxofwater",
          "uselantadyme->vial",
          "uselantadyme->vialw",
          "uselantadyme->vialor",
        }) {
      assertTrue(UnfPotionScript.offersVial(hover), hover);
    }
  }

  @Test
  void rejectsHoverTextWithoutAVial() {
    for (String hover :
        new String[] {
          "uselantadyme",
          "uselantadyme->lntadyme",
          "useavantoe->avantoe",
          "usevialofwater",
          "walkhere",
        }) {
      assertFalse(UnfPotionScript.offersVial(hover), hover);
    }
  }
}
