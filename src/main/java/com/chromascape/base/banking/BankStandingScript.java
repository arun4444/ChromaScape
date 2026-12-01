package com.chromascape.base.banking;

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
import java.io.File;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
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

  /** Hovers a banker and clicks only if the hover text confirms it. */
  protected boolean clickBanker() {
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
}
