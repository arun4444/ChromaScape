package com.chromascape.scripts.herbcleaner;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * An item's picture learned from an inventory holding many of that item, so no screenshot has to be
 * prepared per item.
 *
 * <p>Every item is drawn at the same place within its slot, while the slot background texture
 * differs from slot to slot. A pixel whose colour is the same in nearly every slot is therefore
 * part of the item; the rest is background and becomes transparent.
 */
public final class LearnedSprite {

  /**
   * Rows at the top of a slot that are left out of the picture: the bank draws stack sizes there,
   * which would spoil matching an item in the bank.
   */
  private static final int SKIP_TOP_ROWS = 13;

  /** Share of slots that must agree on a pixel; lower values let the background texture in. */
  private static final double AGREEMENT = 0.9;

  /** Fewer item pixels than this means the inventory did not hold one kind of item. */
  private static final int MIN_PIXELS = 60;

  private final BufferedImage image;
  private final int pixels;

  private LearnedSprite(BufferedImage image, int pixels) {
    this.image = image;
    this.pixels = pixels;
  }

  /** The picture as ARGB, transparent wherever it is not part of the item. */
  public BufferedImage image() {
    return image;
  }

  /** How many pixels of the picture belong to the item. */
  public int pixels() {
    return pixels;
  }

  /**
   * Learns the item that fills (at least 90% of) the inventory.
   *
   * @param window the captured client window
   * @param slots the 28 inventory slot rectangles
   * @return the item's picture, or {@code null} if no one item fills the inventory
   */
  public static LearnedSprite learn(BufferedImage window, List<Rectangle> slots) {
    int w = Integer.MAX_VALUE;
    int h = Integer.MAX_VALUE;
    for (Rectangle s : slots) {
      w = Math.min(w, s.width);
      h = Math.min(h, s.height);
    }
    int need = (int) Math.ceil(AGREEMENT * slots.size());

    int top = Math.min(SKIP_TOP_ROWS, h - 1);
    int[] colour = new int[w * h];
    boolean[] item = new boolean[w * h];
    int minX = w;
    int minY = h;
    int maxX = -1;
    int maxY = -1;
    Map<Integer, Integer> counts = new HashMap<>();
    for (int y = top; y < h; y++) {
      for (int x = 0; x < w; x++) {
        counts.clear();
        int best = 0;
        int bestColour = 0;
        for (Rectangle s : slots) {
          int rgb = window.getRGB(s.x + x, s.y + y) & 0xFFFFFF;
          int c = counts.merge(rgb, 1, Integer::sum);
          if (c > best) {
            best = c;
            bestColour = rgb;
          }
        }
        if (best >= need) {
          int i = y * w + x;
          item[i] = true;
          colour[i] = bestColour;
          minX = Math.min(minX, x);
          minY = Math.min(minY, y);
          maxX = Math.max(maxX, x);
          maxY = Math.max(maxY, y);
        }
      }
    }
    if (maxX < 0) {
      return null;
    }

    // Crop to the item, keeping its offset inside the slot implicit in the crop
    int cw = maxX - minX + 1;
    int ch = maxY - minY + 1;
    BufferedImage sprite = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB);
    int count = 0;
    for (int y = 0; y < ch; y++) {
      for (int x = 0; x < cw; x++) {
        int i = (minY + y) * w + (minX + x);
        if (item[i]) {
          sprite.setRGB(x, y, 0xFF000000 | colour[i]);
          count++;
        }
      }
    }
    if (count < MIN_PIXELS) {
      return null;
    }
    return new LearnedSprite(sprite, count);
  }

  /** Saves the picture for inspection; failures are ignored. */
  public void save(File file) {
    try {
      file.getParentFile().mkdirs();
      ImageIO.write(image, "png", file);
    } catch (IOException ignored) {
      // Only a debugging aid
    }
  }
}
