package com.chromascape.base.banking;

import com.chromascape.utils.actions.ChatDialog;
import com.chromascape.utils.actions.HoverPhrase;
import com.chromascape.utils.actions.MouseOver;
import com.chromascape.utils.core.screen.topology.MatchResult;
import com.chromascape.utils.core.screen.topology.TemplateMatching;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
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
 * Shared base for scripts that use one item on another at a Grand Exchange banker and make a whole
 * inventory at once, e.g. a herb on a vial of water, or an unfinished potion on a secondary.
 *
 * <p>Loop: use a primary item on a secondary -> press Space on the make dialog -> wait while the
 * game makes all 14 -> AFK break -> open bank -> deposit -> withdraw 14 primaries -> withdraw 14
 * secondaries -> close bank -> repeat. A session lasts a random 2-4 hours, then the script banks
 * and logs out. It also logs out if it runs out of either supply, or gets confused.
 *
 * <p>Setup: see {@link BankStandingScript}; also bank withdraw quantity set to "X" = 14; both
 * supplies visible on the bank's open tab; the make dialog's quantity set to "All". Start with 14
 * primaries in the first 14 inventory slots and 14 secondaries in the last 14.
 *
 * <p>The supplies' pictures are learned from the starting inventory (see {@link LearnedSprite}),
 * and the product's after the first batch.
 */
public abstract class CombineItemsScript extends BankStandingScript {

  private static final Logger logger = LogManager.getLogger(CombineItemsScript.class);

  /** Primary and secondary items per inventory. */
  protected static final int BATCH = 14;

  /** Making 14 takes about 17s; allow generous slack. */
  protected static final long MAKE_TIMEOUT_MS = 45_000;

  /** No potion made for this long means making stopped, e.g. interrupted by a level-up. */
  protected static final long STALL_MS = 4_500;

  /** The screen just before the first Space press, saved if making does not start. */
  protected BufferedImage frameBeforeSpace;

  protected int potions;

  protected LearnedSprite primarySprite;

  protected LearnedSprite secondarySprite;

  protected LearnedSprite productSprite;

  protected String primaryName = "primary items";

  protected String secondaryName = "secondaries";

  /**
   * The item the last withdrawal came up short of, or {@code null}. The short batch is still used;
   * the script stops at the next bank.
   */
  protected String ranShortOf;

  @Override
  protected String sessionSummary() {
    return " (" + potions + " potions this session)";
  }

  @Override
  protected void onFirstCycle() {
    ensureInventory();
    learnSupplies();
    startSession();
  }

  @Override
  protected void cycle() {
    if (!slotsOf(Item.PRIMARY).isEmpty() && !slotsOf(Item.SECONDARY).isEmpty()) {
      makeInventory();
      inventories++;
      logger.info("Inventories this session: {} ({} potions)", inventories, potions);
      afkBreak();
    } else if (firstCycle) {
      waitRandomMillis(1500, 4000);
    } else {
      afkBreak();
    }
    firstCycle = false;

    if (sessionOver()) {
      logger.info("Session length reached; banking and logging out");
      openBank();
      deposit();
      closeBank();
      logoutAndStop("session complete");
      return;
    }

    openBank();
    deposit();
    if (ranShortOf != null) {
      // The last withdrawal came up short: the bank is out (or the withdraw quantity is not 14)
      closeBank();
      logoutAndStop("ran short of " + ranShortOf);
      return;
    }
    if (!withdraw(Item.PRIMARY, primarySprite, primaryName)) {
      closeBank();
      logoutAndStop("out of " + primaryName);
      return;
    }
    if (!withdraw(Item.SECONDARY, secondarySprite, secondaryName)) {
      closeBank();
      logoutAndStop("out of " + secondaryName);
      return;
    }
    closeBank();
  }

