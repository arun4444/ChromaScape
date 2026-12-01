package com.chromascape.scripts.finishedpotions;

import static com.chromascape.base.banking.HoverText.itemName;
import static com.chromascape.base.banking.HoverText.letters;
import static com.chromascape.base.banking.HoverText.nameKey;

import com.chromascape.base.banking.CombineItemsScript;
import com.chromascape.base.banking.LearnedSprite;
import com.chromascape.utils.actions.HoverPhrase;
import com.chromascape.utils.actions.MouseOver;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import java.util.Locale;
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

  /** Slots hovered at the start to get a clean read of the unfinished potion's name. */
  private static final int START_READS = 3;

  /** Hover text reads before deciding the hovered item is not the one wanted. */
  private static final int HOVER_READS = 3;

  @Override
  protected File outputDir() {
    return LEARNED_DIR;
  }

  @Override
  protected String startHint() {
    return "Start with 14 unfinished potions in the first 14 slots and 14 secondaries (e.g. dragon"
        + " scale dust) in the last 14.";
  }

  // ---------------------------------------------------------------------------------------------
  // Learning the supplies
  // ---------------------------------------------------------------------------------------------

  /**
   * Reads the names of an unfinished potion and a secondary from their hover text, then learns both
   * pictures from the inventory: the potion from the first 14 slots and the secondary from the last
   * 14. Stops if the inventory is not laid out like that.
   */
  @Override
  protected void learnSupplies() {
    List<Rectangle> slots = controller().zones().getInventorySlots();

    // The OCR garbles hover text over busy backgrounds ("eCadantepotion(u/op" for "Use Cadantine
    // potion (unf) / 3 more options"), so read a few slots and keep the cleanest read
    int primarySlot = -1;
    Hover hover = null;
    for (int read = 0; read < START_READS; read++) {
      int slot = rng.nextInt(BATCH);
      Hover h = hoverSlot(slots.get(slot));
      if (hover == null || unfPotionScore(h.text()) > unfPotionScore(hover.text())) {
        primarySlot = slot;
        hover = h;
      }
      if (unfPotionScore(hover.text()) == 2) {
        break;
      }
      reactionPause();
    }
    // The OCR drops spaces ("Cadantinepotion(unf)"); confirmName puts them back
    String primary = confirmName(hover, itemName(hover.text()));
    if (unfPotionScore(hover.text()) == 0 || primary == null) {
      saveHoverZone("start_primary");
      stopAtStart(
          "hovered slot " + (primarySlot + 1) + " reads '" + hover + "', not an unfinished potion");
    }
    primaryName = primary;
    reactionPause();

    int secondarySlot = -1;
    for (int read = 0; read < START_READS; read++) {
      secondarySlot = BATCH + rng.nextInt(slots.size() - BATCH);
      hover = hoverSlot(slots.get(secondarySlot));
      if (letters(hover.text()).startsWith("use") && unfPotionScore(hover.text()) == 0) {
        break;
      }
      reactionPause();
    }
    String secondary = confirmName(hover, itemName(hover.text()));
    secondaryName = secondary == null ? itemName(hover.text()) : secondary;
    if (unfPotionScore(hover.text()) > 0
        || secondary == null
        || nameKey(secondaryName).length() < 4) {
      saveHoverZone("start_secondary");
      stopAtStart(
          "hovered slot " + (secondarySlot + 1) + " reads '" + hover + "', not a secondary");
    }

    // Move away so the hover text and cursor do not cover any slot while learning
    waitRandomMillis(200, 600);
    driftIntoGameView();
    waitRandomMillis(300, 700);

    BufferedImage window = ScreenManager.captureWindow();
    primarySprite = LearnedSprite.learn(window, slots.subList(0, BATCH));
    if (primarySprite == null) {
      stopAtStart("the first 14 inventory slots do not all hold the same unfinished potion");
    }
    secondarySprite = LearnedSprite.learn(window, slots.subList(BATCH, slots.size()));
    if (secondarySprite == null) {
      stopAtStart("the last 14 inventory slots do not all hold the same secondary");
    }
    if (scoreAt(primarySprite, window, slots.get(primarySlot)) > EXACT
        || scoreAt(secondarySprite, window, slots.get(secondarySlot)) > EXACT) {
      stopAtStart("the hovered items are not the ones filling the inventory");
    }
    primarySprite.save(new File(LEARNED_DIR, "primary.png"));
    secondarySprite.save(new File(LEARNED_DIR, "secondary.png"));
    logger.info(
        "Making potions from '{}' and '{}' ({} px and {} px pictures learned)",
        primaryName,
        secondaryName,
        primarySprite.pixels(),
        secondarySprite.pixels());
  }

  /**
   * How surely a hover text names an unfinished potion: 2 for a clean "Use ... (unf)", 1 for a
   * garbled read that still shows "unf", "potion" or "(u", 0 for none of those.
   */
  static int unfPotionScore(String hover) {
    String l = letters(hover);
    if (l.startsWith("use") && l.contains("unf")) {
      return 2;
    }
    String lower = hover.toLowerCase(Locale.ROOT).replaceAll("\\s", "");
    return l.contains("unf") || l.contains("potion") || lower.contains("(u") ? 1 : 0;
  }

  /**
   * Moves onto a human-chosen point in {@code rect} and reads the hover text, without clicking.
   *
   * @return whether the hover text names {@code name}
   */
  private boolean hoverConfirms(String key, Rectangle rect, String name) {
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick(key, rect, from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    waitRandomMillis(150, 350);
    BufferedImage hover = HoverPhrase.capture(this);
    // After a short move (e.g. to the next bank slot) the first capture can still show the
    // previous item's text, so look a few times before deciding
    for (int read = 1; !HoverPhrase.find(hover, name).shown() && read < HOVER_READS; read++) {
      waitRandomMillis(150, 250);
      hover = HoverPhrase.capture(this);
    }
    if (HoverPhrase.find(hover, name).shown()) {
      return true;
    }
    logger.warn("Hover text '{}' is not {}; not clicking", MouseOver.getText(hover), name);
    saveHoverZone(key);
    return false;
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
    return hoverConfirms("bankItem", found, name);
  }
}
