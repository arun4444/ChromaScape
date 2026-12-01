package com.chromascape.scripts.finishedpotions;

import com.chromascape.base.banking.CombineItemsScript;
import com.chromascape.base.banking.HoverText;
import com.chromascape.base.banking.LearnedSprite;
import java.awt.Rectangle;
import java.io.File;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Makes finished potions from unfinished potions and a secondary ingredient at a Grand Exchange
 * banker, with AFK breaks between inventories. Written for antifire (Lantadyme potion (unf) +
 * dragon scale dust), but it works for any unfinished potion and secondary: both are recognised
 * from the starting inventory and their names read from the hover text.
 *
 * <p>Loop: use an unfinished potion on the secondary -> press Space on the make dialog -> wait
 * while the game makes all 14 -> AFK break -> open bank -> deposit -> withdraw 14 unfinished
 * potions -> withdraw 14 secondaries -> close bank -> repeat. A session lasts a random 2-4 hours,
 * then the script banks and logs out. It also logs out if it runs out of either supply, or gets
 * confused.
 *
 * <p>Setup: fixed-size layout; bankers highlighted with a pure red (#FF0000) outline; bank withdraw
 * quantity set to "X" = 14; both supplies visible on the bank's open tab; the make dialog's
 * quantity set to "All" (it remembers the last choice). Start with 14 unfinished potions in the
 * first 14 inventory slots and 14 secondaries in the last 14, which is what withdrawing the potions
 * first and the secondaries second gives (bank open or closed).
 *
 * <p>The supplies' pictures are learned from the starting inventory (see {@link LearnedSprite}),
 * and the finished potion's after the first batch. Learned pictures are saved to {@code
 * output/finishedpotions/} for inspection. Every bank withdrawal is confirmed by the hover text,
 * since unfinished and finished potions share the vial's outline and match each other loosely.
 */
public class FinishedPotionScript extends CombineItemsScript {

  private static final Logger logger = LogManager.getLogger(FinishedPotionScript.class);

  private static final File LEARNED_DIR = new File("output/finishedpotions");

  @Override
  protected File outputDir() {
    return LEARNED_DIR;
  }

  @Override
  protected String startHint() {
    return "Start with 14 unfinished potions in the first 14 slots and 14 secondaries (e.g. dragon"
        + " scale dust) in the last 14.";
  }

  /**
   * Reads the names of an unfinished potion and a secondary from their hover text, then learns both
   * pictures from the inventory: the potion from the first 14 slots and the secondary from the last
   * 14. Stops if the inventory is not laid out like that.
   */
  @Override
  protected void learnSupplies() {
    NamedItem potion = readItemName(range(0, BATCH), "Use", HoverText::itemName);
    if (potion.name() == null || !potion.name().contains("(unf)")) {
      saveHoverZone("start_primary");
      stopAtStart(
          "hovered slot "
              + (potion.slot() + 1)
              + " reads '"
              + potion.hover()
              + "', not an unfinished potion");
    }
    primaryName = potion.name();
    reactionPause();

    NamedItem secondary = readItemName(range(BATCH, INVENTORY_SLOTS), "Use", HoverText::itemName);
    if (secondary.name() == null || secondary.name().contains("(unf)")) {
      saveHoverZone("start_secondary");
      stopAtStart(
          "hovered slot "
              + (secondary.slot() + 1)
              + " reads '"
              + secondary.hover()
              + "', not a secondary");
    }
    secondaryName = secondary.name();
    learnSupplySprites(potion.slot(), secondary.slot());
  }

  @Override
  protected String productLabel() {
    return "finished potion";
  }

  /** The unfinished potions (first 14 slots) become the finished ones. */
  @Override
  protected boolean productInFirstHalf() {
    return true;
  }

  /** The unfinished potion, ready to use: "Use Cadantine potion (unf)". */
  @Override
  protected boolean hoverIsPrimary(Hover hover) {
    return hover.shows("Use " + primaryName);
  }

  /** Using the potion on the secondary: "Use Cadantine potion (unf) -> White berries". */
  @Override
  protected boolean hoverOffersSecondary(Hover hover) {
    return hover.shows("Use " + primaryName + " -> " + secondaryName);
  }

  /** The potion already selected: "Use Cadantine potion (unf) -> ...". */
  @Override
  protected boolean somethingSelected(Hover hover) {
    return hover.shows("Use " + primaryName + " ->");
  }

  /**
   * Clicks a bank item only once the hover text names it: unfinished and finished potions match
   * each other's pictures loosely, and the bank holds both.
   */
  @Override
  protected boolean pointAtBankItem(Rectangle found, String name) {
    return hoverShows("bankItem", found, name);
  }
}
