package com.chromascape.utils.core.input;

/**
 * Remembers when the game last received a click or key press, the inputs that reset its 5 minute
 * idle logout. Cursor movement alone is not counted, to stay on the safe side.
 */
public final class InputClock {

  private static volatile long last = System.currentTimeMillis();

  private InputClock() {}

  /** Records a click or key press now. */
  public static void mark() {
    last = System.currentTimeMillis();
  }

  /**
   * How long since the last click or key press.
   *
   * @return milliseconds since {@link #mark()} was last called
   */
  public static long sinceLastMillis() {
    return System.currentTimeMillis() - last;
  }
}
