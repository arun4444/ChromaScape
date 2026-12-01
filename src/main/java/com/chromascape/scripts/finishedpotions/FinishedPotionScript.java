package com.chromascape.scripts.finishedpotions;

import com.chromascape.base.BaseScript;
import com.chromascape.scripts.herbcleaner.LearnedSprite;
import com.chromascape.utils.actions.ChatDialog;
import com.chromascape.utils.actions.HumanTarget;
import com.chromascape.utils.actions.MouseOver;
import com.chromascape.utils.core.screen.colour.ColourObj;
import com.chromascape.utils.core.screen.topology.ChromaObj;
import com.chromascape.utils.core.screen.topology.ColourContours;
import com.chromascape.utils.core.screen.topology.MatchResult;
import com.chromascape.utils.core.screen.topology.TemplateMatching;
import com.chromascape.utils.core.screen.window.ClientFrame;
import com.chromascape.utils.core.screen.window.ScreenManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.bytedeco.opencv.opencv_core.Scalar;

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
public class FinishedPotionScript extends BaseScript {

  private static final Logger logger = LogManager.getLogger(FinishedPotionScript.class);

  // --- Templates (shared with the herb cleaner; cut from this client's own frames) ---
  private static final String TPL = "/images/user/herbcleaner/";
  private static final String DEPOSIT = TPL + "deposit_inventory.png";
  private static final String BANK_CLOSE = TPL + "bank_close.png";
  private static final String LOGOUT_BUTTON = TPL + "logout_button.png";

  /** Exact UI matches score ~0; absent elements scored >= 0.048 in testing. */
  private static final double MATCH = 0.015;

  /**
   * A near-exact match. Potions share the vial's outline and match each other loosely, so telling
   * an unfinished potion from a finished one before the finished picture is learned demands this.
   */
  private static final double EXACT = 0.0008;

  private static final File LEARNED_DIR = new File("output/finishedpotions");

  /** Pure red NPC outline (OpenCV HSV). Distinct from ChromaScape's orange-ish "Red". */
  private static final ColourObj BANKER_RED =
      new ColourObj("BankerRed", new Scalar(0, 220, 190, 0), new Scalar(2, 255, 255, 0));

  /** Unfinished potions and secondaries per inventory. */
  private static final int BATCH = 14;

  /** Letters of an item's name a hover text must contain to count as that item. */
  private static final int NAME_KEY_LETTERS = 8;

  /** Misread letters allowed when finding a name key in hover text (OCR drops and swaps some). */
  private static final int NAME_KEY_ERRORS = 2;

  /** Slots hovered at the start to get a clean read of the unfinished potion's name. */
  private static final int START_READS = 3;

  // --- Session and pacing ---
  private static final Duration SESSION_MIN = Duration.ofHours(2);
  private static final Duration SESSION_MAX = Duration.ofHours(4);
  private static final long BREAK_MIN_MS = 60_000;
  private static final long BREAK_MAX_MS = 240_000;

  /** Keep the gap without input under the game's 5 minute idle logout. */
  private static final long MAX_IDLE_MS = 270_000;

  /** Making 14 takes about 17s; allow generous slack. */
  private static final long MAKE_TIMEOUT_MS = 45_000;

  /** No potion made for this long means making stopped, e.g. interrupted by a level-up. */
  private static final long STALL_MS = 4_500;

  private static final int MAX_ATTEMPTS = 3;

  /** How long to wait for a freshly started client to draw its first frame. */
  private static final Duration FRAME_WAIT = Duration.ofSeconds(30);

  /** Hover text reads before deciding the hovered item is not the one wanted. */
  private static final int HOVER_READS = 3;

  private final Random rng = new Random(new SecureRandom().nextLong());
  private final HumanTarget target = new HumanTarget();

  /** The screen just before the first Space press, saved if making does not start. */
  private BufferedImage frameBeforeSpace;

  private Instant sessionStart;
  private Instant sessionEnd;
  private Instant lastInput = Instant.now();
  private Point lastBanker;
  private int inventories;
  private int potions;
  private LearnedSprite primarySprite;
  private LearnedSprite secondarySprite;
  private LearnedSprite productSprite;
  private String primaryName = "unfinished potions";
  private String secondaryName = "secondaries";
  private boolean firstCycle = true;

