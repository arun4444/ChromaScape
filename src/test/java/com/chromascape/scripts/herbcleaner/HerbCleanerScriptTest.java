package com.chromascape.scripts.herbcleaner;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HerbCleanerScriptTest {

  @Test
  void acceptsCleanHoverTextDespiteOcrMisreads() {
    for (String hover :
        new String[] {
          "Clean Grimy dwarf weed / 1 more options",
          "CleanGrimydwarfweed",
          "ClnGrimydwarfweed",
          "nGrimIwarfweed/mreoio",
          "nGrimidwarfweed",
        }) {
      assertTrue(HerbCleanerScript.hoverOffers(hover, "clean"), hover);
    }
  }

  @Test
  void rejectsHoverTextThatDoesNotOfferClean() {
    for (String hover :
        new String[] {
          "Use Dwarf weed / 1 more options",
          "UseDwarfweed",
          "UseGrimydwarfweed",
          "Walk here",
          "",
        }) {
      assertFalse(HerbCleanerScript.hoverOffers(hover, "clean"), hover);
    }
  }
}
