package com.chromascape.base.banking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Picks names from a list against hover text captured from a live client. */
class KnownNamesTest {

  private static final List<String> HERBS =
      List.of("Guam leaf", "Cadantine", "Lantadyme", "Dwarf weed", "Torstol");

  private static final List<String> POTIONS =
      List.of(
          "Cadantine potion (unf)",
          "Cadantine blood potion (unf)",
          "Lantadyme potion (unf)",
          "Dwarf weed potion (unf)",
          "White berries");

  static BufferedImage load(String name) throws IOException {
    try (InputStream in = KnownNamesTest.class.getResourceAsStream("/ocr/" + name)) {
      return ImageIO.read(in);
    }
  }

  @Test
  void picksTheTrueNameFromMisreadText() throws IOException {
    // The reading that once led to "Dw r f weed" being used for a whole session
    for (String capture :
        new String[] {"hover_dwarf_weed_options.png", "hover_dwarf_weed_misread_name.png"}) {
      assertEquals(
          "Dwarf weed",
          KnownNames.match(load(capture), "Use", "UseDwrfweed/2moreoptions", HERBS),
          capture);
    }
  }

  @Test
  void picksNamesOverLightFloors() throws IOException {
    BufferedImage cadantine = load("hover_cadantine_light_floor.png");
    assertEquals(
        "Cadantine potion (unf)",
        KnownNames.match(cadantine, "Use", "UseCadantinepotion(unf)/3moreoptions", POTIONS));
    // Garbled past fitting it from the OCR's letters, but near enough to pick
    assertEquals(
        "Cadantine potion (unf)",
        KnownNames.match(cadantine, "Use", "eCadantepotion(u/op", POTIONS));
    assertEquals(
        "White berries",
        KnownNames.match(
            load("hover_berries_light_floor.png"), "Use", "UseWhiteberries/2moreoptions", POTIONS));
  }

  @Test
  void picksNothingTheScreenDoesNotShow() throws IOException {
    BufferedImage dwarfWeed = load("hover_dwarf_weed_options.png");
    // Close names, none of them shown
    assertNull(KnownNames.match(dwarfWeed, "Use", "UseDwarfweed/2moreoptions", POTIONS));
    // The right name after the wrong verb
    assertNull(KnownNames.match(dwarfWeed, "Clean", "UseDwarfweed/2moreoptions", HERBS));
    assertNull(KnownNames.match(load("hover_none.png"), "Use", "UseDwarfweed", HERBS));
    assertNull(KnownNames.match(dwarfWeed, "Use", "", HERBS));
  }

  @Test
  void matchesOnlyTheWholeName() throws IOException {
    // Each of these starts the hover text, but only the last runs up to the "/"
    List<String> nested = List.of("Cadantine", "Cadantine potion", "Cadantine potion (unf)");
    assertEquals(
        "Cadantine potion (unf)",
        KnownNames.match(
            load("hover_cadantine_light_floor.png"), "Use", "UseCadantinepotion(unf)", nested));
    assertNull(
        KnownNames.match(
            load("hover_cadantine_light_floor.png"), "Use", "UseCadantine", List.of("Cadantine")));
  }

  @Test
  void knowsWhenReadingsAreCloseToNames() {
    assertTrue(KnownNames.nearKnown("UseDwrfweed/2moreoptions", HERBS));
    assertTrue(KnownNames.nearKnown("eCadantepotion(u/op", POTIONS));
    assertFalse(KnownNames.nearKnown("UseVialofwater/2moreoptions", HERBS));
    assertFalse(KnownNames.nearKnown("", HERBS));
  }

  @Test
  void measuresEditsWithinTheReading() {
    assertEquals(0, KnownNames.distanceWithin("dwarfweed", "usedwarfweed/2moreoptions"));
    assertEquals(1, KnownNames.distanceWithin("dwarfweed", "usedwrfweed/2moreoptions"));
    assertEquals(3, KnownNames.distanceWithin("abc", ""));
    assertEquals(List.of("Dwarf weed"), KnownNames.nearest("UseDwrfweed/2moreoptions", HERBS, 1));
  }
}
