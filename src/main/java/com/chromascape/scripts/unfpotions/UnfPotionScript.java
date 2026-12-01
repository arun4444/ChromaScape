package com.chromascape.scripts.unfpotions;

import com.chromascape.base.banking.CombineItemsScript;
import com.chromascape.base.banking.LearnedSprite;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

  /**
   * The target of "Use &lt;herb&gt; -&gt; Vial of water" as the OCR reads it. It often garbles
   * "Vial" ("Vil", "Vl", "Val"), drops spaces, and loses or mangles "of water" over busy
   * backgrounds ("Vialw", "Vialor"), so either a loose "vial" or "water" will do. The vial's
   * picture is checked separately, so this only has to show a herb is being used on something
   * vial-like.
   */
  private static final Pattern VIAL_TARGET = Pattern.compile("v[a-z]{0,2}l|water");

  @Override
  protected File outputDir() {
    return LEARNED_DIR;
  }

  @Override
  protected String startHint() {
    return "Start with 14 clean herbs in the first 14 slots and 14 vials of water in the last 14.";
  }

  // ---------------------------------------------------------------------------------------------
  // Learning the supplies
  // ---------------------------------------------------------------------------------------------

  /**
   * Checks the hover text of a herb and a vial, then learns both pictures from the inventory: the
   * herb from the first 14 slots and the vial from the last 14. Stops if the inventory is not laid
   * out like that.
   */
  @Override
  protected void learnSupplies() {
    secondaryName = "vials of water";
    List<Rectangle> slots = controller().zones().getInventorySlots();

    int herbSlot = rng.nextInt(BATCH);
    String hover = hoverSlot(slots.get(herbSlot));
    String lower = hover.toLowerCase(Locale.ROOT);
    if (!lower.startsWith("use") || lower.contains("grimy") || lower.contains("vial")) {
      saveHoverZone("start_herb");
      stopAtStart("hovered slot " + (herbSlot + 1) + " reads '" + hover + "', not a clean herb");
    }
    // "UseCadantine/2moreoptions"; the OCR sometimes drops the "/"
    primaryName =
        hover.substring(3).replaceAll("/.*$", "").replaceAll("\\d*moreoptions?$", "").trim();
    reactionPause();
    int vialSlot = BATCH + rng.nextInt(slots.size() - BATCH);
    hover = hoverSlot(slots.get(vialSlot));
    // Only "vial": the picture check below confirms it is the vial filling the inventory
    if (!hover.toLowerCase(Locale.ROOT).contains("vial")) {
      saveHoverZone("start_vial");
      stopAtStart("hovered slot " + (vialSlot + 1) + " reads '" + hover + "', not a vial of water");
    }

    // Move away so the hover text and cursor do not cover any slot while learning
    waitRandomMillis(200, 600);
    driftIntoGameView();
    waitRandomMillis(300, 700);

    BufferedImage window = ScreenManager.captureWindow();
    primarySprite = LearnedSprite.learn(window, slots.subList(0, BATCH));
    if (primarySprite == null) {
      stopAtStart("the first 14 inventory slots do not all hold the same herb");
    }
    secondarySprite = LearnedSprite.learn(window, slots.subList(BATCH, slots.size()));
    if (secondarySprite == null) {
      stopAtStart("the last 14 inventory slots do not all hold vials of water");
    }
    if (scoreAt(primarySprite, window, slots.get(herbSlot)) > EXACT
        || scoreAt(secondarySprite, window, slots.get(vialSlot)) > EXACT) {
      stopAtStart("the hovered items are not the ones filling the inventory");
    }
    primarySprite.save(new File(LEARNED_DIR, "herb.png"));
    secondarySprite.save(new File(LEARNED_DIR, "vial.png"));
    logger.info(
        "Making unfinished potions from '{}' ({} px herb, {} px vial pictures learned)",
        primaryName,
        primarySprite.pixels(),
        secondarySprite.pixels());
  }

  /** Whether the hover text names a vial after "Use (herb)", allowing for OCR misreads. */
  static boolean offersVial(String lowerHover) {
    Matcher m = VIAL_TARGET.matcher(lowerHover);
    return m.find() && m.start() > "use".length() + 2;
  }

  /** Whether the hover text shows an item already selected: "Use (herb) -> (item)". */
  @Override
  protected boolean somethingSelected(String hover) {
    String lowerHover = hover.toLowerCase(Locale.ROOT);
    String herb = primaryName.toLowerCase(Locale.ROOT);
    int first = lowerHover.indexOf(herb);
    boolean herbTwice = first >= 0 && lowerHover.indexOf(herb, first + herb.length()) >= 0;
    return lowerHover.contains(">") || herbTwice;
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

  /** A clean herb: "Use (herb)", and neither a grimy herb nor a vial. */
  @Override
  protected boolean hoverIsPrimary(String hover) {
    String lower = hover.toLowerCase(Locale.ROOT);
    return lower.startsWith("use") && !lower.contains("grimy") && !lower.contains("vial");
  }

  /**
   * "Use (herb) -> Vial of water": the vial comes after the herb's name. Punctuation such as "->"
   * is the hardest for the OCR, so it is not relied on.
   */
  @Override
  protected boolean hoverOffersSecondary(String hover) {
    return offersVial(hover.toLowerCase(Locale.ROOT));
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
   * Only a vial of water and an unfinished potion share an outline; a herb never looks like the
   * potion.
   */
  @Override
  protected boolean productLookalike(Item supply) {
    return supply == Item.SECONDARY;
  }
}
