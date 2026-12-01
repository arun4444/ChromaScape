package com.chromascape.scripts.herbcleaner;

import com.chromascape.base.BaseScript;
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
public class HerbCleanerScript extends BaseScript {

  private static final Logger logger = LogManager.getLogger(HerbCleanerScript.class);

  // --- Templates (cut from this client's own frames; see images/user/herbcleaner) ---
  private static final String TPL = "/images/user/herbcleaner/";
  private static final String DEPOSIT = TPL + "deposit_inventory.png";
  private static final String BANK_CLOSE = TPL + "bank_close.png";
  private static final String LOGOUT_BUTTON = TPL + "logout_button.png";

  /** Exact UI matches score ~0; absent elements scored >= 0.048 in testing. */
  private static final double MATCH = 0.015;

  /**
   * Until the clean herb's picture is learned, only a near-exact match counts as grimy. A clean
   * herb still matches its grimy picture loosely (cadantine: 0.0025), so it is not grimy.
   */
  private static final double EXACT = 0.0008;

  private static final java.io.File LEARNED_DIR = new java.io.File("output/herbcleaner");

  /** Pure red NPC outline (OpenCV HSV). Distinct from ChromaScape's orange-ish "Red". */
  private static final ColourObj BANKER_RED =
      new ColourObj("BankerRed", new Scalar(0, 220, 190, 0), new Scalar(2, 255, 255, 0));

  // --- Session and pacing ---
  private static final Duration SESSION_MIN = Duration.ofHours(2);
  private static final Duration SESSION_MAX = Duration.ofHours(4);
  private static final long BREAK_MIN_MS = 60_000;
  private static final long BREAK_MAX_MS = 240_000;

  /** Keep the gap without input under the game's 5 minute idle logout. */
  private static final long MAX_IDLE_MS = 270_000;

  /** Cleaning 28 herbs takes ~17s; allow generous slack. */
  private static final long CLEAN_TIMEOUT_MS = 45_000;

  private static final int MAX_ATTEMPTS = 3;

  /** How long to wait for a freshly started client to draw its first frame. */
  private static final Duration FRAME_WAIT = Duration.ofSeconds(30);

  private final Random rng = new Random(new SecureRandom().nextLong());
  private final HumanTarget target = new HumanTarget();

  private Instant sessionStart;
  private Instant sessionEnd;
  private Instant lastInput = Instant.now();
  private Point lastBanker;
  private int inventories;
  private LearnedSprite grimySprite;
  private LearnedSprite cleanSprite;
  private String herbName = "herbs";
  private boolean firstCycle = true;

