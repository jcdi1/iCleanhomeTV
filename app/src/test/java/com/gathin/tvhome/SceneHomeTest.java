package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Plain JVM tests for scene_home: where the row of cards scrolls to and how dark an unfocused card is. */
public class SceneHomeTest {

    @Test
    public void theFocusMovesThroughTheFirstHalfBeforeTheRowFollows() {
        // 1920 px wide, 480 px cells: four are visible, so the middle pivot is the second cell and the row stands
        // still while the focus is on it (dx 0). The first cell sits before the pivot, so its target is negative
        // and clamps at the row's start.
        assertEquals(0, SceneHome.followDx(480, 480, 0, 1920));
        assertEquals(-480, SceneHome.followDx(0, 480, 0, 1920));
    }

    @Test
    public void pastThePivotTheRowFollowsTheFocusOneCellAtATime() {
        assertEquals(480, SceneHome.followDx(960, 480, 0, 1920));
        assertEquals(960, SceneHome.followDx(1440, 480, 0, 1920));
    }

    @Test
    public void sixVisibleCellsPutThePivotOnTheThird() {
        // 1920 / 320 = six visible: the third cell is the pivot (index 2), so the row follows from the fourth.
        assertEquals(0, SceneHome.followDx(640, 320, 0, 1920));
        assertEquals(320, SceneHome.followDx(960, 320, 0, 1920));
    }

    @Test
    public void fiveVisibleCellsPutThePivotOnTheThirdToo() {
        // 1920 / 384 = five visible: (5-1)/2 = 2, the third cell.
        assertEquals(0, SceneHome.followDx(768, 384, 0, 1920));
        assertEquals(384, SceneHome.followDx(1152, 384, 0, 1920));
    }

    @Test
    public void aRowWithNoCellWidthOrNoViewportNeverScrolls() {
        assertEquals(0, SceneHome.followDx(500, 0, 0, 1920));
        assertEquals(0, SceneHome.followDx(500, 480, 800, 800));
    }

    @Test
    public void theLastCardGetsTheRestOfTheViewportAfterIt() {
        // 1920 px wide, 419 px cells: the last cell can reach the left edge only with 1501 px after it.
        assertEquals(1501, SceneHome.endSpacePx(1920, 419, 0));
        assertEquals(1477, SceneHome.endSpacePx(1920, 419, 24));
    }

    @Test
    public void aRowNarrowerThanItsViewportNeedsNoEndSpace() {
        assertEquals(0, SceneHome.endSpacePx(400, 419, 0));
        assertEquals(0, SceneHome.endSpacePx(419, 419, 0));
    }

    @Test
    public void aWhiteBannerFloodsGreyNotWhite() {
        assertEquals(0xFF737373, SceneHome.floodTint(0xFFFFFFFF));
    }

    @Test
    public void aVividColourKeepsItsHueAndIsCappedAtThreeQuartersBrightness() {
        assertEquals(0xFFBF0000, SceneHome.floodTint(0xFFFF0000));
    }

    @Test
    public void aColourDarkerThanItsCapIsLeftAlone() {
        assertEquals(0xFF301020, SceneHome.floodTint(0xFF301020));
        assertEquals(0xFF000000, SceneHome.floodTint(0xFF000000));
    }

    @Test
    public void fullBrightnessNeedsNoLayerAndZeroBrightnessIsBlack() {
        assertEquals(0f, SceneHome.dimAlpha(1f), 0f);
        assertEquals(1f, SceneHome.dimAlpha(0f), 0f);
    }

    @Test
    public void theRestingBrightnessIsAFortyPercentBlackLayer() {
        assertEquals(0.4f, SceneHome.dimAlpha(SceneHome.REST_BRIGHTNESS), 0.0001f);
    }

    @Test
    public void brightnessOutsideZeroToOneIsClamped() {
        assertEquals(0f, SceneHome.dimAlpha(1.7f), 0f);
        assertEquals(1f, SceneHome.dimAlpha(-0.3f), 0f);
    }
}
