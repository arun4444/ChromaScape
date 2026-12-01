package com.chromascape.scripts.finishedpotions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chromascape.base.banking.HoverText;
import org.junit.jupiter.api.Test;

class FinishedPotionScriptTest {

  private static boolean named(String hover, String name) {
    return HoverText.namedIn(HoverText.letters(hover), name);
  }

  @Test
  void acceptsGarbledUnfinishedPotionHoverText() {
    assertEquals(2, FinishedPotionScript.unfPotionScore("UseCadantinepotion(unf)/3moreoptions"));
    assertEquals(1, FinishedPotionScript.unfPotionScore("eCadantepotion(u/op"));
    assertEquals(0, FinishedPotionScript.unfPotionScore("UseDragonscaledust/3moreoptions"));
  }

  @Test
  void stripsGarbledUse() {
    assertEquals("Cadantepotion(u", HoverText.itemName("eCadantepotion(u/op"));
    assertEquals(
        "Cadantinepotion(unf)", HoverText.itemName("UseCadantinepotion(unf)/3moreoptions"));
  }

  @Test
  void matchesNamesDespiteOcrMisreads() {
    String garbledName = HoverText.itemName("eCadantepotion(u/op");
    assertTrue(named("UseCadantinepotion(unf)/3moreoptions", garbledName));
    assertTrue(named("eCadantepotion(u/op", "Cadantine potion (unf)"));
    assertTrue(named("UseLantadymepotion(unf)", "Lantadyme potion (unf)"));
    assertFalse(named("UseCadantinepotion(unf)", "Lantadyme potion (unf)"));
    assertFalse(named("UseAntifirepotion(4)", "Lantadyme potion (unf)"));
  }

  @Test
  void findsTheSecondaryAfterThePotion() {
    String hover = HoverText.letters("UseCadantinepotion(unf)->Dragonscle dust");
    String key = HoverText.nameKey("Dragon scale dust");
    assertTrue(HoverText.fuzzyIndexOf(hover, key, 2) > 5);
  }
}
