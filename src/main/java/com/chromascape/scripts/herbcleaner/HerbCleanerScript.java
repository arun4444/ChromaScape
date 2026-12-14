package com.chromascape.scripts.herbcleaner;

import com.chromascape.base.banking.BankStandingScript;
import com.chromascape.base.banking.LearnedSprite;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Cleans grimy herbs of any kind at a Grand Exchange banker, with long AFK breaks between
 * inventories.
 *
 * <p>Loop: clean the inventory (one click; the game cleans the rest) -> AFK break -> open bank ->
 * deposit -> withdraw grimy herbs -> close bank -> repeat. A session lasts a random 2-4 hours, then
 * the script banks and logs out. It also logs out if it runs out of herbs or gets confused.
 *
 * <p>Setup: fixed-size layout; bankers highlighted with a pure red (#FF0000) outline; bank withdraw
 * quantity set to "All"; the grimy herb visible on the bank's open tab. Start with a full inventory
 * of the grimy herb to clean (bank open or closed).
 *
 * <p>No per-herb screenshots are needed: at start the script hovers a herb and checks the game
 * offers "Clean", then learns the grimy herb's picture from the inventory (see {@link
 * LearnedSprite}). The clean herb's picture is learned the same way once the first inventory is
 * cleaned. Learned pictures are saved to {@code output/herbcleaner/} for inspection.
 */
public class HerbCleanerScript extends BankStandingScript {

  private static final Logger logger = LogManager.getLogger(HerbCleanerScript.class);

  private static final java.io.File LEARNED_DIR = new java.io.File("output/herbcleaner");

  /** Cleaning 28 herbs takes ~17s; allow generous slack. */
  private static final long CLEAN_TIMEOUT_MS = 45_000;

  private LearnedSprite grimySprite;

  private LearnedSprite cleanSprite;

  private String herbName = "herbs";

  @Override
  protected File outputDir() {
    return LEARNED_DIR;
  }

  @Override
  protected String startHint() {
    return "Start with a full inventory of one kind of grimy herb.";
  }

  // ---------------------------------------------------------------------------------------------
  // The loop's steps
  // ---------------------------------------------------------------------------------------------

  @Override
  protected boolean readyToWork() {
    return !slotsOf(Herb.GRIMY).isEmpty();
  }

  @Override
  protected void processInventory() {
    cleanInventory();
  }

  @Override
  protected String restock() {
    return withdrawGrimy() ? null : "out of grimy herbs";
  }

  @Override
  protected boolean inventoryCleared() {
    return inventoryHasNoHerbs();
  }

  /** With withdraw quantity "All", clicking one clean herb deposits all of them. */
  @Override
  protected List<Integer> depositStack() {
    return slotsOf(Herb.CLEAN);
  }

  /**
   * Reads the herb's name from its hover text ("Clean Grimy dwarf weed"), then learns its picture
   * from the inventory. Stops the script if the inventory is not full of one kind of grimy herb.
   */
  @Override
  protected void learnSupplies() {
    List<Rectangle> slots = controller().zones().getInventorySlots();
    NamedItem herb =
        readItemName(range(0, slots.size()), "Clean", HerbCleanerScript::grimyName, GRIMY_HERBS);
    if (herb.name() == null) {
      saveHoverZone("start_herb");
      stopAtStart("hovered item reads '" + herb.hover() + "', not a herb to clean");
    }
    herbName = herb.name();

    BufferedImage window = captureInventoryUncovered();
    LearnedSprite sprite = LearnedSprite.learn(window, slots);
    if (sprite == null) {
      stopAtStart("the inventory is not full of one kind of grimy herb");
    }
    grimySprite = sprite;
    if (scoreAt(sprite, window, slots.get(herb.slot())) > EXACT) {
      grimySprite = null;
      stopAtStart("the hovered herb is not the one filling the inventory");
    }
    sprite.save(new File(LEARNED_DIR, "grimy.png"));
    logger.info(
        "Cleaning '{}' ({} px picture learned from the inventory)", herbName, sprite.pixels());
  }

