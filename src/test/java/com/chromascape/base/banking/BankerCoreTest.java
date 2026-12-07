package com.chromascape.base.banking;

import static org.bytedeco.opencv.global.opencv_core.CV_32SC2;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chromascape.utils.core.screen.topology.ChromaObj;
import com.chromascape.utils.core.screen.topology.ColourContours;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.Random;
import org.bytedeco.javacpp.indexer.IntIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.junit.jupiter.api.Test;

class BankerCoreTest {

  /** A banker seen at an angle: a thin band running corner to corner of a 48x47 box. */
  private static ChromaObj slantedBanker() {
    int[][] pts = {{100, 200}, {112, 200}, {148, 235}, {148, 247}, {136, 247}, {100, 212}};
    Mat contour = new Mat(pts.length, 1, CV_32SC2);
    try (IntIndexer idx = contour.createIndexer()) {
      for (int i = 0; i < pts.length; i++) {
        idx.put(i, 0, 0, pts[i][0]);
        idx.put(i, 0, 1, pts[i][1]);
      }
    }
    return new ChromaObj(0, contour, new Rectangle(100, 200, 49, 48));
  }

  @Test
  void thinSlantedOutlineStillHasCore() {
    ChromaObj banker = slantedBanker();
    // The old rule, 20% of the box's smaller side, demands more depth than this band has
    double boxMargin = Math.min(48, 47) * 0.2;
    boolean anyDeepEnough = false;
    for (int y = 200; y < 248; y++) {
      for (int x = 100; x < 149; x++) {
        anyDeepEnough |=
            ColourContours.depthInContour(new Point(x, y), banker.contour()) >= boxMargin;
      }
    }
    assertFalse(anyDeepEnough);

    BankStandingScript.BankerCore core = BankStandingScript.BankerCore.of(banker);
    assertNotNull(core);
    Random random = new Random(1);
    for (int i = 0; i < 200; i++) {
      Point p = core.randomPoint(random);
      assertTrue(core.contains(p));
      // Well clear of the edge, not on the floor beside the band
      assertTrue(ColourContours.depthInContour(p, banker.contour()) >= 2);
    }
    assertFalse(core.contains(new Point(100, 247)));
    banker.release();
  }
}
