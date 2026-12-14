package com.chromascape.scripts.herbcleaner;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.chromascape.utils.actions.HoverPhrase;
import java.awt.image.BufferedImage;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

/** The herb's name in the OCR's readings of "Clean Grimy dwarf weed / 1 more options". */
class HerbCleanerScriptTest {

  @Test
  void readsTheGrimyHerbsName() {
    assertEquals(
        "Grimy dwarf weed", HerbCleanerScript.grimyName("Clean Grimy dwarf weed / 1 more options"));
    assertEquals("Grimydwarfweed", HerbCleanerScript.grimyName("CleanGrimydwarfweed/1moreoptions"));
    assertEquals("Grimydwarfweed", HerbCleanerScript.grimyName("ClnGrimydwarfweed1moreoptions"));
  }

  @Test
  void findsNoNameWithoutGrimy() {
    // A garbled "Grimy" or another item: confirmName then fails and the script tries another slot
    assertEquals("", HerbCleanerScript.grimyName("nGrimIwarfweed/mreoio"));
    assertEquals("", HerbCleanerScript.grimyName("UseDwarfweed"));
    assertEquals("", HerbCleanerScript.grimyName("Walk here"));
  }

  @Test
  void listsEachGrimyHerbOnceInTheHoverFont() {
    BufferedImage blank = new BufferedImage(400, 26, BufferedImage.TYPE_INT_RGB);
    for (String name : HerbCleanerScript.GRIMY_HERBS) {
      assertDoesNotThrow(() -> HoverPhrase.find(blank, "Clean " + name), name);
    }
    assertEquals(
        HerbCleanerScript.GRIMY_HERBS.size(), new HashSet<>(HerbCleanerScript.GRIMY_HERBS).size());
  }
}