  /**
   * Every grimy herb, as its hover text names it: "Clean Grimy dwarf weed". Names from the OSRS
   * Wiki's Herblore recipes (oldschool.runescape.wiki), downloaded 2026-12-13.
   */
  static final List<String> GRIMY_HERBS =
      List.of(
          "Grimy ardrigal",
          "Grimy rogue's purse",
          "Grimy sito foil",
          "Grimy snake weed",
          "Grimy volencia moss",
          "Grimy golpar",
          "Grimy buchu leaf",
          "Grimy noxifer",
          "Grimy avantoe",
          "Grimy cadantine",
          "Grimy dwarf weed",
          "Grimy guam leaf",
          "Grimy harralander",
          "Grimy huasca",
          "Grimy irit leaf",
          "Grimy kwuarm",
          "Grimy lantadyme",
          "Grimy marrentill",
          "Grimy ranarr weed",
          "Grimy snapdragon",
          "Grimy tarromin",
          "Grimy toadflax",
          "Grimy torstol");

  /**
   * The herb's name in the OCR's reading of "Clean Grimy dwarf weed / 1 more options", which drops
   * spaces and sometimes the "/": "Grimydwarfweed".
   */
  static String grimyName(String ocrText) {
    int at = ocrText.toLowerCase(Locale.ROOT).indexOf("grimy");
    if (at < 0) {
      return "";
    }
    return ocrText.substring(at).replaceAll("/.*$", "").replaceAll("\\d*moreoptions?$", "").trim();
  }

  /** Learns the clean herb's picture from an inventory that has just been cleaned. */
  private void learnClean() {
    BufferedImage window = ScreenManager.captureWindow();
    LearnedSprite sprite = LearnedSprite.learn(window, controller().zones().getInventorySlots());
    if (sprite == null) {
      logger.info("Could not learn the clean herb's picture yet; will try next inventory");
      return;
    }
    // It must be a different picture: a grimy herb would match exactly
    BufferedImage probe = sprite.image();
    if (matchScore(grimySprite, padTransparent(probe)) <= EXACT) {
      logger.warn("Learned clean picture looks grimy; ignoring it");
      return;
    }
    cleanSprite = sprite;
    sprite.save(new File(LEARNED_DIR, "clean.png"));
    logger.info("Learned the clean herb's picture ({} px)", sprite.pixels());
  }

  // ---------------------------------------------------------------------------------------------
  // Cleaning
  // ---------------------------------------------------------------------------------------------

