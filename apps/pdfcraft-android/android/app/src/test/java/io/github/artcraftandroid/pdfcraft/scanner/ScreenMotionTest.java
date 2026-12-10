package io.github.artcraftandroid.pdfcraft.scanner;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Which movement each scanner screen change gets (#1061). */
public class ScreenMotionTest {
  @Test public void aRebuildOfTheSameScreenSwapsAtOnce() {
    assertEquals(ScreenMotion.NONE, ScreenMotion.between("editor:0", 2, 3, "editor:0", 2, 3));
    assertEquals(ScreenMotion.NONE, ScreenMotion.between("document:0", 1, -1, "document:0", 1, -1));
  }

  @Test public void anUnnamedScreenNeverMoves() {
    assertEquals(ScreenMotion.NONE, ScreenMotion.between(null, 0, -1, "editor:0", 2, 0));
    assertEquals(ScreenMotion.NONE, ScreenMotion.between("editor:0", 2, 0, null, 0, -1));
  }

  @Test public void goingFurtherInMovesForwardAndBackMovesBack() {
    assertEquals(ScreenMotion.FORWARD, ScreenMotion.between("document:0", 1, -1, "editor:0", 2, 4));
    assertEquals(ScreenMotion.FORWARD, ScreenMotion.between("editor:0", 2, 4, "editor:1", 3, 4));
    assertEquals(ScreenMotion.BACK, ScreenMotion.between("editor:1", 3, 4, "editor:0", 2, 4));
    assertEquals(ScreenMotion.BACK, ScreenMotion.between("editor:0", 2, 4, "document:0", 1, -1));
  }

  @Test public void anotherPageOfTheSameScreenSlidesSideways() {
    assertEquals(ScreenMotion.NEXT_PAGE, ScreenMotion.between("editor:2", 3, 1, "editor:2", 3, 2));
    assertEquals(ScreenMotion.PREVIOUS_PAGE, ScreenMotion.between("editor:0", 2, 5, "editor:0", 2, 4));
  }

  @Test public void screensSideBySideFade() {
    assertEquals(ScreenMotion.FADE, ScreenMotion.between("document:0", 1, -1, "document:1", 1, -1));
  }
}
