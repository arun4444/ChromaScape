package com.chromascape.utils.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chromascape.utils.actions.HumanPacing.Break;
import com.chromascape.utils.actions.HumanPacing.BreakKind;
import com.chromascape.utils.actions.HumanPacing.Mood;
import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class HumanPacingTest {

  private static final long MINUTE = 60_000;

  @Test
  void betweenStaysInRangeAndTapersAtTheEnds() {
    Random random = new Random(1);
    int[] deciles = new int[10];
    for (int i = 0; i < 50_000; i++) {
      long v = HumanPacing.between(100, 1099, random);
      assertTrue(v >= 100 && v <= 1099);
      deciles[(int) ((v - 100) / 100)]++;
    }
    // Unlike a uniform draw, the ends are rare and the middle common
    assertTrue(deciles[0] < deciles[4] / 10);
    assertTrue(deciles[9] < deciles[5] / 10);
    assertEquals(500, HumanPacing.between(500, 500, random));
  }

  @Test
  void pacedBetweenStaysInRangeAllSession() {
    long[] now = {0};
    HumanPacing pacing = new HumanPacing(new Random(2), () -> now[0]);
    for (int i = 0; i < 20_000; i++) {
      now[0] += 1_000;
      long v = pacing.between(40, 160);
      assertTrue(v >= 40 && v <= 160);
    }
  }

  @Test
  void noScheduledBreakRightAtTheStart() {
    HumanPacing pacing = new HumanPacing(new Random(3), () -> 0L);
    assertNull(pacing.scheduledBreak());
  }

  @Test
  void idlesClusterIntoQuickAndSlowSpells() {
    long[] now = {0};
    HumanPacing pacing = new HumanPacing(new Random(4), () -> now[0]);
    Map<BreakKind, Integer> kinds = new EnumMap<>(BreakKind.class);
    Map<Mood, Integer> moods = new EnumMap<>(Mood.class);
    int sameAsPrevious = 0;
    int idles = 0;
    boolean previousQuick = false;
    while (now[0] < 4 * 60 * MINUTE) {
      moods.merge(pacing.mood(), 1, Integer::sum);
      now[0] += 30_000;
      Break b = pacing.idleAfterTask();
      assertTrue(b.millis() > 0);
      kinds.merge(b.kind(), 1, Integer::sum);
      boolean quick = b.kind() == BreakKind.NOTICE;
      if (idles > 0 && quick == previousQuick) {
        sameAsPrevious++;
      }
      previousQuick = quick;
      idles++;
      now[0] += b.millis();
    }
    // Every kind of idle turns up, including absences longer than the idle logout
    for (BreakKind kind : BreakKind.values()) {
      assertTrue(kinds.containsKey(kind), "no " + kind);
    }
    assertTrue(moods.size() >= 2);
    // Quick and slow idles come in runs, more than independent draws would give
    double quickShare = kinds.get(BreakKind.NOTICE) / (double) idles;
    double independent = quickShare * quickShare + (1 - quickShare) * (1 - quickShare);
    assertTrue(sameAsPrevious / (double) (idles - 1) > independent);
  }

  @Test
  void reactionsSlowWithFatigue() {
    long[] now = {0};
    HumanPacing pacing = new HumanPacing(new Random(5), () -> now[0]);
    now[0] = 10 * MINUTE;
    double fresh = pacing.fatigue();
    now[0] = 4 * 60 * MINUTE;
    assertTrue(pacing.fatigue() > fresh);
    assertTrue(pacing.fatigue() < 1);
  }
}
