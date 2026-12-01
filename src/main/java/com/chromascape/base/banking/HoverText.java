package com.chromascape.base.banking;

import java.util.Locale;

/**
 * Pulls item names out of the OCR's reading of hover text. The OCR drops spaces and garbles some
 * letters, so a name read this way is only a starting point: confirm it against the screen with
 * {@link BankStandingScript#confirmName}, which also puts the spaces back.
 */
public final class HoverText {

  private HoverText() {}

  /**
   * The item's name in a "Use &lt;item&gt; / N more options" hover text. The OCR drops spaces and
   * sometimes the "/", e.g. "UseLantadymepotion(unf)/2moreoptions".
   *
   * @param hover the OCR's reading
   * @return the name as read, without spaces
   */
  public static String itemName(String hover) {
    String s = hover.trim();
    if (s.toLowerCase(Locale.ROOT).startsWith("use")) {
      s = s.substring(3);
    } else {
      // A garbled "Use" ("se", "Us", "e") before the capitalised item name
      s = s.replaceFirst("^(?:se|Us|U|e)(?=[A-Z])", "");
    }
    return s.replaceAll("/.*$", "").replaceAll("\\d*\\s*more\\s*options?$", "").trim();
  }
}
