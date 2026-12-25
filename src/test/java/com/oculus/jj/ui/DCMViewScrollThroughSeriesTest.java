package com.oculus.jj.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DCMViewScrollThroughSeriesTest {

    @Test
    void modalDefaultFollowsHorosScrollThroughModalities() {
        // Cross-sectional modalities must stop at series boundaries by default
        assertFalse(DCMView.shouldScrollThroughSeries("CT", 0));
        assertFalse(DCMView.shouldScrollThroughSeries("MR", 0));
        assertFalse(DCMView.shouldScrollThroughSeries("PT", 0));
        assertFalse(DCMView.shouldScrollThroughSeries("US", 0));
        assertFalse(DCMView.shouldScrollThroughSeries(null, 0));
        assertFalse(DCMView.shouldScrollThroughSeries("", 0));

        // Horos default enabled modalities (CR, MG, RF, DR, DX, OT)
        assertTrue(DCMView.shouldScrollThroughSeries("CR", 0));
        assertTrue(DCMView.shouldScrollThroughSeries("mg", 0));
        assertTrue(DCMView.shouldScrollThroughSeries("RF", 0));
        assertTrue(DCMView.shouldScrollThroughSeries("dr", 0));
        assertTrue(DCMView.shouldScrollThroughSeries("DX", 0));
        assertTrue(DCMView.shouldScrollThroughSeries("OT", 0));

        // Multi-valued modality strings
        assertTrue(DCMView.shouldScrollThroughSeries("CT\\CR", 0));
        assertFalse(DCMView.shouldScrollThroughSeries("CT\\SR", 0));
    }

    @Test
    void allAndNoneModesOverrideModalityDefaults() {
        assertTrue(DCMView.shouldScrollThroughSeries("CT", 1));
        assertTrue(DCMView.shouldScrollThroughSeries("MR", 1));

        assertFalse(DCMView.shouldScrollThroughSeries("CR", 2));
        assertFalse(DCMView.shouldScrollThroughSeries("DX", 2));
    }

    @Test
    void prefetchRangeClampsToSeriesBounds() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] { 0, 13 },
                ViewerController.getPrefetchRange(0, 100, 12));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] { 87, 100 },
                ViewerController.getPrefetchRange(99, 100, 12));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] { 38, 63 },
                ViewerController.getPrefetchRange(50, 100, 12));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] { 0, 0 },
                ViewerController.getPrefetchRange(0, 0, 12));
    }

    @Test
    void prefetchOrderPrioritizesScrollDirectionAndClampsBounds() {
        org.junit.jupiter.api.Assertions.assertEquals(
                java.util.Arrays.asList(6, 7, 8, 4, 3, 2),
                ViewerController.buildPrefetchOrder(5, 10, 3, 1));
        org.junit.jupiter.api.Assertions.assertEquals(
                java.util.Arrays.asList(4, 3, 2, 6, 7, 8),
                ViewerController.buildPrefetchOrder(5, 10, 3, -1));
        org.junit.jupiter.api.Assertions.assertEquals(
                java.util.Arrays.asList(1, 2, 3),
                ViewerController.buildPrefetchOrder(0, 4, 3, 1));
        org.junit.jupiter.api.Assertions.assertEquals(
                java.util.Arrays.asList(2, 1, 0),
                ViewerController.buildPrefetchOrder(3, 4, 3, -1));
        org.junit.jupiter.api.Assertions.assertTrue(
                ViewerController.buildPrefetchOrder(0, 1, 12, 1).isEmpty());
        org.junit.jupiter.api.Assertions.assertTrue(
                ViewerController.buildPrefetchOrder(0, 0, 12, 1).isEmpty());
    }
}