  /**
   * Learns the product's picture from an inventory that has just been made. The products take one
   * half of the inventory; the other half is empty and has no common picture.
   */
  protected void learnProduct() {
    BufferedImage window = ScreenManager.captureWindow();
    List<Rectangle> slots = controller().zones().getInventorySlots();
    List<Rectangle> first = slots.subList(0, BATCH);
    List<Rectangle> second = slots.subList(BATCH, slots.size());
    // Look where the products appear first, so the empty half is never mistaken for them
    for (List<Rectangle> half :
        productInFirstHalf() ? List.of(first, second) : List.of(second, first)) {
      LearnedSprite sprite = LearnedSprite.learn(window, half);
      if (sprite == null) {
        continue;
      }
      // It must be a new picture, not a leftover supply
      Rectangle probe = half.get(0);
      if (scoreAt(primarySprite, window, probe) <= EXACT
          || scoreAt(secondarySprite, window, probe) <= EXACT) {
        continue;
      }
      productSprite = sprite;
      sprite.save(new File(outputDir(), "product.png"));
      logger.info("Learned the {}'s picture ({} px)", productLabel(), sprite.pixels());
      return;
    }
    logger.info("Could not learn the {}'s picture yet; will try next inventory", productLabel());
  }

  // ---------------------------------------------------------------------------------------------
  // Making potions
  // ---------------------------------------------------------------------------------------------

  /** Uses a primary item on a secondary, makes all, and waits until one runs out. */
  protected void makeInventory() {
    // With the bank open, clicking an item would deposit it instead of selecting it
    if (bankIsOpen()) {
      closeBank();
    }
    int startPrimaries = slotsOf(Item.PRIMARY).size();
    for (int attempt = 1; attempt <= MAX_ATTEMPTS + 1; attempt++) {
      if (suppliesUsedUp()) {
        break;
      }
      if (!usePrimaryOnSecondary()) {
        reactionPause();
        continue;
      }
      if (!startMaking()) {
        logger.warn("Making did not start (attempt {})", attempt);
        saveFrame("no_make");
        saveFrame("no_make_before_space", frameBeforeSpace);
        reactionPause();
        continue;
      }
      if (waitWhileMaking()) {
        break;
      }
      // Stalled, usually a level-up dialog interrupting; use the supplies on each other again
      reactionPause();
    }
    if (!suppliesUsedUp()) {
      // Making only one at a time means the make dialog's quantity is not set to "All"
      fail("could not finish making the inventory (is the make dialog's quantity set to All?)");
    }
    potions += startPrimaries - slotsOf(Item.PRIMARY).size();
    logger.info("Inventory made");
    if (productSprite == null) {
      waitRandomMillis(300, 700);
      learnProduct();
    }
  }

  /**
   * Selects a primary item, then clicks a secondary near it, checking the hover text before each
   * click.
   *
   * @return whether both clicks were made
   */
  protected boolean usePrimaryOnSecondary() {
    Item[] inventory = scan();
    List<Integer> primaries = slotsOf(Item.PRIMARY, inventory);
    List<Integer> secondaries = slotsOf(Item.SECONDARY, inventory);
    if (primaries.isEmpty() || secondaries.isEmpty()) {
      return false;
    }
    List<Rectangle> rects = controller().zones().getInventorySlots();
    int primary = chooseSlotNear(primaries, controller().mouse().getCurrentPosition());
    Hover hover = hoverSlot(rects.get(primary));
    if (somethingSelected(hover)) {
      // An item is already selected (a click went astray); the secondary click below completes it
      logger.info("An item is already selected ('{}')", hover);
    } else if (hoverIsPrimary(hover)) {
      controller().mouse().leftClick();
      lastInput = Instant.now();
    } else {
      logger.warn("Hover text '{}' is not {}; not clicking", hover, primaryName);
      saveHoverZone("primary");
      return false;
    }

    // People use the item on a secondary close by, often the matching one in the other half
    Rectangle primaryRect = rects.get(primary);
    Point primaryCentre = new Point((int) primaryRect.getCenterX(), (int) primaryRect.getCenterY());
    int secondary = chooseSlotNear(secondaries, primaryCentre);
    reactionPause();
    hover = hoverSlot(rects.get(secondary));
    if (!hoverOffersSecondary(hover)) {
      logger.warn(
          "Hover text '{}' does not offer using {} on {}; not clicking",
          hover,
          primaryName,
          secondaryName);
      saveHoverZone("secondary");
      return false;
    }
    controller().mouse().leftClick();
    lastInput = Instant.now();
    return true;
  }

