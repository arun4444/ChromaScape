package com.chromascape.utils.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Checks known phrases against hover text captured from a live client. */
class HoverPhraseTest {

  private static BufferedImage load(String name) throws IOException {
    try (InputStream in = HoverPhraseTest.class.getResourceAsStream("/ocr/" + name)) {
      return ImageIO.read(in);
    }
  }

  private static void assertShown(String capture, String phrase) throws IOException {
    HoverPhrase.Match m = HoverPhrase.find(load(capture), phrase);
    assertTrue(m.shown(), "'" + phrase + "' in " + capture + " scored " + m.score());
  }

  private static void assertNotShown(String capture, String phrase) throws IOException {
    HoverPhrase.Match m = HoverPhrase.find(load(capture), phrase);
    assertFalse(m.shown(), "'" + phrase + "' in " + capture + " scored " + m.score());
  }

  @Test
  void findsTheWholeHoverText() throws IOException {
    assertShown("hover_inventory.png", "Inventory");
    assertShown("hover_walk_here.png", "Walk here");
    assertShown("hover_use_cadantine.png", "Use Cadantine -> Cadantine");
    assertShown(
        "hover_use_on_berries_light_floor.png", "Use Cadantine potion (unf) -> White berries");
    assertShown("hover_cadantine_light_floor.png", "Use Cadantine potion (unf) / 3 more options");
  }

  @Test
  void findsTextWhereReadingItFails() throws IOException {
    // Over a player: reading drops or garbles letters here
    assertShown("hover_cadantine_over_arm.png", "Use Cadantine -> Cadantine");
    assertShown("hover_use_on_vial_over_player.png", "-> Vial of water");
    // Saved by the unfinished potion script when reading could not find "Vial"
    assertShown("hover_use_on_vial_misread.png", "-> Vial of water");
    assertShown("hover_dwarf_weed_options.png", "Use Dwarf weed");
  }

  @Test
  void rejectsPhrasesThatShareMostLetters() throws IOException {
    assertNotShown("hover_use_on_vial_over_player.png", "Use Cadantine");
    assertNotShown("hover_use_on_vial_over_player.png", "Use Lantadyme potion (unf)");
    assertNotShown("hover_use_cadantine.png", "Use Grimy cadantine");
    assertNotShown("hover_cadantine_light_floor.png", "Use Lantadyme potion (unf)");
    assertNotShown("hover_dwarf_weed_options.png", "Use Dwarfweed");
    assertNotShown("hover_dwarf_weed_options.png", "-> Vial of water");
  }

  @Test
  void rejectsWrongEndingAfterMatchingStart() throws IOException {
    // Nothing selected: these once passed on the strength of the matching start alone
    assertNotShown("hover_dwarf_weed_options.png", "Use Dwarf weed ->");
    assertNotShown("hover_cadantine_light_floor.png", "Use Cadantine potion (unf) ->");
    assertShown("hover_use_on_berries_light_floor.png", "Use Cadantine potion (unf) ->");
    assertShown("hover_use_cadantine.png", "Use Cadantine ->");
  }

  @Test
  void findsNothingWithoutHoverText() throws IOException {
    for (String phrase : new String[] {"Use", "Inventory", "Vial of water", "Walk here"}) {
      assertNotShown("hover_none.png", phrase);
    }
  }

  @Test
  void reportsWhereThePhraseStarts() throws IOException {
    BufferedImage img = load("hover_use_on_vial_over_player.png");
    int use = HoverPhrase.find(img, "Use").x();
    int vial = HoverPhrase.find(img, "Vial of water").x();
    assertTrue(use < 20, "'Use' starts the text, at " + use);
    assertTrue(vial > use + 80, "the vial comes after the herb's name, at " + vial);
  }

