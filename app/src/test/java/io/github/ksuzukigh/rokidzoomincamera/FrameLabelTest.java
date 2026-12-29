package io.github.ksuzukigh.rokidzoomincamera;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class FrameLabelTest {
    /** Text 16 px, gap 6 px, free area 245..540. */
    private static float baseline(float top, float bottom) {
        return FrameOverlayView.labelBaseline(top, bottom, 16f, 6f, 245f, 540f);
    }

    @Test public void smallFrameHasItsCaptionAbove() {
        assertEquals(274f, baseline(280f, 330f), 0.01f);
    }

    @Test public void wideFrameUnderTheHintHasItBelow() {
        assertEquals(432f, baseline(167f, 410f), 0.01f);
    }

    @Test public void tallFrameHasItInside() {
        assertEquals(267f, baseline(0f, 576f), 0.01f);
    }
}