  /**
   * Presses Space on the make dialog, which makes the quantity last chosen ("All"). The dialog
   * takes a moment to appear, so Space is pressed again if nothing happens.
   *
   * @return whether the primary items started being used
   */
  protected boolean startMaking() {
    int before = slotsOf(Item.PRIMARY).size();
    for (int press = 0; press < 2; press++) {
      waitRandomMillis(700, 1300);
      if (press == 0) {
        // A "You need a Herblore level ..." dialog shows instead of the make dialog. Space
        // dismisses it and it is not kept in the chat history, so read it now.
        frameBeforeSpace = ScreenManager.captureWindow();
        String chat = ChatDialog.read(this);
        if (ChatDialog.needsLevel(chat)) {
          saveFrame("level_too_low", frameBeforeSpace);
          fail("Herblore level too low to make this potion (chat reads '" + chat + "')");
        }
      } else {
        saveFrame("before_second_space");
      }
      pressKey(KeyEvent.VK_SPACE);
      if (rng.nextDouble() < 0.7) {
        // Usually move away while the game works; a hovering cursor's tooltip covers slots
        waitRandomMillis(250, 900);
        driftIntoGameView();
      }
      if (waitFor(() -> slotsOf(Item.PRIMARY).size() < before, 2500)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Waits while the primary items are being used.
   *
   * @return {@code true} once either supply runs out, {@code false} if making stalled
   */
  protected boolean waitWhileMaking() {
    Instant deadline = Instant.now().plusMillis(MAKE_TIMEOUT_MS);
    int previous = Integer.MAX_VALUE;
    int usedUpChecks = 0;
    Instant lastProgress = Instant.now();
    while (Instant.now().isBefore(deadline)) {
      waitRandomMillis(600, 1000);
      int left = slotsOf(Item.PRIMARY).size();
      // Seen used up twice in a row, since the cursor's tooltip can hide a slot
      usedUpChecks = suppliesUsedUp() ? usedUpChecks + 1 : 0;
      if (usedUpChecks >= 2) {
        return true;
      }
      if (left < previous) {
        previous = left;
        lastProgress = Instant.now();
      } else if (Duration.between(lastProgress, Instant.now()).toMillis() > STALL_MS) {
        logger.warn("Making stalled with {} {} left; starting again", left, primaryName);
        return false;
      }
    }
    return false;
  }

  /** True when the supplies cannot be combined any more: one or the other has run out. */
  protected boolean suppliesUsedUp() {
    Item[] inventory = scan();
    return slotsOf(Item.PRIMARY, inventory).isEmpty()
        || slotsOf(Item.SECONDARY, inventory).isEmpty();
  }

  /** Prefers slots near {@code anchor}, the way a person clicks whatever is closest. */
  protected int chooseSlotNear(List<Integer> slots, Point anchor) {
    List<Rectangle> rects = controller().zones().getInventorySlots();
    double[] weights = new double[slots.size()];
    double total = 0;
    for (int i = 0; i < slots.size(); i++) {
      Rectangle r = rects.get(slots.get(i));
      double d = anchor == null ? 0 : anchor.distance(r.getCenterX(), r.getCenterY());
      weights[i] = Math.exp(-d / 120.0);
      total += weights[i];
    }
    double pick = rng.nextDouble() * total;
    for (int i = 0; i < slots.size(); i++) {
      pick -= weights[i];
      if (pick <= 0) {
        return slots.get(i);
      }
    }
    return slots.get(slots.size() - 1);
  }

  /** Empties the inventory into the bank. */
  protected void deposit() {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      if (inventoryIsEmpty()) {
        return;
      }
      Item[] inventory = scan();
      List<Integer> made = slotsOf(Item.PRODUCT, inventory);
      boolean onlyPotions =
          made.size() == BATCH
              && slotsOf(Item.PRIMARY, inventory).isEmpty()
              && slotsOf(Item.SECONDARY, inventory).isEmpty();
      if (onlyPotions && rng.nextDouble() < 0.3) {
        // With withdraw quantity 14, clicking one of 14 potions deposits them all
        Rectangle r =
            controller()
                .zones()
                .getInventorySlots()
                .get(chooseSlotNear(made, controller().mouse().getCurrentPosition()));
        click("inventoryItem", inset(r, 4));
      } else {
        Rectangle button = findInWindow(DEPOSIT);
        if (button == null) {
          fail("deposit button not visible");
        }
        click("depositButton", button);
      }
      if (waitFor(this::inventoryIsEmpty, 3000)) {
        logger.info("Deposited inventory");
        reactionPause();
        return;
      }
      logger.warn("Inventory not empty after deposit (attempt {})", attempt);
    }
    fail("could not deposit the inventory");
  }

  /**
   * Withdraws one batch of an item, clicking only once {@link #pointAtBankItem} agrees. A short
   * batch is still used, and the script stops at the next bank.
   *
   * @return {@code false} if the bank has none left
   */
  protected boolean withdraw(Item kind, LearnedSprite sprite, String name) {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      Rectangle found = findInBank(kind, sprite, name);
      if (found == null) {
        return false;
      }
      int before = slotsOf(kind).size();
      if (!pointAtBankItem(found, name)) {
        if (attempt < MAX_ATTEMPTS) {
          // Possibly a look-alike; look again rather than give up on one bad read
          logger.warn("Hover check for {} failed (attempt {}); retrying", name, attempt);
          continue;
        }
        logger.info("No {} found in the bank (the best match is something else)", name);
        saveFrame("bank_wrong_" + kind.name().toLowerCase(Locale.ROOT));
        return false;
      }
      controller().mouse().leftClick();
      lastInput = Instant.now();
      if (waitFor(() -> slotsOf(kind).size() > before, 3000)) {
        waitRandomMillis(150, 300); // let the whole stack land before counting
        int got = slotsOf(kind).size() - before;
        if (got > BATCH) {
          fail("withdrew " + got + " " + name + "; set the bank's withdraw quantity to X = 14");
        }
        if (got < BATCH) {
          // The last of the bank's stock, or a withdraw quantity other than 14
          logger.warn(
              "Withdrew only {} {}; expected {}. Using them, then stopping at the next bank",
              got,
              name,
              BATCH);
          ranShortOf = name;
        } else {
          logger.info("Withdrew {} {}", got, name);
        }
        reactionPause();
        return true;
      }
      logger.warn("Withdraw of {} did not arrive in inventory (attempt {})", name, attempt);
    }
    fail("could not withdraw " + name);
    return false;
  }

  /**
   * Finds an item in the bank: the closest match, if it scores within {@link #bankMatchLimit} and
   * {@link #rejectBankMatch} does not turn it down.
   *
   * @return the item's bounds, or {@code null} if the bank has none
   */
  protected Rectangle findInBank(Item kind, LearnedSprite sprite, String name) {
    Rectangle bank = bankRegion();
    MatchResult best = bestMatch(sprite, bank);
    double limit = bankMatchLimit(kind);
    if ((best == null || best.score() > limit) && cursorOverBankItems()) {
      // The item tooltip under the cursor (e.g. over the items just withdrawn) can hide the item
      moveCursorOffBankItems();
      best = bestMatch(sprite, bank);
    }
    if (best == null || best.score() > limit) {
      logger.info(
          "No {} found in the bank (best score {})",
          name,
          best == null ? "none" : String.format("%.4f", best.score()));
      saveFrame("bank_no_" + kind.name().toLowerCase(Locale.ROOT));
      return null;
    }
    Rectangle b = best.bounds();
    Rectangle found = new Rectangle(b.x + bank.x, b.y + bank.y, b.width, b.height);
    if (rejectBankMatch(kind, found)) {
      return null;
    }
    logger.debug("Found {} in the bank (score {})", name, String.format("%.4f", best.score()));
    return found;
  }

  /** Whether the cursor is over the bank window, where item tooltips appear. */
  protected boolean cursorOverBankItems() {
    Point mouse = controller().mouse().getCurrentPosition();
    Rectangle chat = controller().zones().getChatTabs().get("Chat");
    // In the fixed layout the bank window ends above the chat box
    return mouse != null && bankRegion().contains(mouse) && mouse.y < chat.y - 140;
  }

  /** Moves the cursor down into the chat box, clear of the bank and its tooltips. */
  protected void moveCursorOffBankItems() {
    Rectangle chat = controller().zones().getChatTabs().get("Chat");
    Rectangle bank = bankRegion();
    Point p =
        new Point(20 + rng.nextInt(Math.max(1, bank.width - 220)), chat.y - 110 + rng.nextInt(80));
    Point from = controller().mouse().getCurrentPosition();
    controller().mouse().moveTo(p, target.speedFor(from, p));
    waitRandomMillis(300, 600);
  }

  /**
   * The hover text as captured once: the image, which checks use (see {@link HoverPhrase}), and the
   * OCR's reading of it, which is only for names and logs since it drops and swaps letters.
   *
   * @param text the OCR's reading, without spaces
   * @param image the hover text zone
   */
  protected record Hover(String text, BufferedImage image) {

    /** Whether the hover text shows a phrase, e.g. "Use Dwarf weed -> Vial of water". */
    public boolean shows(String phrase) {
      return HoverPhrase.find(image, phrase).shown();
    }

    @Override
    public String toString() {
      return text;
    }
  }

  /** Moves onto an inventory slot and captures the hover text there, without clicking. */
  protected Hover hoverSlot(Rectangle slot) {
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick("inventoryItem", inset(slot, 4), from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    lastInput = Instant.now();
    waitRandomMillis(150, 350);
    BufferedImage image = HoverPhrase.capture(this);
    return new Hover(MouseOver.getText(image), image);
  }

  /**
   * Confirms an item name read by the OCR against the screen, and puts back the spaces the OCR
   * drops: "Dwarfweed" becomes "Dwarf weed". Checks then match the whole phrase, so a misread name
   * would make every later check fail; better to stop at the start.
   *
   * @param hover the hover text over the item, "Use (item) / ..."
   * @param ocrName the name as the OCR read it
   * @return the name as shown, or {@code null} if the screen does not show "Use (ocrName)"
   */
  protected static String confirmName(Hover hover, String ocrName) {
    if (ocrName.isBlank()) {
      return null;
    }
    try {
      HoverPhrase.Match m = HoverPhrase.findIgnoringSpaces(hover.image(), "Use" + ocrName);
      return m.shown() ? m.text().replaceFirst("^Use ?", "") : null;
    } catch (IllegalArgumentException e) {
      return null; // a character the hover font lacks: a misread
    }
  }

  /** Saves the hover text zone after a failed check, to see what the OCR misread. */
  protected void saveHoverZone(String what) {
    try {
      File file =
          new File(outputDir(), "hover_" + what + "_" + System.currentTimeMillis() + ".png");
      file.getParentFile().mkdirs();
      javax.imageio.ImageIO.write(
          ScreenManager.captureZone(controller().zones().getMouseOver()), "png", file);
      logger.info("Saved the hover text to {}", file);
    } catch (java.io.IOException | RuntimeException e) {
      logger.debug("Could not save the hover text: {}", e.getMessage());
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Screen helpers
  // ---------------------------------------------------------------------------------------------

  /** What an image of one inventory slot shows. */
  protected enum Item {
    PRIMARY,
    SECONDARY,
    PRODUCT,
    NONE
  }

  /**
   * Classifies a slot image. Every known picture is scored and the closest wins. Potions share the
   * vial's outline and match each other loosely, so until the product's picture is learned, only a
   * near-exact match counts as a supply that {@link #productLookalike} names, and a loose one is
   * taken to be the product.
   */
  protected Item classify(BufferedImage img) {
    double primary = matchScore(primarySprite, img);
    double secondary = matchScore(secondarySprite, img);
    double product = productSprite == null ? Double.MAX_VALUE : matchScore(productSprite, img);
    double best = Math.min(primary, Math.min(secondary, product));
    if (best > MATCH) {
      return Item.NONE;
    }
    if (best == product) {
      return Item.PRODUCT;
    }
    Item supply = best == primary ? Item.PRIMARY : Item.SECONDARY;
    if (productSprite == null && best > EXACT && productLookalike(supply)) {
      return Item.PRODUCT;
    }
    return supply;
  }

  /** How closely one inventory slot of a captured window matches a learned picture. */
  protected static double scoreAt(LearnedSprite sprite, BufferedImage window, Rectangle slot) {
    return matchScore(sprite, window.getSubimage(slot.x, slot.y, slot.width, slot.height));
  }

  /** Indices of inventory slots holding the given item. */
  protected List<Integer> slotsOf(Item kind) {
    return slotsOf(kind, scan());
  }

  /** Indices of the slots of an already scanned inventory holding the given item. */
  protected static List<Integer> slotsOf(Item kind, Item[] inventory) {
    List<Integer> result = new ArrayList<>();
    for (int i = 0; i < inventory.length; i++) {
      if (inventory[i] == kind) {
        result.add(i);
      }
    }
    return result;
  }

  /** Classifies every inventory slot from one capture of the window. */
  protected Item[] scan() {
    BufferedImage window = ScreenManager.captureWindow();
    List<Rectangle> slots = controller().zones().getInventorySlots();
    Item[] inventory = new Item[slots.size()];
    for (int i = 0; i < slots.size(); i++) {
      Rectangle s = slots.get(i);
      inventory[i] = classify(window.getSubimage(s.x, s.y, s.width, s.height));
    }
    return inventory;
  }

  /** True when no supplies or potions remain in the inventory. */
  protected boolean inventoryIsEmpty() {
    for (Item item : scan()) {
      if (item != Item.NONE) {
        return false;
      }
    }
    return true;
  }

  /**
   * The best match of a picture anywhere in a region, in region coordinates, whatever its score.
   */
  protected MatchResult bestMatch(LearnedSprite sprite, Rectangle region) {
    BufferedImage window = ScreenManager.captureWindow();
    Rectangle r = region.intersection(new Rectangle(0, 0, window.getWidth(), window.getHeight()));
    MatchResult m =
        TemplateMatching.match(
            sprite.image(), window.getSubimage(r.x, r.y, r.width, r.height), 1.0);
    return m.bounds() == null ? null : m;
  }

  // ---------------------------------------------------------------------------------------------
  // What each script defines
  // ---------------------------------------------------------------------------------------------

  /**
   * Reads the supplies' names from their hover text and learns their pictures from the starting
   * inventory: the primary item in the first 14 slots and the secondary in the last 14. Sets {@link
   * #primarySprite}, {@link #secondarySprite}, {@link #primaryName} and {@link #secondaryName}, or
   * stops with {@link #stopAtStart}.
   */
  protected abstract void learnSupplies();

  /**
   * What the made item is called in the log, e.g. "unfinished potion".
   *
   * @return the product's name
   */
  protected abstract String productLabel();

  /**
   * Which half of the inventory the products appear in: the half whose items turn into them.
   *
   * @return {@code true} if the primary items (first 14 slots) become the products
   */
  protected abstract boolean productInFirstHalf();

  /**
   * Whether the hover text over a primary item shows that item, ready to be used.
   *
   * @param hover the hover text, captured
   * @return {@code true} to click it
   */
  protected abstract boolean hoverIsPrimary(Hover hover);

  /**
   * Whether the hover text over a secondary, with the primary selected, offers using one on the
   * other: "Use (primary) -> (secondary)".
   *
   * @param hover the hover text, captured
   * @return {@code true} to click it
   */
  protected abstract boolean hoverOffersSecondary(Hover hover);

  /**
   * Whether the hover text shows an item already selected: "Use (primary) -> (item)".
   *
   * @param hover the hover text, captured
   * @return {@code true} if an item is already selected
   */
  protected abstract boolean somethingSelected(Hover hover);

  /**
   * How closely a bank item must match its inventory picture to be withdrawn.
   *
   * @param kind the item wanted
   * @return the score limit; {@link #MATCH} by default
   */
  protected double bankMatchLimit(Item kind) {
    return MATCH;
  }

  /**
   * A last check of the best bank match, e.g. that it is not a look-alike. Logs why if it says no.
   *
   * @param kind the item wanted
   * @param found the match's bounds in client coordinates
   * @return {@code true} to treat the bank as having none
   */
  protected boolean rejectBankMatch(Item kind, Rectangle found) {
    return false;
  }

  /**
   * Moves onto a bank item before it is clicked. By default this just moves there; a script can
   * also check the hover text.
   *
   * @param found the item's bounds in client coordinates
   * @param name the item's name, for the log
   * @return {@code true} to click it, {@code false} to look again
   */
  protected boolean pointAtBankItem(Rectangle found, String name) {
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick("bankItem", found, from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    waitRandomMillis(40, 160); // settle before pressing
    return true;
  }

  /**
   * Whether a supply looks so like the product that, until the product's picture is learned, only a
   * near-exact match counts as that supply.
   *
   * @param supply {@link Item#PRIMARY} or {@link Item#SECONDARY}
   * @return {@code true} by default
   */
  protected boolean productLookalike(Item supply) {
    return true;
  }
}