  @Test
  void restoresSpacesDroppedByReading() throws IOException {
    HoverPhrase.Match herb =
        HoverPhrase.findIgnoringSpaces(load("hover_dwarf_weed_options.png"), "UseDwarfweed");
    assertTrue(herb.shown(), "scored " + herb.score());
    assertEquals("Use Dwarf weed", herb.text());

    HoverPhrase.Match vial =
        HoverPhrase.findIgnoringSpaces(
            load("hover_use_on_vial_over_player.png"), "Lantadyme->Vialofwater");
    assertEquals("Lantadyme -> Vial of water", vial.text());

    HoverPhrase.Match potion =
        HoverPhrase.findIgnoringSpaces(
            load("hover_cadantine_light_floor.png"), "UseCadantinepotion(unf)");
    assertTrue(potion.shown(), "scored " + potion.score());
    assertEquals("Use Cadantine potion (unf)", potion.text());
  }

  @Test
  void rejectsSpacesStandingInForAMissingLetter() throws IOException {
    // The OCR once read "Dwarf weed" as "Dwrfweed"; two spaces fitted where the "a" is, the name
    // scored 0.99 as "Dw r f weed" and was used for a whole session until a click fell short
    for (String capture :
        new String[] {"hover_dwarf_weed_options.png", "hover_dwarf_weed_misread_name.png"}) {
      // Before, both passed on the overall score and failed only on a letter scoring 0.7 to 0.8,
      // close enough to the limit to pass on another capture; now the filled spaces sink them
      BufferedImage img = load(capture);
      HoverPhrase.Match misread = HoverPhrase.findIgnoringSpaces(img, "UseDwrfweed");
      assertTrue(
          misread.score() < HoverPhrase.THRESHOLD,
          capture + ": matched as '" + misread.text() + "', scoring " + misread.score());
      HoverPhrase.Match spaced = HoverPhrase.find(img, "Use Dw r f weed");
      assertEquals(0, spaced.worstLetter(), capture + ": the filled space should score 0");
      assertShown(capture, "Use Dwarf weed");
    }
  }

  @Test
  void ignoresTextDrawnBelowTheHoverText() throws IOException {
    // While banking, "The Bank of Gielinor" sits just below the hover text. Its letters, shadowed
    // like hover text, reached into the descender rows of the space before "potion" and filled it,
    // so the finished potion script found no potion to withdraw and logged out
    String capture = "hover_withdraw_over_bank_title.png";
    assertShown(capture, "Dwarf weed potion (unf)");
    assertShown(capture, "Withdraw-14 Dwarf weed potion (unf) / 9 more options");
    assertTrue(HoverPhrase.find(load(capture), "Dwarf weed potion (unf)").confident());
    assertNotShown(capture, "Dwarf weed potion (unf) ->");
    assertNotShown(capture, "Lantadyme potion (unf)");
  }

  @Test
  void ignoresTheBankTitleOnTheBaseline() throws IOException {
    // The title's top row lies on the hover text's baseline. Here the hover text fell 2 px further
    // left than in hover_withdraw_over_bank_title.png, so that row showed in the space before
    // "potion" instead of under the "d", and the finished potion script logged out on its second
    // bank trip
    String capture = "hover_withdraw_over_bank_title_2.png";
    assertShown(capture, "Dwarf weed potion (unf)");
    assertShown(capture, "Withdraw-14 Dwarf weed potion (unf) / 9 more options");
    assertTrue(HoverPhrase.find(load(capture), "Dwarf weed potion (unf)").confident());
    assertNotShown(capture, "Lantadyme potion (unf)");
  }

  @Test
  void trueNamesMatchConfidently() throws IOException {
    assertTrue(
        HoverPhrase.findIgnoringSpaces(load("hover_dwarf_weed_options.png"), "UseDwarfweed")
            .confident());
    assertTrue(
        HoverPhrase.findIgnoringSpaces(
                load("hover_cadantine_light_floor.png"), "UseCadantinepotion(unf)")
            .confident());
    assertTrue(HoverPhrase.find(load("hover_cadantine_over_arm.png"), "Use Cadantine").confident());
  }

  @Test
  void rejectsLettersTheFontLacks() {
    assertThrows(
        IllegalArgumentException.class,
        () -> HoverPhrase.find(new BufferedImage(50, 26, BufferedImage.TYPE_INT_RGB), "中"));
  }
}
