package com.chromascape.base.banking;

import com.chromascape.utils.actions.HoverPhrase;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Picks an item's name from a list of the names a script expects, using the OCR's reading only to
 * choose which names to try. Each name tried is checked on screen as written, spaces and all, so
 * the name used is always a real one: a misread like "Dwrfweed" can only lead to "Dwarf weed" being
 * tried, never to a made-up spelling being fitted to the screen.
 */
public final class KnownNames {

  /** How many of the names nearest the OCR's reading are checked on screen. */
  static final int CANDIDATES = 6;

  private KnownNames() {}

  /**
   * The known name the hover text shows after {@code verb}.
   *
   * <p>The names nearest the OCR's reading are checked, each as "(verb) (name) /", and must match
   * {@linkplain HoverPhrase.Match#confident() confidently}. The "/" before "N more options", which
   * every inventory item's hover text has, marks where the name ends: without it "Use Torstol"
   * would match "Use Torstol seed". If two names match, the capture cannot tell them apart, and
   * none is returned.
   *
   * @param image the hover text capture
   * @param verb the action before the name, e.g. "Use"
   * @param ocrText the OCR's reading of the whole hover text
   * @param known the names to choose from, as the game writes them
   * @return the name shown, or {@code null} if no known name, or more than one, is
   */
  public static String match(BufferedImage image, String verb, String ocrText, List<String> known) {
    if (ocrText == null || ocrText.isBlank()) {
      return null;
    }
    String found = null;
    for (String name : nearest(ocrText, known, CANDIDATES)) {
      HoverPhrase.Match m;
      try {
        m = HoverPhrase.find(image, verb + " " + name + " /");
      } catch (IllegalArgumentException e) {
        continue; // a character the hover font lacks: a typo in the list
      }
      if (m.confident()) {
        if (found != null) {
          return null;
        }
        found = name;
      }
    }
    return found;
  }

  /**
   * Whether the OCR's reading is close to some known name: the name, ignoring spaces and case,
   * appears in the reading with at most one edit in four letters. Then a failure to {@link #match}
   * it is a bad capture, worth reading again, not an item missing from the list.
   */
  public static boolean nearKnown(String ocrText, List<String> known) {
    if (ocrText == null || ocrText.isBlank()) {
      return false;
    }
    String text = normalize(ocrText);
    for (String name : known) {
      String n = normalize(name);
      if (distanceWithin(n, text) <= n.length() / 4) {
        return true;
      }
    }
    return false;
  }

  /** The {@code count} known names nearest the OCR's reading, nearest first. */
  static List<String> nearest(String ocrText, List<String> known, int count) {
    String text = normalize(ocrText);
    List<String> sorted = new ArrayList<>(known);
    sorted.sort(Comparator.comparingInt(name -> distanceWithin(normalize(name), text)));
    return sorted.subList(0, Math.min(count, sorted.size()));
  }

  /**
   * The fewest single-letter edits that turn {@code name} into some stretch of {@code text}; the
   * text around that stretch is free, so the verb and the "/ 2 more options" after a name, or
   * however the OCR garbled them, cost nothing.
   */
  static int distanceWithin(String name, String text) {
    int[] prev = new int[text.length() + 1]; // a stretch may start anywhere: row 0 is all zeros
    for (int i = 1; i <= name.length(); i++) {
      int[] cur = new int[text.length() + 1];
      cur[0] = i;
      for (int j = 1; j <= text.length(); j++) {
        int same = name.charAt(i - 1) == text.charAt(j - 1) ? 0 : 1;
        cur[j] = Math.min(prev[j - 1] + same, Math.min(prev[j], cur[j - 1]) + 1);
      }
      prev = cur;
    }
    int best = Integer.MAX_VALUE;
    for (int d : prev) {
      best = Math.min(best, d); // and end anywhere
    }
    return best;
  }

  /** As the OCR reads it: no spaces, and case is not to be trusted. */
  private static String normalize(String s) {
    return s.replace(" ", "").toLowerCase(Locale.ROOT);
  }
}
