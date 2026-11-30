package com.chromascape.utils.actions;

import com.chromascape.base.BaseScript;
import com.chromascape.utils.core.screen.colour.ColourObj;
import com.chromascape.utils.core.screen.topology.ColourContours;
import com.chromascape.utils.core.screen.window.ScreenManager;
import com.chromascape.utils.domain.ocr.Ocr;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Locale;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Scalar;

/**
 * Reads the chat box for dialogs that block an action, such as "You need a Herblore level of 66 to
 * make this potion." Such a dialog replaces the chat box until dismissed (Space dismisses it) and
 * is not kept in the chat history, so it must be read before pressing a key.
 */
public final class ChatDialog {

  /** Dialog and game-message text is black. */
  private static final ColourObj BLACK =
      new ColourObj("black", new Scalar(0, 0, 0, 0), new Scalar(0, 0, 0, 0));

  /** Dialogs use the Quill font; game messages use Plain 12. */
  private static final String[] FONTS = {"Quill 8", "Plain 12"};

  private ChatDialog() {}

  /**
   * Reads the black text in the chat box.
   *
   * @param base the running script, usually {@code this}
   * @return the text read in each font, joined with " | "
   */
  public static String read(BaseScript base) {
    Rectangle chat = base.controller().zones().getChatTabs().get("Chat");
    return read(ScreenManager.captureZone(chat));
  }

  /**
   * Reads the black text in an image of the chat box.
   *
   * @param chat an image of the chat box zone
   * @return the text read in each font, joined with " | "
   */
  public static String read(BufferedImage chat) {
    StringBuilder text = new StringBuilder();
    for (String font : FONTS) {
      Mat mask = ColourContours.extractColours(chat, BLACK);
      try {
        if (text.length() > 0) {
          text.append(" | ");
        }
        text.append(Ocr.extractTextFromMask(mask, font, true));
      } finally {
        mask.release();
      }
    }
    return text.toString();
  }

  /**
   * Whether chat text says a level is too low, as in "You need a Herblore level of 66 to make this
   * potion." A level-up ("you've just advanced your Herblore level") does not count.
   *
   * @param text chat text, as read by {@link #read}
   * @return whether the text demands a higher level
   */
  public static boolean needsLevel(String text) {
    String l = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    return l.contains("level") && l.contains("need");
  }
}
