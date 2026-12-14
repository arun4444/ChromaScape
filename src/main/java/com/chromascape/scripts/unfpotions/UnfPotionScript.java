package com.chromascape.scripts.unfpotions;

import com.chromascape.base.banking.CombineItemsScript;
import com.chromascape.base.banking.HoverText;
import com.chromascape.base.banking.LearnedSprite;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Makes unfinished potions from clean herbs and vials of water at a Grand Exchange banker, with AFK
 * breaks between inventories.
 *
 * <p>Loop: use a herb on a vial -> press Space on the make dialog -> wait while the game makes all
 * 14 -> AFK break -> open bank -> deposit -> withdraw 14 herbs -> withdraw 14 vials -> close bank
 * -> repeat. A session lasts a random 2-4 hours, then the script banks and logs out. It also logs
 * out if it runs out of herbs or vials, or gets confused.
 *
 * <p>Setup: fixed-size layout; bankers highlighted with a pure red (#FF0000) outline; bank withdraw
 * quantity set to "X" = 14; the clean herb and the vial of water both visible on the bank's open
 * tab; the make dialog's quantity set to "All" (it remembers the last choice). Start with 14 clean
 * herbs in the first 14 inventory slots and 14 vials of water in the last 14, which is what
 * withdrawing herbs first and vials second gives (bank open or closed).
 *
 * <p>No per-herb screenshots are needed: the herb's and vial's pictures are learned from the
 * starting inventory (see {@link LearnedSprite}), and the unfinished potion's after the first
 * batch. Learned pictures are saved to {@code output/unfpotions/} for inspection.
 */
public class UnfPotionScript extends CombineItemsScript {

  private static final Logger logger = LogManager.getLogger(UnfPotionScript.class);

  private static final File LEARNED_DIR = new File("output/unfpotions");

  /** The vial's name as the hover text shows it. */
  private static final String VIAL = "Vial of water";

  /**
   * Every herb, coral or flower that makes an unfinished potion with a vial of water, as its hover
   * text names it: "Use Dwarf weed". Names from the OSRS Wiki's Herblore recipes
   * (oldschool.runescape.wiki), downloaded 2026-12-13.
   */
  static final List<String> CLEAN_HERBS =
      List.of(
          "Guam leaf",
          "Marrentill",
          "Tarromin",
          "Harralander",
          "Ranarr weed",
          "Toadflax",
          "Irit leaf",
          "Avantoe",
          "Kwuarm",
          "Elkhorn coral",
          "Star flower",
          "Huasca",
          "Pillar coral",
          "Snapdragon",
          "Cadantine",
          "Lantadyme",
          "Dwarf weed",
          "Torstol",
          "Umbral coral");

  @Override
  protected File outputDir() {
    return LEARNED_DIR;
  }

  @Override
  protected String startHint() {
    return "Start with 14 clean herbs in the first 14 slots and 14 vials of water in the last 14.";
  }

  /**
   * Reads the herb's name from its hover text, checks a vial's, then learns both pictures from the
   * inventory: the herb from the first 14 slots and the vial from the last 14. Stops if the
   * inventory is not laid out like that.
   */
  @Override
  protected void learnSupplies() {
    secondaryName = "vials of water";

    // "Use Dwarf weed": a grimy herb offers "Clean" instead, so it never confirms
    NamedItem herb = readItemName(range(0, BATCH), "Use", HoverText::itemName, CLEAN_HERBS);
    String lower = herb.name() == null ? "" : herb.name().toLowerCase(Locale.ROOT);
    if (herb.name() == null || lower.contains("vial") || lower.contains("(unf)")) {
      saveHoverZone("start_herb");
      stopAtStart(
          "hovered slot " + (herb.slot() + 1) + " reads '" + herb.hover() + "', not a clean herb");
    }
    primaryName = herb.name();
    reactionPause();

    List<Rectangle> slots = controller().zones().getInventorySlots();
    int vialSlot = BATCH + rng.nextInt(slots.size() - BATCH);
    Hover hover = hoverSlot(slots.get(vialSlot));
    if (!hover.shows("Use " + VIAL)) {
      saveHoverZone("start_vial");
      stopAtStart("hovered slot " + (vialSlot + 1) + " reads '" + hover + "', not a vial of water");
    }
    learnSupplySprites(herb.slot(), vialSlot);
  }

  @Override
  protected String productLabel() {
    return "unfinished potion";
  }

  /** The vials of water (last 14 slots) become the unfinished potions. */
  @Override
  protected boolean productInFirstHalf() {
    return false;
  }

  /** A clean herb, ready to use: "Use Dwarf weed". A grimy herb reads "Use Grimy dwarf weed". */
  @Override
  protected boolean hoverIsPrimary(Hover hover) {
    return hover.shows("Use " + primaryName);
  }

  /** The herb already selected: "Use Dwarf weed -> ...". */
  @Override
  protected boolean somethingSelected(Hover hover) {
    return hover.shows("Use " + primaryName + " ->");
  }

  /** Using the herb on a vial: "Use Dwarf weed -> Vial of water". */
  @Override
  protected boolean hoverOffersSecondary(Hover hover) {
    return hover.shows("Use " + primaryName + " -> " + VIAL);
  }

  /** A herb must match exactly, since a grimy herb matches its clean picture loosely. */
  @Override
  protected double bankMatchLimit(Item kind) {
    return kind == Item.PRIMARY ? EXACT : MATCH;
  }

  /**
   * A vial is see-through glass, so the bank's background shows through it and it never matches its
   * inventory picture exactly; a loose match counts, as long as the spot looks more like a vial of
   * water than an unfinished potion (the bank holds those too).
   */
  @Override
  protected boolean rejectBankMatch(Item kind, Rectangle found) {
    if (kind != Item.SECONDARY || productSprite == null) {
      return false;
    }
    BufferedImage spot = ScreenManager.captureZone(pad(found, 3));
    double asVial = matchScore(secondarySprite, spot);
    double asUnf = matchScore(productSprite, spot);
    if (asUnf < asVial) {
      logger.info(
          "Best vial match looks like an unfinished potion ({} vs {}); no vials of water found",
          String.format("%.4f", asUnf),
          String.format("%.4f", asVial));
      saveFrame("bank_no_vial");
      return true;
    }
    return false;
  }

  /**
   * Clicks a vial in the bank only once the hover text names it: its picture matches loosely, so
   * the best match can be a gap or a look-alike, and clicking that withdraws nothing. Herbs match
   * exactly and are clicked without the check.
   */
  @Override
  protected boolean pointAtBankItem(Rectangle found, String name) {
    if (name.equals(secondaryName)) {
      return hoverShows("bankItem", found, VIAL);
    }
    return super.pointAtBankItem(found, name);
  }

  /**
   * Only a vial of water and an unfinished potion share an outline; a herb never looks like the
   * potion.
   */
  @Override
  protected boolean productLookalike(Item supply) {
    return supply == Item.SECONDARY;
  }
}