  @Override
  protected void onFirstCycle() {
    ensureInventory();
    learnSupplies();
    sessionStart = Instant.now();
    long spanSeconds = SESSION_MAX.minus(SESSION_MIN).toSeconds();
    long extraSeconds = (long) (rng.nextDouble() * spanSeconds);
    sessionEnd = sessionStart.plus(SESSION_MIN).plusSeconds(extraSeconds);
    logger.info(
        "Session started; will end around {} ({} min)",
        sessionEnd,
        Duration.between(sessionStart, sessionEnd).toMinutes());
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

    if (Instant.now().isAfter(sessionEnd)) {
      logger.info("Session length reached; banking and logging out");
      openBank();
      deposit();
      closeBank();
      logoutAndStop("session complete");
      return;
    }

    openBank();
    deposit();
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

  // ---------------------------------------------------------------------------------------------
  // Learning the supplies
  // ---------------------------------------------------------------------------------------------

  /**
   * Reads the names of an unfinished potion and a secondary from their hover text, then learns both
   * pictures from the inventory: the potion from the first 14 slots and the secondary from the last
   * 14. Stops if the inventory is not laid out like that.
   */
  private void learnSupplies() {
    List<Rectangle> slots = controller().zones().getInventorySlots();

    // The OCR garbles hover text over busy backgrounds ("eCadantepotion(u/op" for "Use Cadantine
    // potion (unf) / 3 more options"), so read a few slots and keep the cleanest read
    int primarySlot = -1;
    String hover = "";
    for (int read = 0; read < START_READS; read++) {
      int slot = rng.nextInt(BATCH);
      String text = hoverSlot(slots.get(slot));
      if (primarySlot < 0 || unfPotionScore(text) > unfPotionScore(hover)) {
        primarySlot = slot;
        hover = text;
      }
      if (unfPotionScore(hover) == 2) {
        break;
      }
      reactionPause();
    }
    if (unfPotionScore(hover) == 0) {
      saveHoverZone("start_primary");
      stopAtStart(
          "hovered slot " + (primarySlot + 1) + " reads '" + hover + "', not an unfinished potion");
    }
    primaryName = itemName(hover);
    reactionPause();

    int secondarySlot = -1;
    for (int read = 0; read < START_READS; read++) {
      secondarySlot = BATCH + rng.nextInt(slots.size() - BATCH);
      hover = hoverSlot(slots.get(secondarySlot));
      if (letters(hover).startsWith("use") && unfPotionScore(hover) == 0) {
        break;
      }
      reactionPause();
    }
    secondaryName = itemName(hover);
    if (unfPotionScore(hover) > 0 || nameKey(secondaryName).length() < 4) {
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
   * Learns the finished potion's picture from an inventory that has just been made. The potions
   * take one half of the inventory; the other half is empty and has no common picture.
   */
  private void learnProduct() {
    BufferedImage window = ScreenManager.captureWindow();
    List<Rectangle> slots = controller().zones().getInventorySlots();
    for (List<Rectangle> half :
        List.of(slots.subList(0, BATCH), slots.subList(BATCH, slots.size()))) {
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
      sprite.save(new File(LEARNED_DIR, "product.png"));
      logger.info("Learned the finished potion's picture ({} px)", sprite.pixels());
      return;
    }
    logger.info("Could not learn the finished potion's picture yet; will try next inventory");
  }

  /** Stops before doing anything else, explaining the expected start state. */
  private void stopAtStart(String reason) {
    logger.error(
        "Cannot start: {}. Start with 14 unfinished potions in the first 14 slots and 14"
            + " secondaries (e.g. dragon scale dust) in the last 14.",
        reason);
    stop();
    checkInterrupted();
  }

  // ---------------------------------------------------------------------------------------------
  // Making potions
  // ---------------------------------------------------------------------------------------------

  /** Uses an unfinished potion on a secondary, makes all, and waits until one runs out. */
  private void makeInventory() {
    // With the bank open, clicking a potion would deposit it instead of selecting it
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
   * Selects an unfinished potion, then clicks a secondary near it, checking the hover text before
   * each click.
   *
   * @return whether both clicks were made
   */
  private boolean usePrimaryOnSecondary() {
    Item[] inventory = scan();
    List<Integer> primaries = slotsOf(Item.PRIMARY, inventory);
    List<Integer> secondaries = slotsOf(Item.SECONDARY, inventory);
    if (primaries.isEmpty() || secondaries.isEmpty()) {
      return false;
    }
    List<Rectangle> rects = controller().zones().getInventorySlots();
    int primary = chooseSlotNear(primaries, controller().mouse().getCurrentPosition());
    String hover = hoverSlot(rects.get(primary));
    String letters = letters(hover);
    if (somethingSelected(hover)) {
      // An item is already selected (a click went astray); the secondary click below completes it
      logger.info("An item is already selected ('{}')", hover);
    } else if (namedIn(letters, primaryName)) {
      controller().mouse().leftClick();
      lastInput = Instant.now();
    } else {
      logger.warn("Hover text '{}' is not {}; not clicking", hover, primaryName);
      saveHoverZone("primary");
      return false;
    }

    // People use the potion on a secondary close by, often the matching one in the other half
    Rectangle primaryRect = rects.get(primary);
    Point primaryCentre = new Point((int) primaryRect.getCenterX(), (int) primaryRect.getCenterY());
    int secondary = chooseSlotNear(secondaries, primaryCentre);
    reactionPause();
    hover = hoverSlot(rects.get(secondary));
    letters = letters(hover);
    // "Use <potion> -> <secondary>": the secondary comes after the potion's name. Punctuation
    // such as "->" is the hardest for the OCR, so it is not relied on.
    int at = fuzzyIndexOf(letters, nameKey(secondaryName), NAME_KEY_ERRORS);
    if (at <= "use".length() + 2) {
      logger.warn(
          "Hover text '{}' does not offer using the potion on {}; not clicking",
          hover,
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
   * @return whether unfinished potions started being used
   */
  private boolean startMaking() {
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
   * Waits while unfinished potions are being used.
   *
   * @return {@code true} once either supply runs out, {@code false} if making stalled
   */
  private boolean waitWhileMaking() {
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
  private boolean suppliesUsedUp() {
    Item[] inventory = scan();
    return slotsOf(Item.PRIMARY, inventory).isEmpty()
        || slotsOf(Item.SECONDARY, inventory).isEmpty();
  }

  /** Moves the cursor to a random spot in the game view, away from the inventory. */
  private void driftIntoGameView() {
    Rectangle bank = bankRegion();
    Point p =
        new Point(
            bank.x + 40 + rng.nextInt(Math.max(1, bank.width - 80)),
            bank.y + 40 + rng.nextInt(Math.max(1, bank.height - 80)));
    Point from = controller().mouse().getCurrentPosition();
    controller().mouse().moveTo(p, target.speedFor(from, p));
  }

  /** Prefers slots near {@code anchor}, the way a person clicks whatever is closest. */
  private int chooseSlotNear(List<Integer> slots, Point anchor) {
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

  // ---------------------------------------------------------------------------------------------
  // Item names from hover text
  // ---------------------------------------------------------------------------------------------

  /**
   * The item's name in a "Use &lt;item&gt; / N more options" hover text. The OCR drops spaces and
   * sometimes the "/", e.g. "UseLantadymepotion(unf)/2moreoptions".
   */
  static String itemName(String hover) {
    String s = hover.trim();
    if (s.toLowerCase(Locale.ROOT).startsWith("use")) {
      s = s.substring(3);
    } else {
      // A garbled "Use" ("se", "Us", "e") before the capitalised item name
      s = s.replaceFirst("^(?:se|Us|U|e)(?=[A-Z])", "");
    }
    return s.replaceAll("/.*$", "").replaceAll("\\d*\\s*more\\s*options?$", "").trim();
  }

  /** Lower-case letters only, so spacing and the punctuation the OCR misreads do not matter. */
  static String letters(String text) {
    return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
  }

  /** The first letters of an item's name, which a hover text naming that item contains. */
  static String nameKey(String name) {
    String l = letters(name);
    return l.substring(0, Math.min(NAME_KEY_LETTERS, l.length()));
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

  /** Whether {@code letters} names the item, allowing a few OCR misreads. */
  static boolean namedIn(String letters, String name) {
    return fuzzyIndexOf(letters, nameKey(name), NAME_KEY_ERRORS) >= 0;
  }

  /**
   * Where {@code key} appears in {@code text} with at most {@code maxErrors} letters dropped, added
   * or swapped, or -1. Short keys allow fewer errors so they cannot match anything.
   */
  static int fuzzyIndexOf(String text, String key, int maxErrors) {
    if (key.isEmpty()) {
      return -1;
    }
    int exact = text.indexOf(key);
    if (exact >= 0) {
      return exact;
    }
    int k = Math.min(maxErrors, (key.length() - 1) / 3);
    int m = key.length();
    // Approximate substring matching: column j is the best edit distance of key ending at text[j]
    int[] prev = new int[m + 1];
    int[] cur = new int[m + 1];
    for (int i = 0; i <= m; i++) {
      prev[i] = i;
    }
    for (int j = 1; j <= text.length(); j++) {
      cur[0] = 0;
      for (int i = 1; i <= m; i++) {
        int cost = key.charAt(i - 1) == text.charAt(j - 1) ? 0 : 1;
        cur[i] = Math.min(Math.min(cur[i - 1] + 1, prev[i] + 1), prev[i - 1] + cost);
      }
      if (cur[m] <= k) {
        return Math.max(0, j - m);
      }
      int[] t = prev;
      prev = cur;
      cur = t;
    }
    return -1;
  }

  // ---------------------------------------------------------------------------------------------
  // Banking
  // ---------------------------------------------------------------------------------------------

  /** Clicks a red-outlined banker, confirming the hover text first, until the bank is open. */
  private void openBank() {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      if (findInWindow(DEPOSIT) != null) {
        return;
      }
      if (clickBanker()) {
        if (waitFor(() -> findInWindow(DEPOSIT) != null, 5000)) {
          logger.info("Bank opened");
          reactionPause();
          return;
        }
        logger.warn("Bank did not open (attempt {})", attempt);
      }
      waitRandomMillis(800, 2000);
    }
    fail("could not open the bank");
  }

  /** Hovers a banker and clicks only if the hover text confirms it. */
  private boolean clickBanker() {
    BufferedImage view = controller().zones().getGameView();
    List<ChromaObj> objs = ColourContours.getChromaObjsInColour(view, BANKER_RED);
    try {
      ChromaObj banker = null;
      double best = Double.MAX_VALUE;
      Rectangle bounds = ScreenManager.getWindowBounds();
      Point anchor =
          lastBanker != null
              ? lastBanker
              : new Point((int) bounds.getCenterX(), (int) bounds.getCenterY());
      for (ChromaObj obj : objs) {
        Rectangle b = obj.boundingBox();
        // Ignore specks and thin fragments; a banker outline is tall
        if (b.height < 40 || b.width < 20) {
          continue;
        }
        double d = anchor.distance(b.getCenterX(), b.getCenterY());
        if (d < best) {
          best = d;
          banker = obj;
        }
      }
      if (banker == null) {
        logger.warn("No red-outlined banker found");
        return false;
      }

      ChromaObj chosen = banker;
      Point from = controller().mouse().getCurrentPosition();
      Point p =
          target.pick(
              "banker",
              chosen.boundingBox(),
              from,
              pt -> ColourContours.isPointInContour(pt, chosen.contour()));
      if (p == null) {
        return false;
      }
      controller().mouse().moveTo(p, target.speedFor(from, p));
      lastBanker =
          new Point(
              (int) chosen.boundingBox().getCenterX(), (int) chosen.boundingBox().getCenterY());

      // Glance at the hover text before committing, like a person would
      waitRandomMillis(120, 350);
      String hover = MouseOver.getText(this).toLowerCase(Locale.ROOT);
      if (!hover.contains("bank")) {
        logger.warn("Hover text '{}' is not a banker; not clicking", hover);
        return false;
      }
      controller().mouse().leftClick();
      lastInput = Instant.now();
      return true;
    } finally {
      for (ChromaObj obj : objs) {
        obj.release();
      }
    }
  }

  /** Empties the inventory into the bank. */
  private void deposit() {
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
   * Withdraws one batch of an item, clicking only once the hover text names it: unfinished and
   * finished potions match each other's pictures loosely, and the bank holds both.
   *
   * @return {@code false} if the bank has none left
   */
  private boolean withdraw(Item kind, LearnedSprite sprite, String name) {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      Rectangle found = findInBank(kind, sprite, name);
      if (found == null) {
        return false;
      }
      int before = slotsOf(kind).size();
      if (!hoverConfirms("bankItem", found, name)) {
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
          logger.warn("Withdrew only {} {}; expected {}", got, name, BATCH);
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
   * Finds the spot in the bank that looks most like an item. Potions are see-through glass, so the
   * bank's background shows through them and they never match their inventory picture exactly; a
   * loose match counts, and {@link #withdraw} confirms it by the hover text.
   *
   * @return the item's bounds, or {@code null} if nothing in the bank looks like it
   */
  private Rectangle findInBank(Item kind, LearnedSprite sprite, String name) {
    Rectangle bank = bankRegion();
    MatchResult best = bestMatch(sprite, bank);
    if ((best == null || best.score() > MATCH) && cursorOverBankItems()) {
      // The item tooltip under the cursor (e.g. over the potions just withdrawn) can hide the item
      moveCursorOffBankItems();
      best = bestMatch(sprite, bank);
    }
    if (best == null || best.score() > MATCH) {
      logger.info(
          "No {} found in the bank (best score {})",
          name,
          best == null ? "none" : String.format("%.4f", best.score()));
      saveFrame("bank_no_" + kind.name().toLowerCase(Locale.ROOT));
      return null;
    }
    Rectangle b = best.bounds();
    logger.debug("Found {} in the bank (score {})", name, String.format("%.4f", best.score()));
    return new Rectangle(b.x + bank.x, b.y + bank.y, b.width, b.height);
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
    String hover = MouseOver.getText(this);
    // After a short move (e.g. to the next bank slot) the first read can still show the previous
    // item's text, so re-read a few times before deciding
    for (int read = 1; !namedIn(letters(hover), name) && read < HOVER_READS; read++) {
      waitRandomMillis(150, 250);
      hover = MouseOver.getText(this);
    }
    if (namedIn(letters(hover), name)) {
      return true;
    }
    logger.warn("Hover text '{}' is not {}; not clicking", hover, name);
    saveHoverZone(key);
    return false;
  }

  /** Whether the cursor is over the bank window, where item tooltips appear. */
  private boolean cursorOverBankItems() {
    Point mouse = controller().mouse().getCurrentPosition();
    Rectangle chat = controller().zones().getChatTabs().get("Chat");
    // In the fixed layout the bank window ends above the chat box
    return mouse != null && bankRegion().contains(mouse) && mouse.y < chat.y - 140;
  }

  /** Moves the cursor down into the chat box, clear of the bank and its tooltips. */
  private void moveCursorOffBankItems() {
    Rectangle chat = controller().zones().getChatTabs().get("Chat");
    Rectangle bank = bankRegion();
    Point p =
        new Point(20 + rng.nextInt(Math.max(1, bank.width - 220)), chat.y - 110 + rng.nextInt(80));
    Point from = controller().mouse().getCurrentPosition();
    controller().mouse().moveTo(p, target.speedFor(from, p));
    waitRandomMillis(300, 600);
  }

  /**
   * Makes sure the inventory is showing and its slots are mapped before anything else. ChromaScape
   * maps the zones at start-up, which fails while the bank or another interface hides the side
   * panel's tabs, or while the client is still loading. Stops, saving the screen, if the inventory
   * still cannot be found.
   */
  private void ensureInventory() {
    // A blank frame (client still loading) fails every match at once; Escape would not help
    String frameProblem = ClientFrame.awaitDrawn(FRAME_WAIT);
    if (frameProblem != null) {
      saveFrame("no_frame");
      stopAtStart(frameProblem + " (wait for the client to finish loading and log in)");
    }
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      if (bankIsOpen()) {
        logger.info("The bank is open; closing it to see the inventory");
        closeBank();
      }
      if (controller().zones().mapper()) {
        openInventoryTab();
        return;
      }
      logger.warn(
          "Inventory not found (attempt {}/{}); pressing Escape to close any open interface",
          attempt,
          MAX_ATTEMPTS);
      pressKey(KeyEvent.VK_ESCAPE);
      waitRandomMillis(1000, 1800);
    }
    BufferedImage frame = ScreenManager.captureWindow();
    saveFrame("no_inventory", frame);
    stopAtStart(
        "the inventory is not on screen (log in, use the fixed-size layout and close any open"
            + " interface)"
            + ClientFrame.sizeNote(frame));
  }

  /**
   * Clicks the inventory tab so the inventory, not another side panel such as Skills, is showing,
   * then re-maps the inventory slots. In the fixed-size layout, clicking the open tab does nothing.
   */
  private void openInventoryTab() {
    Rectangle tab = controller().zones().getCtrlPanel().get("inventoryTab");
    if (tab == null) {
      logger.warn("No inventory tab zone mapped; assuming the inventory is open");
      return;
    }
    click("inventoryTab", tab);
    waitRandomMillis(400, 800);
    // Zones are mapped at start-up, possibly while another panel was showing
    controller().zones().mapper();
    reactionPause();
  }

  /** Closes the bank with its X button, falling back to Escape. */
  private void closeBank() {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      if (!bankIsOpen()) {
        return;
      }
      Rectangle close = findInWindow(BANK_CLOSE);
      if (close != null && attempt < MAX_ATTEMPTS) {
        click("bankClose", close);
      } else {
        pressKey(KeyEvent.VK_ESCAPE);
      }
      if (waitFor(() -> !bankIsOpen(), 2500)) {
        logger.info("Bank closed");
        reactionPause();
        return;
      }
    }
    fail("could not close the bank");
  }

  // ---------------------------------------------------------------------------------------------
  // AFK behaviour
  // ---------------------------------------------------------------------------------------------

  /**
   * Waits 1-4 minutes, skewed towards the shorter end and drifting longer as the session goes on,
   * while the cursor sometimes leaves the game as if the player switched to other work.
   */
  private void afkBreak() {
    // Never go AFK with the bank open
    if (bankIsOpen()) {
      logger.warn("Bank still open before AFK break; closing it");
      closeBank();
    }
    double u = Math.pow(rng.nextDouble(), 1.4); // skew towards shorter breaks
    double fatigue = 1 + 0.15 * sessionProgress();
    long planned = (long) ((BREAK_MIN_MS + u * (BREAK_MAX_MS - BREAK_MIN_MS)) * fatigue);
    long sinceInput = Duration.between(lastInput, Instant.now()).toMillis();
    long allowed = Math.max(5_000, MAX_IDLE_MS - sinceInput);
    long breakMs = Math.min(Math.min(planned, BREAK_MAX_MS), allowed);
    logger.info("AFK break for {}s", breakMs / 1000);

    long start = System.currentTimeMillis();
    // Leave the cursor where it is for a moment before wandering off
    waitRandomMillis(1500, 6000);

    double r = rng.nextDouble();
    if (r < 0.55) {
      moveOffWindow();
    } else if (r < 0.85) {
      driftWithinGame();
    }

    long remaining = breakMs - (System.currentTimeMillis() - start);
    if (remaining > 0) {
      waitMillis(remaining);
    }
  }

  /** Moves the cursor just outside the client, as when switching to another window. */
  private void moveOffWindow() {
    Rectangle w = ScreenManager.getWindowBounds();
    Point p =
        switch (rng.nextInt(3)) {
          case 0 -> new Point(w.width + 15 + rng.nextInt(120), rng.nextInt(w.height));
          case 1 -> new Point(rng.nextInt(w.width), w.height + 15 + rng.nextInt(80));
          default -> new Point(rng.nextInt(w.width), -15 - rng.nextInt(60));
        };
    Point from = controller().mouse().getCurrentPosition();
    controller().mouse().moveTo(p, target.speedFor(from, p));
    // Switching to another window takes focus away from the client shortly after
    waitRandomMillis(200, 900);
    controller().mouse().releaseFocus();
  }

  /** Small idle drift inside the game view, like a hand resting on the mouse. */
  private void driftWithinGame() {
    Point from = controller().mouse().getCurrentPosition();
    if (from == null) {
      return;
    }
    Rectangle w = ScreenManager.getWindowBounds();
    int x = clamp(from.x + (int) (rng.nextGaussian() * 60), 5, w.width - 5);
    int y = clamp(from.y + (int) (rng.nextGaussian() * 40), 5, w.height - 5);
    controller().mouse().moveTo(new Point(x, y), "slow");
  }

  // ---------------------------------------------------------------------------------------------
  // Logout and failure
  // ---------------------------------------------------------------------------------------------

  private void logoutAndStop(String reason) {
    logger.info("Logging out: {} ({} potions this session)", reason, potions);
    try {
      Rectangle tab = controller().zones().getCtrlPanel().get("logoutTab");
      if (tab != null) {
        click("logoutTab", tab);
        waitRandomMillis(700, 1300);
      }
      Rectangle button = resourceExists(LOGOUT_BUTTON) ? findInWindow(LOGOUT_BUTTON) : null;
      if (button != null) {
        click("logoutButton", button);
        waitRandomMillis(2000, 3000);
      } else {
        logger.warn("Logout button not found; stopping while still logged in");
      }
    } finally {
      stop();
    }
  }

  /** Something unexpected happened; log out rather than click blindly. */
  private void fail(String reason) {
    logger.error("Stopping: {}", reason);
    logoutAndStop("error: " + reason);
    checkInterrupted();
  }

  // ---------------------------------------------------------------------------------------------
  // Input helpers
  // ---------------------------------------------------------------------------------------------

  /** Moves to a human-chosen point in {@code rect} and left-clicks it. */
  private void click(String key, Rectangle rect) {
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick(key, rect, from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    waitRandomMillis(40, 160); // settle before pressing
    controller().mouse().leftClick();
    lastInput = Instant.now();
  }

  /** Moves onto an inventory slot and returns the hover text there, without clicking. */
  private String hoverSlot(Rectangle slot) {
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick("inventoryItem", inset(slot, 4), from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    lastInput = Instant.now();
    waitRandomMillis(150, 350);
    return MouseOver.getText(this);
  }

  /**
   * Whether the hover text shows an item already selected: "Use (potion) -> (item)", which names
   * the potion and then something more.
   */
  private boolean somethingSelected(String hover) {
    String l = letters(hover);
    String key = nameKey(primaryName);
    int first = l.indexOf(key);
    boolean potionTwice = first >= 0 && l.indexOf(key, first + key.length()) >= 0;
    return hover.contains(">") || potionTwice;
  }

  /** Saves the whole client after a failure, to see what was on screen. */
  private void saveFrame(String what) {
    saveFrame(what, ScreenManager.captureWindow());
  }

  /** Saves a captured frame, e.g. one taken before pressing Space. */
  private void saveFrame(String what, BufferedImage frame) {
    if (frame == null) {
      return;
    }
    try {
      File file = new File(LEARNED_DIR, what + "_" + System.currentTimeMillis() + ".png");
      file.getParentFile().mkdirs();
      javax.imageio.ImageIO.write(frame, "png", file);
      logger.info("Saved the screen to {}", file);
    } catch (java.io.IOException | RuntimeException e) {
      logger.debug("Could not save the screen: {}", e.getMessage());
    }
  }

  /** Saves the hover text zone after a failed check, to see what the OCR misread. */
  private void saveHoverZone(String what) {
    try {
      File file =
          new File(LEARNED_DIR, "hover_" + what + "_" + System.currentTimeMillis() + ".png");
      file.getParentFile().mkdirs();
      javax.imageio.ImageIO.write(
          ScreenManager.captureZone(controller().zones().getMouseOver()), "png", file);
      logger.info("Saved the hover text to {}", file);
    } catch (java.io.IOException | RuntimeException e) {
      logger.debug("Could not save the hover text: {}", e.getMessage());
    }
  }

  private void pressKey(int keyCode) {
    controller().keyboard().sendKeyDown(keyCode);
    waitRandomMillis(60, 130);
    controller().keyboard().sendKeyRelease(keyCode);
    lastInput = Instant.now();
  }

  /** A human reaction delay between steps: usually 0.3-1.2s, occasionally a longer hesitation. */
  private void reactionPause() {
    if (rng.nextDouble() < 0.08) {
      waitRandomMillis(1200, 3000);
      return;
    }
    double ms = 480 * Math.exp(rng.nextGaussian() * 0.35);
    waitMillis(Math.round(Math.max(250, Math.min(1400, ms))));
  }

  // ---------------------------------------------------------------------------------------------
  // Screen helpers
  // ---------------------------------------------------------------------------------------------

  /** What an image of one inventory slot shows. */
  private enum Item {
    PRIMARY,
    SECONDARY,
    PRODUCT,
    NONE
  }

  /**
   * Classifies a slot image. Every known picture is scored and the closest wins. Unfinished and
   * finished potions share the vial's outline and match each other loosely, so until the finished
   * potion's picture is learned, only a near-exact match counts as a supply and a loose one is
   * taken to be the finished potion.
   */
  private Item classify(BufferedImage img) {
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
    if (productSprite == null && best > EXACT) {
      return Item.PRODUCT;
    }
    return best == primary ? Item.PRIMARY : Item.SECONDARY;
  }

  private static double matchScore(LearnedSprite sprite, BufferedImage img) {
    return TemplateMatching.match(sprite.image(), img, 1.0).score();
  }

  private static double scoreAt(LearnedSprite sprite, BufferedImage window, Rectangle slot) {
    return matchScore(sprite, window.getSubimage(slot.x, slot.y, slot.width, slot.height));
  }

  /** Indices of inventory slots holding the given item. */
  private List<Integer> slotsOf(Item kind) {
    return slotsOf(kind, scan());
  }

  private static List<Integer> slotsOf(Item kind, Item[] inventory) {
    List<Integer> result = new ArrayList<>();
    for (int i = 0; i < inventory.length; i++) {
      if (inventory[i] == kind) {
        result.add(i);
      }
    }
    return result;
  }

  /** Classifies every inventory slot from one capture of the window. */
  private Item[] scan() {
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
  private boolean inventoryIsEmpty() {
    for (Item item : scan()) {
      if (item != Item.NONE) {
        return false;
      }
    }
    return true;
  }

  /** The bank counts as open if either its X button or its Deposit inventory button is visible. */
  private boolean bankIsOpen() {
    return findInWindow(BANK_CLOSE) != null || findInWindow(DEPOSIT) != null;
  }

  private Rectangle findInWindow(String template) {
    return locate(
        img -> TemplateMatching.match(template, img, MATCH), ScreenManager.getWindowBounds());
  }

  /**
   * The best match of a picture anywhere in a region, in region coordinates, whatever its score.
   */
  private MatchResult bestMatch(LearnedSprite sprite, Rectangle region) {
    BufferedImage window = ScreenManager.captureWindow();
    Rectangle r = region.intersection(new Rectangle(0, 0, window.getWidth(), window.getHeight()));
    MatchResult m =
        TemplateMatching.match(
            sprite.image(), window.getSubimage(r.x, r.y, r.width, r.height), 1.0);
    return m.bounds() == null ? null : m;
  }

  private Rectangle locate(
      java.util.function.Function<BufferedImage, MatchResult> matcher, Rectangle region) {
    BufferedImage window = ScreenManager.captureWindow();
    Rectangle r = region.intersection(new Rectangle(0, 0, window.getWidth(), window.getHeight()));
    BufferedImage img = window.getSubimage(r.x, r.y, r.width, r.height);
    MatchResult m = matcher.apply(img);
    if (!m.success()) {
      return null;
    }
    Rectangle b = m.bounds();
    return new Rectangle(b.x + r.x, b.y + r.y, b.width, b.height);
  }

  /** The bank interface occupies the game view: left of the side panel, above the chat box. */
  private Rectangle bankRegion() {
    Rectangle combatTab = controller().zones().getCtrlPanel().get("combatTab");
    Rectangle chat = controller().zones().getChatTabs().get("Chat");
    return new Rectangle(0, 0, combatTab.x - 7, chat.y - 5);
  }

  private boolean waitFor(java.util.function.BooleanSupplier condition, long timeoutMs) {
    long end = System.currentTimeMillis() + timeoutMs;
    while (System.currentTimeMillis() < end) {
      if (condition.getAsBoolean()) {
        return true;
      }
      waitRandomMillis(250, 450);
    }
    return condition.getAsBoolean();
  }

  private double sessionProgress() {
    if (sessionStart == null || sessionEnd == null) {
      return 0;
    }
    double total = Duration.between(sessionStart, sessionEnd).toMillis();
    double done = Duration.between(sessionStart, Instant.now()).toMillis();
    return Math.max(0, Math.min(1, done / total));
  }

  private static boolean resourceExists(String path) {
    return FinishedPotionScript.class.getResource(path) != null;
  }

  private static Rectangle inset(Rectangle r, int by) {
    int w = Math.max(1, r.width - 2 * by);
    int h = Math.max(1, r.height - 2 * by);
    return new Rectangle(r.x + by, r.y + by, w, h);
  }

  private static int clamp(int v, int lo, int hi) {
    return Math.max(lo, Math.min(hi, v));
  }
}