  @Override
  protected void onFirstCycle() {
    ensureInventory();
    learnGrimy();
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
    if (!slotsOf(Herb.GRIMY).isEmpty()) {
      cleanInventory();
      inventories++;
      logger.info("Inventories cleaned this session: {}", inventories);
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
    if (!withdrawGrimy()) {
      closeBank();
      logoutAndStop("out of grimy herbs");
      return;
    }
    closeBank();
  }

  // ---------------------------------------------------------------------------------------------
  // Learning which herb to clean
  // ---------------------------------------------------------------------------------------------

  /**
   * Hovers a herb to confirm the game offers to clean it, then learns its picture from the
   * inventory. Stops the script if the inventory is not full of one kind of grimy herb.
   */
  private void learnGrimy() {
    List<Rectangle> slots = controller().zones().getInventorySlots();
    int slot = rng.nextInt(slots.size());
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick("inventoryHerb", inset(slots.get(slot), 4), from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    lastInput = Instant.now();
    waitRandomMillis(250, 500);
    String hover = MouseOver.getText(this);
    String lower = hover.toLowerCase(Locale.ROOT);
    if (!hoverOffers(hover, "clean")) {
      stopAtStart("hovered item reads '" + hover + "', not a herb to clean");
    }
    int at = lower.indexOf("grimy");
    if (at >= 0) {
      herbName = hover.substring(at).trim().replaceAll("\\s*/.*$", "");
    }

    // Move away so the hover text and cursor do not cover any slot while learning
    waitRandomMillis(200, 600);
    driftIntoGameView();
    waitRandomMillis(300, 700);

    BufferedImage window = ScreenManager.captureWindow();
    LearnedSprite sprite = LearnedSprite.learn(window, slots);
    if (sprite == null) {
      stopAtStart("the inventory is not full of one kind of grimy herb");
    }
    grimySprite = sprite;
    Rectangle hovered = slots.get(slot);
    double score =
        matchScore(sprite, window.getSubimage(hovered.x, hovered.y, hovered.width, hovered.height));
    if (score > EXACT) {
      grimySprite = null;
      stopAtStart("the hovered herb is not the one filling the inventory");
    }
    sprite.save(new java.io.File(LEARNED_DIR, "grimy.png"));
    logger.info(
        "Cleaning '{}' ({} px picture learned from the inventory)", herbName, sprite.pixels());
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
    sprite.save(new java.io.File(LEARNED_DIR, "clean.png"));
    logger.info("Learned the clean herb's picture ({} px)", sprite.pixels());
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
    controller().zones().mapper();
    reactionPause();
  }

  /** Saves the current screen, to see afterwards why something failed. */
  private void saveFrame(String what) {
    saveFrame(what, ScreenManager.captureWindow());
  }

  /** Saves an already captured frame. */
  private void saveFrame(String what, BufferedImage frame) {
    if (frame == null) {
      return;
    }
    try {
      java.io.File file =
          new java.io.File(LEARNED_DIR, what + "_" + System.currentTimeMillis() + ".png");
      file.getParentFile().mkdirs();
      javax.imageio.ImageIO.write(frame, "png", file);
      logger.info("Saved the screen to {}", file);
    } catch (java.io.IOException | RuntimeException e) {
      logger.debug("Could not save the screen: {}", e.getMessage());
    }
  }

  /** Stops before doing anything else, explaining the expected start state. */
  private void stopAtStart(String reason) {
    logger.error(
        "Cannot start: {}. Start with a full inventory of one kind of grimy herb.", reason);
    stop();
    checkInterrupted();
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
      if (!clickIfHoverSays("inventoryHerb", inset(slotRect, 4), "clean")) {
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

  /** Prefers herbs near the cursor, the way a person clicks whatever is closest. */
  private int chooseSlotNearMouse(List<Integer> slots) {
    Point mouse = controller().mouse().getCurrentPosition();
    List<Rectangle> rects = controller().zones().getInventorySlots();
    double[] weights = new double[slots.size()];
    double total = 0;
    for (int i = 0; i < slots.size(); i++) {
      Rectangle r = rects.get(slots.get(i));
      double d = mouse == null ? 0 : mouse.distance(r.getCenterX(), r.getCenterY());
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
      boolean viaHerb = rng.nextDouble() < 0.3;
      if (viaHerb) {
        // With withdraw quantity "All", clicking one clean herb deposits all of them
        List<Integer> clean = slotsOf(Herb.CLEAN);
        if (!clean.isEmpty()) {
          Rectangle r = controller().zones().getInventorySlots().get(chooseSlotNearMouse(clean));
          click("inventoryHerb", inset(r, 4));
        } else {
          viaHerb = false;
        }
      }
      if (!viaHerb) {
        Rectangle button = findInWindow(DEPOSIT);
        if (button == null) {
          fail("deposit button not visible");
        }
        click("depositButton", button);
      }
      if (waitFor(this::inventoryHasNoHerbs, 3000)) {
        logger.info("Deposited inventory");
        reactionPause();
        return;
      }
      logger.warn("Inventory not empty after deposit (attempt {})", attempt);
    }
    fail("could not deposit the inventory");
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
    logger.info("Logging out: {}", reason);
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

  /**
   * Moves to a point in {@code rect} and clicks only if the hover text contains {@code word}.
   *
   * @return whether it clicked
   */
  private boolean clickIfHoverSays(String key, Rectangle rect, String word) {
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick(key, rect, from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    lastInput = Instant.now();
    waitRandomMillis(120, 300);
    String hover = MouseOver.getText(this);
    if (!hoverOffers(hover, word)) {
      logger.warn("Hover text '{}' does not offer '{}'; not clicking", hover, word);
      return false;
    }
    controller().mouse().leftClick();
    lastInput = Instant.now();
    return true;
  }

  /**
   * Whether the hover text offers {@code word}. The OCR sometimes drops letters of the white action
   * word when the scene behind the text is bright (e.g. "Clean" read as "Cln"), so for "clean" a
   * grimy herb whose action is not "Use" also counts: its left-click option is always Clean. The
   * "y" of "Grimy" is often lost too ("nGrimIwarfweed"), so "grim" is enough. The slot was already
   * picked by its grimy picture; this only guards against using a clean herb.
   */
  static boolean hoverOffers(String hover, String word) {
    String lower = hover.toLowerCase(Locale.ROOT);
    if (lower.contains(word)) {
      return true;
    }
    return word.equals("clean") && lower.contains("grim") && !lower.startsWith("use");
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

  private static double matchScore(LearnedSprite sprite, BufferedImage img) {
    return TemplateMatching.match(sprite.image(), img, 1.0).score();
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
    BufferedImage window = ScreenManager.captureWindow();
    List<Rectangle> slots = controller().zones().getInventorySlots();
    List<Integer> result = new ArrayList<>();
    for (int i = 0; i < slots.size(); i++) {
      Rectangle s = slots.get(i);
      if (classify(window.getSubimage(s.x, s.y, s.width, s.height)) == kind) {
        result.add(i);
      }
    }
    return result;
  }

  /** True when no herbs of either kind remain in the inventory. */
  private boolean inventoryHasNoHerbs() {
    return slotsOf(Herb.GRIMY).isEmpty() && slotsOf(Herb.CLEAN).isEmpty();
  }

  /** The bank counts as open if either its X button or its Deposit inventory button is visible. */
  private boolean bankIsOpen() {
    return findInWindow(BANK_CLOSE) != null || findInWindow(DEPOSIT) != null;
  }

  private Rectangle findInWindow(String template) {
    return findInRegion(template, ScreenManager.getWindowBounds());
  }

  private Rectangle findInRegion(String template, Rectangle region) {
    return locate(img -> TemplateMatching.match(template, img, MATCH), region);
  }

  private Rectangle findSprite(LearnedSprite sprite, Rectangle region) {
    return locate(img -> TemplateMatching.match(sprite.image(), img, MATCH), region);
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
    return HerbCleanerScript.class.getResource(path) != null;
  }

  private static Rectangle pad(Rectangle r, int by) {
    return new Rectangle(r.x - by, r.y - by, r.width + 2 * by, r.height + 2 * by);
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
