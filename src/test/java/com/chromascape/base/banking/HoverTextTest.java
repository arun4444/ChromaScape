package com.chromascape.base.banking;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class HoverTextTest {

  @Test
  void readsTheNameAfterUse() {
    assertEquals(
        "Cadantinepotion(unf)", HoverText.itemName("UseCadantinepotion(unf)/3moreoptions"));
    assertEquals("Dwarfweed", HoverText.itemName("UseDwarfweed/2moreoptions"));
    // The OCR sometimes drops the "/"
    assertEquals("Dwarfweed", HoverText.itemName("UseDwarfweed2moreoptions"));
  }

  @Test
  void stripsGarbledUse() {
    assertEquals("Cadantepotion(u", HoverText.itemName("eCadantepotion(u/op"));
  }
}
