package com.chromascape.base.banking;

import com.chromascape.base.BaseScript;
import com.chromascape.utils.actions.HoverPhrase;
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
 * Shared base for scripts that stand at a Grand Exchange banker in the fixed-size layout: checking
 * the client at start-up, opening and closing the bank, AFK breaks, logging out and stopping, and
 * human-like input helpers. Subclasses supply the skilling loop in {@link #cycle()}.
 *
 * <p>Setup common to every such script: fixed-size layout; bankers highlighted with a pure red
 * (#FF0000) outline.
 */
public abstract class BankStandingScript extends BaseScript {

  private static final Logger logger = LogManager.getLogger(BankStandingScript.class);

  /**
   * Where the script saves learned pictures and screenshots taken after failures.
   *
   * @return the output folder, e.g. {@code output/unfpotions}
   */
  protected abstract File outputDir();

  /**
   * What the inventory must hold at start-up, appended to the error when the script cannot start.
   *
   * @return e.g. "Start with a full inventory of one kind of grimy herb."
   */
  protected abstract String startHint();

  /**
   * Appended to the "Logging out" message, e.g. what the session made.
   *
   * @return e.g. {@code " (210 potions this session)"}, or an empty string
   */
  protected String sessionSummary() {
    return "";
  }

  /** Starts the session timer: the session ends after a random 2-4 hours. */
  protected void startSession() {
    sessionStart = Instant.now();
    long spanSeconds = SESSION_MAX.minus(SESSION_MIN).toSeconds();
    long extraSeconds = (long) (rng.nextDouble() * spanSeconds);
    sessionEnd = sessionStart.plus(SESSION_MIN).plusSeconds(extraSeconds);
    logger.info(
        "Session started; will end around {} ({} min)",
        sessionEnd,
        Duration.between(sessionStart, sessionEnd).toMinutes());
  }

  /**
   * Whether the session's planned length has passed.
   *
   * @return {@code true} once it is time to bank and log out
   */
  protected boolean sessionOver() {
    return Instant.now().isAfter(sessionEnd);
  }

  // --- Templates (shared with the herb cleaner; cut from this client's own frames) ---
  protected static final String TPL = "/images/user/herbcleaner/";

  protected static final String DEPOSIT = TPL + "deposit_inventory.png";

  protected static final String BANK_CLOSE = TPL + "bank_close.png";

  protected static final String LOGOUT_BUTTON = TPL + "logout_button.png";

  /** Exact UI matches score ~0; absent elements scored >= 0.048 in testing. */
  protected static final double MATCH = 0.015;

  /**
   * A near-exact match. Similar items match each other loosely (a clean herb scores ~0.0025 against
   * its grimy picture), so bank withdrawals demand this, and so does telling a vial of water from
   * an unfinished potion before the potion's picture is learned.
   */
  protected static final double EXACT = 0.0008;

  /** Pure red NPC outline (OpenCV HSV). Distinct from ChromaScape's orange-ish "Red". */
  protected static final ColourObj BANKER_RED =
      new ColourObj("BankerRed", new Scalar(0, 220, 190, 0), new Scalar(2, 255, 255, 0));

  // --- Session and pacing ---
  protected static final Duration SESSION_MIN = Duration.ofHours(2);

  protected static final Duration SESSION_MAX = Duration.ofHours(4);

  protected static final long BREAK_MIN_MS = 60_000;

  protected static final long BREAK_MAX_MS = 240_000;

  /** Keep the gap without input under the game's 5 minute idle logout. */
  protected static final long MAX_IDLE_MS = 270_000;

  protected static final int MAX_ATTEMPTS = 3;

  /** How long to wait for a freshly started client to draw its first frame. */
  protected static final Duration FRAME_WAIT = Duration.ofSeconds(30);

  /** Slots in the inventory. */
  protected static final int INVENTORY_SLOTS = 28;

  /** Hover text captures before deciding the hovered item is not the one wanted. */
  protected static final int HOVER_READS = 3;

  /** Slots hovered at the start before giving up on reading an item's name. */
  protected static final int START_READS = 3;

  /** Points on a banker hovered in one bank attempt before trying it afresh. */
  protected static final int BANKER_HOVERS = 3;

  protected final Random rng = new Random(new SecureRandom().nextLong());

  protected final HumanTarget target = new HumanTarget();

  protected Instant sessionStart;

  protected Instant sessionEnd;

  protected Instant lastInput = Instant.now();

  protected Point lastBanker;

  protected int inventories;

  protected boolean firstCycle = true;

  /**
   * Makes sure the inventory is showing and its slots are mapped before anything else. ChromaScape
   * maps the zones at start-up, which fails while the bank or another interface hides the side
   * panel's tabs, or while the client is still loading. Stops, saving the screen, if the inventory
   * still cannot be found.
   */
  protected void ensureInventory() {
    // A blank frame (client still loading) fails every match at once; Escape would not help
    String frameProblem = ClientFrame.awaitDrawn(FRAME_WAIT);
    if (frameProblem != null) {
      saveFrame("no_frame");
      stopAtStart(frameProblem + "; " + ClientFrame.STUCK_ADVICE);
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
  protected void openInventoryTab() {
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

  /** Stops before doing anything else, explaining the expected start state. */
  protected void stopAtStart(String reason) {
    logger.error("Cannot start: {}. {}", reason, startHint());
    stop();
    checkInterrupted();
  }

  // ---------------------------------------------------------------------------------------------
  // Banking
  // ---------------------------------------------------------------------------------------------

  /** Clicks a red-outlined banker, confirming the hover text first, until the bank is open. */
  protected void openBank() {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      if (bankIsOpen()) {
        return;
      }
      if (clickBanker()) {
        // Either button will do: the cursor, left where the banker was, can hover one of them
        if (waitFor(this::bankIsOpen, 5000)) {
          logger.info("Bank opened");
          reactionPause();
          return;
        }
        logger.warn("Bank did not open (attempt {})", attempt);
        saveFrame("bank_not_open");
      }
      waitRandomMillis(800, 2000);
    }
    fail("could not open the bank");
  }

  /**
   * Hovers a banker and clicks only if the hover text confirms it. Bankers are tried nearest the
   * last one used first; if one cannot be aimed at or does not confirm, the next is tried.
   */
  protected boolean clickBanker() {
    BufferedImage view = controller().zones().getGameView();
    List<ChromaObj> objs = ColourContours.getChromaObjsInColour(view, BANKER_RED);
    try {
      Rectangle bounds = ScreenManager.getWindowBounds();
      Point anchor =
          lastBanker != null
              ? lastBanker
              : new Point((int) bounds.getCenterX(), (int) bounds.getCenterY());
      List<ChromaObj> bankers = new ArrayList<>();
      for (ChromaObj obj : objs) {
        Rectangle b = obj.boundingBox();
        // Ignore specks and thin fragments; a banker outline is tall
        if (b.height >= 40 && b.width >= 20) {
          bankers.add(obj);
        }
      }
      if (bankers.isEmpty()) {
        logger.warn("No red-outlined banker found");
        saveFrame("banker_not_found");
        return false;
      }
      bankers.sort(
          java.util.Comparator.comparingDouble(
              o -> anchor.distance(o.boundingBox().getCenterX(), o.boundingBox().getCenterY())));

      for (ChromaObj banker : bankers) {
        BankerCore core = BankerCore.of(banker);
        Rectangle box = banker.boundingBox();
        if (core == null) {
          logger.warn(
              "Banker outline at {}x{} ({}x{}) has no inside to aim at",
              box.x,
              box.y,
              box.width,
              box.height);
          continue;
        }
        if (hoverAndClickBanker(core)) {
          lastBanker = new Point((int) box.getCenterX(), (int) box.getCenterY());
          return true;
        }
      }
      // Nothing confirmed: forget the last banker so the next attempt starts afresh
      lastBanker = null;
      return false;
    } finally {
      for (ChromaObj obj : objs) {
        obj.release();
      }
    }
  }

  /** Hovers points in one banker's core, clicking once the hover text names a banker. */
  private boolean hoverAndClickBanker(BankerCore core) {
    for (int tries = 1; tries <= BANKER_HOVERS; tries++) {
      Point from = controller().mouse().getCurrentPosition();
      Point p = target.pick("banker", core.box, from, core::contains);
      if (p == null) {
        p = core.randomPoint(rng);
      }
      controller().mouse().moveTo(p, target.speedFor(from, p));
      // Glance at the hover text before committing, like a person would; the first capture
      // after a move can still show what was under the cursor before
      String hover = "";
      for (int read = 0; read < HOVER_READS && !hover.contains("bank"); read++) {
        waitRandomMillis(120, 300);
        hover = MouseOver.getText(this).toLowerCase(Locale.ROOT);
      }
      if (hover.contains("bank")) {
        controller().mouse().leftClick();
        lastInput = Instant.now();
        return true;
      }
      logger.warn("Hover text '{}' is not a banker (try {}); not clicking", hover, tries);
      saveFrame("banker_hover");
    }
    return false;
  }

  /**
   * The part of a banker's filled outline worth aiming at. The outline's edge and the gaps between
   * limbs are floor, so points must lie some way inside it. How far depends on how thick the
   * outline really is: a banker seen at an angle is a thin slanted shape whose bounding box
   * overstates its thickness, so the margin is a share of the deepest point's depth, not of the
   * box.
   */
  static final class BankerCore {
    /** Ideal margin as a share of the bounding box's smaller side. */
    private static final double BOX_SHARE = 0.2;

    /** Never demand more than this share of the outline's actual depth. */
    private static final double DEPTH_SHARE = 0.5;

    private static final double MIN_MARGIN = 2;

    final Rectangle box;
    private final double[] depth;
    private final double margin;
    private final List<Point> points;

    private BankerCore(Rectangle box, double[] depth, double margin, List<Point> points) {
      this.box = box;
      this.depth = depth;
      this.margin = margin;
      this.points = points;
    }

    /**
     * Measures an outline's interior.
     *
     * @return its core, or {@code null} if no point lies inside it
     */
    static BankerCore of(ChromaObj obj) {
      Rectangle box = obj.boundingBox();
      double[] depth = new double[box.width * box.height];
      double deepest = 0;
      for (int y = 0; y < box.height; y++) {
        for (int x = 0; x < box.width; x++) {
          double d = ColourContours.depthInContour(new Point(box.x + x, box.y + y), obj.contour());
          depth[y * box.width + x] = d;
          deepest = Math.max(deepest, d);
        }
      }
      if (deepest <= 0) {
        return null;
      }
      double margin = Math.min(Math.min(box.width, box.height) * BOX_SHARE, deepest * DEPTH_SHARE);
      margin = Math.min(Math.max(margin, MIN_MARGIN), deepest);
      List<Point> points = new ArrayList<>();
      for (int i = 0; i < depth.length; i++) {
        if (depth[i] >= margin) {
          points.add(new Point(box.x + i % box.width, box.y + i / box.width));
        }
      }
      return new BankerCore(box, depth, margin, points);
    }

    boolean contains(Point p) {
      int x = p.x - box.x;
      int y = p.y - box.y;
      return x >= 0
          && y >= 0
          && x < box.width
          && y < box.height
          && depth[y * box.width + x] >= margin;
    }

    /** Any core point, for when the habitual spot near the box's centre falls outside it. */
    Point randomPoint(Random random) {
      return new Point(points.get(random.nextInt(points.size())));
    }
  }

  /** Closes the bank with its X button, falling back to Escape. */
  protected void closeBank() {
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

  /**
   * Finds the bank's Deposit inventory button. A hovered button looks different from the template,
   * and the cursor is often left on it: the banker clicked to open the bank can stand right behind
   * it. So if it is not found, the cursor moves away and it is looked for again.
   *
   * @return the button's bounds, or {@code null} if it is still not visible
   */
  protected Rectangle findDepositButton() {
    Rectangle button = findInWindow(DEPOSIT);
    if (button != null) {
      return button;
    }
    logger.info(
        "Deposit button not found with the cursor at {}; moving the cursor away",
        controller().mouse().getCurrentPosition());
    saveFrame("deposit_not_found");
    moveCursorOffBankItems();
    return findInWindow(DEPOSIT);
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

  /** The bank counts as open if either its X button or its Deposit inventory button is visible. */
  protected boolean bankIsOpen() {
    return findInWindow(BANK_CLOSE) != null || findInWindow(DEPOSIT) != null;
  }

  /** The bank interface occupies the game view: left of the side panel, above the chat box. */
  protected Rectangle bankRegion() {
    Rectangle combatTab = controller().zones().getCtrlPanel().get("combatTab");
    Rectangle chat = controller().zones().getChatTabs().get("Chat");
    return new Rectangle(0, 0, combatTab.x - 7, chat.y - 5);
  }

  // ---------------------------------------------------------------------------------------------
  // AFK behaviour
  // ---------------------------------------------------------------------------------------------

  /**
   * Waits 1-4 minutes, skewed towards the shorter end and drifting longer as the session goes on,
   * while the cursor sometimes leaves the game as if the player switched to other work.
   */
  protected void afkBreak() {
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
  protected void moveOffWindow() {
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
  protected void driftWithinGame() {
    Point from = controller().mouse().getCurrentPosition();
    if (from == null) {
      return;
    }
    Rectangle w = ScreenManager.getWindowBounds();
    int x = clamp(from.x + (int) (rng.nextGaussian() * 60), 5, w.width - 5);
    int y = clamp(from.y + (int) (rng.nextGaussian() * 40), 5, w.height - 5);
    controller().mouse().moveTo(new Point(x, y), "slow");
  }

  /** Moves the cursor to a random spot in the game view, away from the inventory. */
  protected void driftIntoGameView() {
    Rectangle bank = bankRegion();
    Point p =
        new Point(
            bank.x + 40 + rng.nextInt(Math.max(1, bank.width - 80)),
            bank.y + 40 + rng.nextInt(Math.max(1, bank.height - 80)));
    Point from = controller().mouse().getCurrentPosition();
    controller().mouse().moveTo(p, target.speedFor(from, p));
  }

  /** How far through the session this is, from 0 at the start to 1 at its planned end. */
  protected double sessionProgress() {
    if (sessionStart == null || sessionEnd == null) {
      return 0;
    }
    double total = Duration.between(sessionStart, sessionEnd).toMillis();
    double done = Duration.between(sessionStart, Instant.now()).toMillis();
    return Math.max(0, Math.min(1, done / total));
  }

  // ---------------------------------------------------------------------------------------------
  // Logout and failure
  // ---------------------------------------------------------------------------------------------

  /**
   * Logs out (closing the bank first, since it hides the logout tab) and stops the script.
   *
   * @param reason why the session is ending, for the log
   */
  protected void logoutAndStop(String reason) {
    logger.info("Logging out: {}{}", reason, sessionSummary());
    try {
      closeBankBeforeLogout();
      Rectangle tab = controller().zones().getCtrlPanel().get("logoutTab");
      if (tab != null) {
        click("logoutTab", tab);
        waitRandomMillis(700, 1300);
      }
      // The panel can take a moment to draw, so look for the button for a few seconds
      Rectangle[] found = new Rectangle[1];
      if (resourceExists(LOGOUT_BUTTON)) {
        waitFor(() -> (found[0] = findInWindow(LOGOUT_BUTTON)) != null, 3000);
      }
      Rectangle button = found[0];
      if (button != null) {
        click("logoutButton", button);
        waitRandomMillis(2000, 3000);
      } else {
        logger.warn("Logout button not found; stopping while still logged in");
        saveFrame("logout_not_found");
      }
    } finally {
      stop();
    }
  }

  /**
   * Closes the bank if it is open, since it hides the side panel's tabs and so the logout button.
   * Unlike {@link #closeBank()} this never calls {@link #fail}, which would loop back here.
   */
  protected void closeBankBeforeLogout() {
    for (int attempt = 1; attempt <= 2 && bankIsOpen(); attempt++) {
      Rectangle close = attempt == 1 ? findInWindow(BANK_CLOSE) : null;
      if (close != null) {
        click("bankClose", close);
      } else {
        pressKey(KeyEvent.VK_ESCAPE);
      }
      if (waitFor(() -> !bankIsOpen(), 2500)) {
        logger.info("Bank closed");
        waitRandomMillis(300, 700);
        return;
      }
    }
    if (bankIsOpen()) {
      logger.warn("Could not close the bank before logging out");
    }
  }

  /** Something unexpected happened; log out rather than click blindly. */
  protected void fail(String reason) {
    logger.error("Stopping: {}", reason);
    logoutAndStop("error: " + reason);
    checkInterrupted();
  }

  // ---------------------------------------------------------------------------------------------
  // Input helpers
  // ---------------------------------------------------------------------------------------------

  /** Moves to a human-chosen point in {@code rect} and left-clicks it. */
  protected void click(String key, Rectangle rect) {
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick(key, rect, from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    waitRandomMillis(40, 160); // settle before pressing
    controller().mouse().leftClick();
    lastInput = Instant.now();
  }

  /** Presses and releases a key, with a human-length hold. */
  protected void pressKey(int keyCode) {
    controller().keyboard().sendKeyDown(keyCode);
    waitRandomMillis(60, 130);
    controller().keyboard().sendKeyRelease(keyCode);
    lastInput = Instant.now();
  }

  /** A human reaction delay between steps: usually 0.3-1.2s, occasionally a longer hesitation. */
  protected void reactionPause() {
    if (rng.nextDouble() < 0.08) {
      waitRandomMillis(1200, 3000);
      return;
    }
    double ms = 480 * Math.exp(rng.nextGaussian() * 0.35);
    waitMillis(Math.round(Math.max(250, Math.min(1400, ms))));
  }

  /**
   * Polls a condition until it holds or the timeout passes.
   *
   * @return whether the condition held in time
   */
  protected boolean waitFor(java.util.function.BooleanSupplier condition, long timeoutMs) {
    long end = System.currentTimeMillis() + timeoutMs;
    while (System.currentTimeMillis() < end) {
      if (condition.getAsBoolean()) {
        return true;
      }
      waitRandomMillis(250, 450);
    }
    return condition.getAsBoolean();
  }

  /**
   * Finds a template image anywhere in the client.
   *
   * @param template the template's resource path
   * @return its bounds in client coordinates, or {@code null} if it is not on screen
   */
  protected Rectangle findInWindow(String template) {
    return locate(
        img -> TemplateMatching.match(template, img, MATCH), ScreenManager.getWindowBounds());
  }

  /**
   * Runs a matcher on one region of the client.
   *
   * @return the match's bounds in client coordinates, or {@code null} if it failed
   */
  protected Rectangle locate(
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

  /** The best match score of a learned picture in an image; lower is closer. */
  protected static double matchScore(LearnedSprite sprite, BufferedImage img) {
    return TemplateMatching.match(sprite.image(), img, 1.0).score();
  }

  /** Saves the whole client after a failure, to see what was on screen. */
  protected void saveFrame(String what) {
    saveFrame(what, ScreenManager.captureWindow());
  }

  /** Saves a captured frame, e.g. one taken before pressing Space. */
  protected void saveFrame(String what, BufferedImage frame) {
    if (frame == null) {
      return;
    }
    try {
      File file = new File(outputDir(), what + "_" + System.currentTimeMillis() + ".png");
      file.getParentFile().mkdirs();
      javax.imageio.ImageIO.write(frame, "png", file);
      logger.info("Saved the screen to {}", file);
    } catch (java.io.IOException | RuntimeException e) {
      logger.debug("Could not save the screen: {}", e.getMessage());
    }
  }

  /** Whether a template image is bundled, e.g. one the user has not captured yet. */
  protected static boolean resourceExists(String path) {
    return BankStandingScript.class.getResource(path) != null;
  }

  /** Shrinks a rectangle by {@code by} on every side, keeping it at least 1x1. */
  protected static Rectangle inset(Rectangle r, int by) {
    int w = Math.max(1, r.width - 2 * by);
    int h = Math.max(1, r.height - 2 * by);
    return new Rectangle(r.x + by, r.y + by, w, h);
  }

  /** Limits {@code v} to the range {@code lo..hi}. */
  protected static int clamp(int v, int lo, int hi) {
    return Math.max(lo, Math.min(hi, v));
  }

  /** Grows a rectangle by {@code by} on every side. */
  protected static Rectangle pad(Rectangle r, int by) {
    return new Rectangle(r.x - by, r.y - by, r.width + 2 * by, r.height + 2 * by);
  }

  // ---------------------------------------------------------------------------------------------
  // The loop
  // ---------------------------------------------------------------------------------------------

  /**
   * Checks the client and the starting inventory, learns the supplies, and starts the session
   * timer.
   */
  @Override
  protected void onFirstCycle() {
    ensureInventory();
    learnSupplies();
    startSession();
  }

  /**
   * One round: work through the inventory, take an AFK break, then bank: deposit and restock, or
   * log out once the session is over or the supplies run out.
   */
  @Override
  protected void cycle() {
    if (readyToWork()) {
      processInventory();
      inventories++;
      logger.info("Inventories this session: {}{}", inventories, sessionSummary());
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
      depositInventory();
      closeBank();
      logoutAndStop("session complete");
      return;
    }

    openBank();
    depositInventory();
    String stop = restock();
    closeBank();
    if (stop != null) {
      logoutAndStop(stop);
    }
  }

  /**
   * Learns what the starting inventory holds, typically from its hover text and pictures, or stops
   * with {@link #stopAtStart}.
   */
  protected abstract void learnSupplies();

  /**
   * Whether the inventory holds what {@link #processInventory()} works on.
   *
   * @return {@code true} to work through the inventory this round
   */
  protected abstract boolean readyToWork();

  /** Works through the whole inventory, e.g. making or cleaning everything in it. */
  protected abstract void processInventory();

  /**
   * Withdraws the next inventory's supplies, with the bank open and the inventory deposited.
   *
   * @return {@code null} when restocked, otherwise why to log out, e.g. "out of grimy herbs"
   */
  protected abstract String restock();

  /**
   * Whether everything to deposit has left the inventory.
   *
   * @return {@code true} once the inventory holds none of the script's items
   */
  protected abstract boolean inventoryCleared();

  /**
   * Slots of one stack that a single click deposits whole (with the bank's withdraw quantity set to
   * cover it), as a person sometimes does instead of using the Deposit button.
   *
   * @return the slots, or an empty list to always use the Deposit button
   */
  protected List<Integer> depositStack() {
    return List.of();
  }

  /** Empties the inventory into the bank, usually with the Deposit button. */
  protected void depositInventory() {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      if (inventoryCleared()) {
        return;
      }
      List<Integer> stack = depositStack();
      if (!stack.isEmpty() && rng.nextDouble() < 0.3) {
        Rectangle r = controller().zones().getInventorySlots().get(chooseSlotNearMouse(stack));
        click("inventoryItem", inset(r, 4));
      } else {
        Rectangle button = findDepositButton();
        if (button == null) {
          fail("deposit button not visible");
        }
        click("depositButton", button);
      }
      if (waitFor(this::inventoryCleared, 3000)) {
        logger.info("Deposited inventory");
        reactionPause();
        return;
      }
      logger.warn("Inventory not empty after deposit (attempt {})", attempt);
    }
    fail("could not deposit the inventory");
  }

  // ---------------------------------------------------------------------------------------------
  // The inventory
  // ---------------------------------------------------------------------------------------------

  /**
   * Picks one of the given slots, preferring those near {@code anchor}, the way a person clicks
   * whatever is closest.
   *
   * @param slots inventory slot indices to choose from; not empty
   * @param anchor the point to prefer slots near, or {@code null} for no preference
   * @return the chosen slot index
   */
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

  /** {@link #chooseSlotNear} the cursor. */
  protected int chooseSlotNearMouse(List<Integer> slots) {
    return chooseSlotNear(slots, controller().mouse().getCurrentPosition());
  }

  /**
   * Every inventory slot's image, from one capture of the window.
   *
   * @return one image per slot, in slot order
   */
  protected List<BufferedImage> inventorySlotImages() {
    BufferedImage window = ScreenManager.captureWindow();
    List<BufferedImage> images = new ArrayList<>();
    for (Rectangle s : controller().zones().getInventorySlots()) {
      images.add(window.getSubimage(s.x, s.y, s.width, s.height));
    }
    return images;
  }

  /**
   * Moves the cursor into the game view and captures the window, so neither the cursor nor its
   * hover text covers an inventory slot, e.g. before learning pictures from the inventory.
   *
   * @return the captured window
   */
  protected BufferedImage captureInventoryUncovered() {
    waitRandomMillis(200, 600);
    driftIntoGameView();
    waitRandomMillis(300, 700);
    return ScreenManager.captureWindow();
  }

  // ---------------------------------------------------------------------------------------------
  // Hover text
  // ---------------------------------------------------------------------------------------------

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

  /**
   * Moves onto a human-chosen point in {@code rect} and captures the hover text there, without
   * clicking.
   *
   * @param key the kind of target, for {@link HumanTarget}'s habits, e.g. "inventoryItem"
   * @param rect the area to point at
   * @return the hover text there
   */
  protected Hover hoverAt(String key, Rectangle rect) {
    Point from = controller().mouse().getCurrentPosition();
    Point p = target.pick(key, rect, from);
    controller().mouse().moveTo(p, target.speedFor(from, p));
    lastInput = Instant.now();
    waitRandomMillis(150, 350);
    BufferedImage image = HoverPhrase.capture(this);
    return new Hover(MouseOver.getText(image), image);
  }

  /** {@link #hoverAt} an inventory slot. */
  protected Hover hoverSlot(Rectangle slot) {
    return hoverAt("inventoryItem", inset(slot, 4));
  }

  /**
   * Moves onto a human-chosen point in {@code rect} and checks that the hover text shows {@code
   * phrase}, without clicking. After a short move (e.g. to the next bank slot) the first capture
   * can still show the previous item's text, so it looks a few times before deciding.
   *
   * @param key the kind of target, for {@link HumanTarget}'s habits
   * @param rect the area to point at
   * @param phrase the exact phrase expected, e.g. "Clean Grimy dwarf weed"
   * @return whether the phrase is shown
   */
  protected boolean hoverShows(String key, Rectangle rect, String phrase) {
    Hover hover = hoverAt(key, rect);
    for (int read = 1; !hover.shows(phrase) && read < HOVER_READS; read++) {
      waitRandomMillis(150, 250);
      BufferedImage image = HoverPhrase.capture(this);
      hover = new Hover(MouseOver.getText(image), image);
    }
    if (hover.shows(phrase)) {
      return true;
    }
    logger.warn("Hover text '{}' is not '{}'; not clicking", hover, phrase);
    saveHoverZone(key);
    return false;
  }

  /**
   * Clicks a point in {@code rect} only if the hover text there shows {@code phrase}.
   *
   * @return whether it clicked
   */
  protected boolean clickIfHoverShows(String key, Rectangle rect, String phrase) {
    if (!hoverShows(key, rect, phrase)) {
      return false;
    }
    controller().mouse().leftClick();
    lastInput = Instant.now();
    return true;
  }

  /**
   * Confirms an item name read by the OCR against the screen, and puts back the spaces the OCR
   * drops: "Dwarfweed" becomes "Dwarf weed". Later checks match whole phrases, so a misread name
   * would make every one of them fail; better to stop at the start.
   *
   * @param hover the hover text over the item, e.g. "Use (item) / ..."
   * @param verb the action before the name, e.g. "Use" or "Clean"
   * @param ocrName the name as the OCR read it
   * @return the name as shown, or {@code null} if the screen does not show "(verb) (ocrName)"
   */
  protected static String confirmName(Hover hover, String verb, String ocrName) {
    if (ocrName == null || ocrName.isBlank()) {
      return null;
    }
    try {
      HoverPhrase.Match m = HoverPhrase.findIgnoringSpaces(hover.image(), verb + ocrName);
      String prefix = "^" + java.util.regex.Pattern.quote(verb) + " ?";
      return m.shown() ? m.text().replaceFirst(prefix, "") : null;
    } catch (IllegalArgumentException e) {
      return null; // a character the hover font lacks: a misread
    }
  }

  /** Saves the hover text zone after a failed check, to see what was on screen. */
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
  // Finding pictures
  // ---------------------------------------------------------------------------------------------

  /**
   * Finds a template image within one region of the client.
   *
   * @return its bounds in client coordinates, or {@code null} if it is not there
   */
  protected Rectangle findInRegion(String template, Rectangle region) {
    return locate(img -> TemplateMatching.match(template, img, MATCH), region);
  }

  /**
   * Finds a learned picture within one region of the client.
   *
   * @return its bounds in client coordinates, or {@code null} if it is not there
   */
  protected Rectangle findSprite(LearnedSprite sprite, Rectangle region) {
    return locate(img -> TemplateMatching.match(sprite.image(), img, MATCH), region);
  }

  /**
   * The best match of a picture anywhere in a region, in region coordinates, whatever its score.
   *
   * @return the match, or {@code null} if the picture does not fit in the region
   */
  protected MatchResult bestMatch(LearnedSprite sprite, Rectangle region) {
    BufferedImage window = ScreenManager.captureWindow();
    Rectangle r = region.intersection(new Rectangle(0, 0, window.getWidth(), window.getHeight()));
    MatchResult m =
        TemplateMatching.match(
            sprite.image(), window.getSubimage(r.x, r.y, r.width, r.height), 1.0);
    return m.bounds() == null ? null : m;
  }

  /** How closely one slot of a captured window matches a learned picture; lower is closer. */
  protected static double scoreAt(LearnedSprite sprite, BufferedImage window, Rectangle slot) {
    return matchScore(sprite, window.getSubimage(slot.x, slot.y, slot.width, slot.height));
  }

  /**
   * An inventory slot whose item's name was read from its hover text.
   *
   * @param slot the slot index
   * @param hover the hover text there
   * @param name the name as shown, or {@code null} if it could not be confirmed
   */
  protected record NamedItem(int slot, Hover hover, String name) {}

  /**
   * Hovers random slots among {@code slots} until the OCR reads an item name that the screen
   * confirms (see {@link #confirmName}). The OCR garbles some reads over busy backgrounds, so a few
   * slots are tried.
   *
   * @param slots the slot indices to try
   * @param verb the action before the name, e.g. "Use"
   * @param ocrName extracts the name from the OCR's reading, e.g. {@link HoverText#itemName}
   * @return the last slot tried, with the confirmed name or {@code null}
   */
  protected NamedItem readItemName(
      List<Integer> slots, String verb, java.util.function.Function<String, String> ocrName) {
    List<Rectangle> rects = controller().zones().getInventorySlots();
    NamedItem last = null;
    for (int read = 0; read < START_READS; read++) {
      int slot = slots.get(rng.nextInt(slots.size()));
      Hover hover = hoverSlot(rects.get(slot));
      last = new NamedItem(slot, hover, confirmName(hover, verb, ocrName.apply(hover.text())));
      if (last.name() != null) {
        return last;
      }
      reactionPause();
    }
    return last;
  }

  /**
   * The slot indices {@code from} (inclusive) to {@code to} (exclusive).
   *
   * @return e.g. {@code range(0, 14)} for the first half of the inventory
   */
  protected static List<Integer> range(int from, int to) {
    return java.util.stream.IntStream.range(from, to).boxed().toList();
  }
}
