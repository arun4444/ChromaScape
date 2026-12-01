package com.chromascape.base.banking;

import java.util.Locale;

/**
 * Reads item names out of hover text despite OCR errors: the OCR drops spaces, swaps or drops
 * letters, and garbles punctuation, so names are compared on letters only and allow a few misreads.
 */
public final class HoverText {

  private HoverText() {}

  /** Letters of an item's name a hover text must contain to count as that item. */
  private static final int NAME_KEY_LETTERS = 8;

  /** Misread letters allowed when finding a name key in hover text (OCR drops and swaps some). */
  private static final int NAME_KEY_ERRORS = 2;

  /**
   * The item's name in a "Use &lt;item&gt; / N more options" hover text. The OCR drops spaces and
   * sometimes the "/", e.g. "UseLantadymepotion(unf)/2moreoptions".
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

  /** Lower-case letters only, so spacing and the punctuation the OCR misreads do not matter. */
  public static String letters(String text) {
    return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
  }

  /** The first letters of an item's name, which a hover text naming that item contains. */
  public static String nameKey(String name) {
    String l = letters(name);
    return l.substring(0, Math.min(NAME_KEY_LETTERS, l.length()));
  }

  /** Whether {@code letters} names the item, allowing a few OCR misreads. */
  public static boolean namedIn(String letters, String name) {
    return fuzzyIndexOf(letters, nameKey(name), NAME_KEY_ERRORS) >= 0;
  }

  /**
   * Where {@code key} appears in {@code text} with at most {@code maxErrors} letters dropped, added
   * or swapped, or -1. Short keys allow fewer errors so they cannot match anything.
   */
  public static int fuzzyIndexOf(String text, String key, int maxErrors) {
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

  /**
   * Where the item's name appears in hover text, allowing a few misreads.
   *
   * @param hover the hover text as read
   * @param name the item's name
   * @return the index in {@link #letters(String) letters(hover)}, or -1
   */
  public static int indexOfName(String hover, String name) {
    return fuzzyIndexOf(letters(hover), nameKey(name), NAME_KEY_ERRORS);
  }
}
