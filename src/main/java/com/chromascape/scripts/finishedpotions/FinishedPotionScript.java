package com.chromascape.scripts.finishedpotions;

import com.chromascape.base.banking.CombineItemsScript;
import com.chromascape.base.banking.HoverText;
import com.chromascape.base.banking.KnownNames;
import com.chromascape.base.banking.LearnedSprite;
import java.awt.Rectangle;
import java.io.File;
import java.util.List;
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

  /**
   * Every unfinished potion, as its hover text names it: "Use Lantadyme potion (unf)". Quest-only
   * ones are left out. Names from the OSRS Wiki's Herblore recipes (oldschool.runescape.wiki),
   * downloaded 2026-12-13.
   */
  static final List<String> UNFINISHED_POTIONS =
      List.of(
          "Guam potion (unf)",
          "Marrentill potion (unf)",
          "Tarromin potion (unf)",
          "Harralander potion (unf)",
          "Ranarr potion (unf)",
          "Toadflax potion (unf)",
          "Irit potion (unf)",
          "Avantoe potion (unf)",
          "Kwuarm potion (unf)",
          "Elkhorn potion (unf)",
          "Magic essence (unf)",
          "Huasca potion (unf)",
          "Pillar potion (unf)",
          "Snapdragon potion (unf)",
          "Cadantine potion (unf)",
          "Antidote+ (unf)",
          "Lantadyme potion (unf)",
          "Dwarf weed potion (unf)",
          "Weapon poison+ (unf)",
          "Torstol potion (unf)",
          "Antidote++ (unf)",
          "Cadantine blood potion (unf)",
          "Weapon poison++ (unf)",
          "Umbral potion (unf)");

  /**
   * Every secondary added to an unfinished potion whose first option is "Use", as its hover text
   * names it: "Use Dragon scale dust". Edible ones (jangerberries, toad's legs) offer "Eat" and
   * cannot be read; quest-only ones are left out. Names from the OSRS Wiki's Herblore recipes
   * (oldschool.runescape.wiki), downloaded 2026-12-13.
   */
  static final List<String> SECONDARIES =
      List.of(
          "Eye of newt",
          "Unicorn horn dust",
          "Limpwurt root",
          "Ashes",
          "Red spiders' eggs",
          "Volcanic ash",
          "Chocolate dust",
          "White berries",
          "Goat horn dust",
          "Snape grass",
          "Mort myre fungus",
          "Kebbit teeth dust",
          "Aldarium",
          "Squid paste",
          "Gorak claw powder",
          "Dragon scale dust",
          "Haddock eye",
          "Crab paste",
          "Yew roots",
          "Wine of Zamorak",
          "Potato cactus",
          "Magic roots",
          "Crushed nest",
          "Demonic tallow",
          "Poison ivy berries",
          "Nihil dust",
          "Lily of the Sands",
          "Rainbow crab paste");

  /**
   * Everything made from an unfinished potion and one secondary, in each dose, as its hover text
   * names it: "Drink Antifire potion(3)", or "Use Weapon poison" for those that cannot be drunk.
   * Used to say so when the inventory starts with finished potions. Names from the OSRS Wiki's
   * Herblore recipes (oldschool.runescape.wiki), downloaded 2026-12-13.
   */
  static final List<String> FINISHED_POTIONS =
      List.of(
          "Attack potion(1)",
          "Attack potion(2)",
          "Attack potion(3)",
          "Attack potion(4)",
          "Antipoison(1)",
          "Antipoison(2)",
          "Antipoison(3)",
          "Antipoison(4)",
          "Strength potion(1)",
          "Strength potion(2)",
          "Strength potion(3)",
          "Strength potion(4)",
          "Serum 207 (1)",
          "Serum 207 (2)",
          "Serum 207 (3)",
          "Serum 207 (4)",
          "Restore potion(1)",
          "Restore potion(2)",
          "Restore potion(3)",
          "Restore potion(4)",
          "Compost potion(1)",
          "Compost potion(2)",
          "Compost potion(3)",
          "Compost potion(4)",
          "Energy potion(1)",
          "Energy potion(2)",
          "Energy potion(3)",
          "Energy potion(4)",
          "Defence potion(1)",
          "Defence potion(2)",
          "Defence potion(3)",
          "Defence potion(4)",
          "Agility potion(1)",
          "Agility potion(2)",
          "Agility potion(3)",
          "Agility potion(4)",
          "Combat potion(1)",
          "Combat potion(2)",
          "Combat potion(3)",
          "Combat potion(4)",
          "Prayer potion(1)",
          "Prayer potion(2)",
          "Prayer potion(3)",
          "Prayer potion(4)",
          "Super attack(1)",
          "Super attack(2)",
          "Super attack(3)",
          "Super attack(4)",
          "Superantipoison(1)",
          "Superantipoison(2)",
          "Superantipoison(3)",
          "Superantipoison(4)",
          "Fishing potion(1)",
          "Fishing potion(2)",
          "Fishing potion(3)",
          "Fishing potion(4)",
          "Super energy(1)",
          "Super energy(2)",
          "Super energy(3)",
          "Super energy(4)",
          "Hunter potion(1)",
          "Hunter potion(2)",
          "Hunter potion(3)",
          "Hunter potion(4)",
          "Goading potion(1)",
          "Goading potion(2)",
          "Goading potion(3)",
          "Goading potion(4)",
          "Super strength(1)",
          "Super strength(2)",
          "Super strength(3)",
          "Super strength(4)",
          "Haemostatic poultice",
          "Magic essence(1)",
          "Magic essence(2)",
          "Magic essence(3)",
          "Magic essence(4)",
          "Prayer regeneration potion(1)",
          "Prayer regeneration potion(2)",
          "Prayer regeneration potion(3)",
          "Prayer regeneration potion(4)",
          "Weapon poison",
          "Super fishing potion(1)",
          "Super fishing potion(2)",
          "Super fishing potion(3)",
          "Super fishing potion(4)",
          "Super restore(1)",
          "Super restore(2)",
          "Super restore(3)",
          "Super restore(4)",
          "Super defence(1)",
          "Super defence(2)",
          "Super defence(3)",
          "Super defence(4)",
          "Super hunter potion(1)",
          "Super hunter potion(2)",
          "Super hunter potion(3)",
          "Super hunter potion(4)",
          "Antidote+(1)",
          "Antidote+(2)",
          "Antidote+(3)",
          "Antidote+(4)",
          "Antifire potion(1)",
          "Antifire potion(2)",
          "Antifire potion(3)",
          "Antifire potion(4)",
          "Ranging potion(1)",
          "Ranging potion(2)",
          "Ranging potion(3)",
          "Ranging potion(4)",
          "Weapon poison(+)",
          "Magic potion(1)",
          "Magic potion(2)",
          "Magic potion(3)",
          "Magic potion(4)",
          "Zamorak brew(1)",
          "Zamorak brew(2)",
          "Zamorak brew(3)",
          "Zamorak brew(4)",
          "Antidote++(1)",
          "Antidote++(2)",
          "Antidote++(3)",
          "Antidote++(4)",
          "Bastion potion(1)",
          "Bastion potion(2)",
          "Bastion potion(3)",
          "Bastion potion(4)",
          "Battlemage potion(1)",
          "Battlemage potion(2)",
          "Battlemage potion(3)",
          "Battlemage potion(4)",
          "Saradomin brew(1)",
          "Saradomin brew(2)",
          "Saradomin brew(3)",
          "Saradomin brew(4)",
          "Surge potion(1)",
          "Surge potion(2)",
          "Surge potion(3)",
          "Surge potion(4)",
          "Weapon poison(++)",
          "Ancient brew(1)",
          "Ancient brew(2)",
          "Ancient brew(3)",
          "Ancient brew(4)",
          "Menaphite remedy(1)",
          "Menaphite remedy(2)",
          "Menaphite remedy(3)",
          "Menaphite remedy(4)",
          "Armadyl brew(1)",
          "Armadyl brew(2)",
          "Armadyl brew(3)",
          "Armadyl brew(4)",
          "Anti-venom+(1)",
          "Anti-venom+(2)",
          "Anti-venom+(3)",
          "Anti-venom+(4)");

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
    NamedItem potion =
        readItemName(range(0, BATCH), "Use", HoverText::itemName, UNFINISHED_POTIONS);
    if (potion.name() == null || !potion.name().contains("(unf)")) {
      saveHoverZone("start_primary");
      // Most finished potions offer "Drink" first, so they never read as "Use ..."; weapon poison
      // and the like offer "Use"
      String finished =
          KnownNames.match(
              potion.hover().image(), "Drink", potion.hover().text(), FINISHED_POTIONS);
      if (finished == null) {
        finished =
            KnownNames.match(
                potion.hover().image(), "Use", potion.hover().text(), FINISHED_POTIONS);
      }
      if (finished != null) {
        stopAtStart(
            "hovered slot "
                + (potion.slot() + 1)
                + " holds "
                + finished
                + ", a finished potion; start with unfinished ones");
      }
      stopAtStart(
          "hovered slot "
              + (potion.slot() + 1)
              + " reads '"
              + potion.hover()
              + "', not an unfinished potion");
    }
    primaryName = potion.name();
    reactionPause();

    // The unfinished potions are listed too, so one in the last 14 slots is named and stopped at
    List<String> known =
        java.util.stream.Stream.concat(SECONDARIES.stream(), UNFINISHED_POTIONS.stream()).toList();
    NamedItem secondary =
        readItemName(range(BATCH, INVENTORY_SLOTS), "Use", HoverText::itemName, known);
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
