package com.chromascape.scripts.finishedpotions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FinishedPotionScriptTest {

  private static boolean named(String hover, String name) {
    return FinishedPotionScript.namedIn(FinishedPotionScript.letters(hover), name);
  }

  @Test
  void acceptsGarbledUnfinishedPotionHoverText() {
    assertEquals(2, FinishedPotionScript.unfPotionScore("UseCadantinepotion(unf)/3moreoptions"));
    assertEquals(1, FinishedPotionScript.unfPotionScore("eCadantepotion(u/op"));
    assertEquals(0, FinishedPotionScript.unfPotionScore("UseDragonscaledust/3moreoptions"));
  }

  @Test
  void stripsGarbledUse() {
    assertEquals("Cadantepotion(u", FinishedPotionScript.itemName("eCadantepotion(u/op"));
    assertEquals(
        "Cadantinepotion(unf)",
        FinishedPotionScript.itemName("UseCadantinepotion(unf)/3moreoptions"));
  }

  @Test
  void matchesNamesDespiteOcrMisreads() {
    String garbledName = FinishedPotionScript.itemName("eCadantepotion(u/op");
    assertTrue(named("UseCadantinepotion(unf)/3moreoptions", garbledName));
    assertTrue(named("eCadantepotion(u/op", "Cadantine potion (unf)"));
    assertTrue(named("UseLantadymepotion(unf)", "Lantadyme potion (unf)"));
    assertFalse(named("UseCadantinepotion(unf)", "Lantadyme potion (unf)"));
    assertFalse(named("UseAntifirepotion(4)", "Lantadyme potion (unf)"));
  }

  @Test
  void findsTheSecondaryAfterThePotion() {
    String hover = FinishedPotionScript.letters("UseCadantinepotion(unf)->Dragonscle dust");
    String key = FinishedPotionScript.nameKey("Dragon scale dust");
    assertTrue(FinishedPotionScript.fuzzyIndexOf(hover, key, 2) > 5);
  }
}
