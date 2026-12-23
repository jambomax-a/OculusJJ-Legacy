package com.oculus.jj.model;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

class DicomImageCacheTest {

    @Test
    void reusesCachedDicomPixAcrossSeriesViews() {
        DicomImage image = new DicomImage();
        assertNull(image.getCachedDicomPix());

        DicomPix pix = new DicomPix(image);
        image.setCachedDicomPix(pix);

        assertSame(pix, image.getCachedDicomPix());
        assertSame(pix, image.getCachedDicomPix());
    }
}