  /** Clicks one grimy herb, then waits while the game cleans the rest of the inventory. */
  private void cleanInventory() {
    // With the bank open, clicking a herb would deposit it instead of cleaning it
    if (bankIsOpen()) {
      closeBank();
    }
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      List<Integer> grimySlots = slotsOf(Herb.GRIMY);
      if (grimySlots.isEmpty()) {
        return;
      }
      int total = grimySlots.size() + slotsOf(Herb.CLEAN).size();
      int slot = chooseSlotNearMouse(grimySlots);
      Rectangle slotRect = controller().zones().getInventorySlots().get(slot);
      // Glance at the hover text first: never "Use" a clean herb by mistake
      if (!clickIfHoverShows("inventoryHerb", inset(slotRect, 4), "Clean " + herbName)) {
        reactionPause();
        continue;
      }

      // Usually move away while the game cleans; a hovering cursor's tooltip covers slots
      if (rng.nextDouble() < 0.75) {
        waitRandomMillis(250, 900);
        driftIntoGameView();
      }

      Instant deadline = Instant.now().plusMillis(CLEAN_TIMEOUT_MS);
      int previousGrimy = Integer.MAX_VALUE;
      int noGrimyChecks = 0;
      Instant lastProgress = Instant.now();
      while (Instant.now().isBefore(deadline)) {
        waitRandomMillis(600, 1000);
        int grimy = slotsOf(Herb.GRIMY).size();
        int clean = slotsOf(Herb.CLEAN).size();
        noGrimyChecks = grimy == 0 ? noGrimyChecks + 1 : 0;
        // Every herb seen as clean, or no grimy herb seen twice in a row. The cursor's tooltip can
        // hide a couple of slots, so waiting for a full clean count alone can wait needlessly.
        if (grimy == 0 && (clean >= total || noGrimyChecks >= 2)) {
          logger.info("Inventory cleaned ({} of {} herbs visible as clean)", clean, total);
          if (cleanSprite == null) {
            waitRandomMillis(300, 700);
            learnClean();
          }
          return;
        }
        if (grimy < previousGrimy) {
          previousGrimy = grimy;
          lastProgress = Instant.now();
        } else if (Duration.between(lastProgress, Instant.now()).toMillis() > 4000) {
          logger.warn("Cleaning stalled with {} grimy herbs left; clicking again", grimy);
          break;
        }
      }
      reactionPause();
    }
    fail("could not finish cleaning the inventory");
  }

  /**
   * Withdraws grimy herbs.
   *
   * @return {@code false} if there are no grimy herbs left in the bank
   */
  private boolean withdrawGrimy() {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      Rectangle herb = findSprite(grimySprite, bankRegion());
      // The grimy picture also loosely matches the clean herb stack, so confirm what was found
      if (herb == null || classify(ScreenManager.captureZone(pad(herb, 3))) != Herb.GRIMY) {
        logger.info("No {} found in the bank", herbName);
        return false;
      }
      click("bankHerb", herb);
      if (waitFor(() -> !slotsOf(Herb.GRIMY).isEmpty(), 3000)) {
        logger.info("Withdrew {}", herbName);
        reactionPause();
        return true;
      }
      logger.warn("Withdraw did not arrive in inventory (attempt {})", attempt);
    }
    fail("could not withdraw grimy herbs");
    return false;
  }

  // ---------------------------------------------------------------------------------------------
  // Screen helpers
  // ---------------------------------------------------------------------------------------------

  /** What an image of one item shows. */
  private enum Herb {
    GRIMY,
    CLEAN,
    NONE
  }

  /**
   * Classifies an item image as grimy, clean or neither. The two sprites can differ in only a few
   * pixels (cadantine: a clean herb scores ~0.0025 against the grimy picture), so a single loose
   * threshold cannot separate them; instead both pictures are scored and the closer one wins.
   * Before the clean picture is learned, only a near-exact grimy match counts as grimy and a loose
   * one is taken to be the clean herb.
   */
  private Herb classify(BufferedImage img) {
    double grimy = matchScore(grimySprite, img);
    if (cleanSprite == null) {
      if (grimy <= EXACT) {
        return Herb.GRIMY;
      }
      return grimy <= MATCH ? Herb.CLEAN : Herb.NONE;
    }
    double clean = matchScore(cleanSprite, img);
    if (Math.min(grimy, clean) > MATCH) {
      return Herb.NONE;
    }
    return grimy < clean ? Herb.GRIMY : Herb.CLEAN;
  }

  /** Surrounds a picture with a transparent border, so another picture can be matched over it. */
  private static BufferedImage padTransparent(BufferedImage img) {
    BufferedImage out =
        new BufferedImage(img.getWidth() + 8, img.getHeight() + 8, BufferedImage.TYPE_INT_ARGB);
    java.awt.Graphics2D g = out.createGraphics();
    g.drawImage(img, 4, 4, null);
    g.dispose();
    return out;
  }

  /** Indices of inventory slots holding the given kind of herb. */
  private List<Integer> slotsOf(Herb kind) {
    List<BufferedImage> slots = inventorySlotImages();
    List<Integer> result = new ArrayList<>();
    for (int i = 0; i < slots.size(); i++) {
      if (classify(slots.get(i)) == kind) {
        result.add(i);
      }
    }
    return result;
  }

  /** True when no herbs of either kind remain in the inventory. */
  private boolean inventoryHasNoHerbs() {
    return slotsOf(Herb.GRIMY).isEmpty() && slotsOf(Herb.CLEAN).isEmpty();
  }
}
