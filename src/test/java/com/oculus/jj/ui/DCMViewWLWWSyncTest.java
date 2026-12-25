package com.oculus.jj.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.oculus.jj.model.DicomImage;
import com.oculus.jj.model.DicomPix;

class DCMViewWLWWSyncTest {

    private boolean savedCopySettingsInSeries;
    private boolean savedPropagateSettings;
    private boolean savedDontPropagateWLWW;
    private int savedSyncro;
    private boolean savedSyncSeries;
    private List<Object> syncObserversSnapshot;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void saveGlobalState() throws Exception {
        savedCopySettingsInSeries = DCMView.copySettingsInSeries;
        savedPropagateSettings = DCMView.propagateSettings;
        savedDontPropagateWLWW = DCMView.dontPropagateWLWW;
        savedSyncro = DCMView.syncro;
        savedSyncSeries = DCMView.SYNCSERIES;

        Field observersField = NotificationCenter.class.getDeclaredField("observers");
        observersField.setAccessible(true);
        Map<String, List<NotificationCenter.NotificationObserver>> map =
                (Map<String, List<NotificationCenter.NotificationObserver>>) observersField
                        .get(NotificationCenter.defaultCenter());
        List<NotificationCenter.NotificationObserver> list =
                map.get(NotificationCenter.OsirixDCMViewSyncNotification);
        syncObserversSnapshot = (list != null) ? new ArrayList<>(list) : new ArrayList<>();
    }

    @SuppressWarnings("unchecked")
    @AfterEach
    void restoreGlobalState() throws Exception {
        DCMView.copySettingsInSeries = savedCopySettingsInSeries;
        DCMView.propagateSettings = savedPropagateSettings;
        DCMView.dontPropagateWLWW = savedDontPropagateWLWW;
        DCMView.syncro = savedSyncro;
        DCMView.SYNCSERIES = savedSyncSeries;

        Field observersField = NotificationCenter.class.getDeclaredField("observers");
        observersField.setAccessible(true);
        Map<String, List<NotificationCenter.NotificationObserver>> map =
                (Map<String, List<NotificationCenter.NotificationObserver>>) observersField
                        .get(NotificationCenter.defaultCenter());
        List<NotificationCenter.NotificationObserver> restored = new ArrayList<>();
        for (Object o : syncObserversSnapshot) {
            restored.add((NotificationCenter.NotificationObserver) o);
        }
        map.put(NotificationCenter.OsirixDCMViewSyncNotification, restored);
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                Field f = cls.getDeclaredField(fieldName);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                cls = cls.getSuperclass();
            }
        }
        throw new NoSuchFieldException(fieldName);
    }

    private static DicomPix createPix(String modality, String studyUID, String seriesUID,
            float defaultWL, float defaultWW) throws Exception {
        DicomPix pix = new DicomPix(new DicomImage());
        setField(pix, "modality", modality);
        setField(pix, "studyInstanceUID", studyUID);
        setField(pix, "seriesInstanceUID", seriesUID);
        setField(pix, "defaultWL", defaultWL);
        setField(pix, "defaultWW", defaultWW);
        setField(pix, "windowLevel", defaultWL);
        setField(pix, "windowWidth", defaultWW);
        return pix;
    }

    private static DCMView create2DView(List<DicomPix> pixList, boolean isKey) throws Exception {
        DCMView view = new DCMView();
        setField(view, "is2DViewerCached", true);
        setField(view, "is2DViewerValue", true);
        view.isKeyView = isKey;
        view.dcmPixList = new ArrayList<>(pixList);
        view.curImage = 0;
        view.curDCM = pixList.get(0);
        setField(view, "curWL", view.curDCM.getWindowLevel());
        setField(view, "curWW", view.curDCM.getWindowWidth());
        return view;
    }

    @Test
    void copySettingsInSeriesDefaultsFollowHorosModalities() {
        // mode 0 = Modalities: CT/MR/PT/US propagate, CR/DR/DX/RF/XA do not
        assertTrue(DCMView.shouldCopySettingsInSeriesForModality("CT", 0));
        assertTrue(DCMView.shouldCopySettingsInSeriesForModality("MR", 0));
        assertTrue(DCMView.shouldCopySettingsInSeriesForModality("PT", 0));
        assertTrue(DCMView.shouldCopySettingsInSeriesForModality("US", 0));
        assertTrue(DCMView.shouldCopySettingsInSeriesForModality(null, 0));
        assertTrue(DCMView.shouldCopySettingsInSeriesForModality("", 0));

        assertFalse(DCMView.shouldCopySettingsInSeriesForModality("CR", 0));
        assertFalse(DCMView.shouldCopySettingsInSeriesForModality("DR", 0));
        assertFalse(DCMView.shouldCopySettingsInSeriesForModality("DX", 0));
        assertFalse(DCMView.shouldCopySettingsInSeriesForModality("RF", 0));
        assertFalse(DCMView.shouldCopySettingsInSeriesForModality("XA", 0));

        // mode 1 = All excluded (never copy), mode 2 = None excluded (always copy)
        assertFalse(DCMView.shouldCopySettingsInSeriesForModality("CT", 1));
        assertFalse(DCMView.shouldCopySettingsInSeriesForModality("CR", 1));
        assertTrue(DCMView.shouldCopySettingsInSeriesForModality("CT", 2));
        assertTrue(DCMView.shouldCopySettingsInSeriesForModality("CR", 2));
    }

    @Test
    void findWLWWPresetIdHandlesDefaultsNegativeWLAndOther() throws Exception {
        DicomPix ctPix = createPix("CT", "study1", "series1", 40f, 400f);

        assertEquals("default", DCMView.findWLWWPresetId(40f, 400f, ctPix, false));
        assertEquals("default", DCMView.findWLWWPresetId(40f, 400f, ctPix, true));
        assertEquals("pulmonary", DCMView.findWLWWPresetId(-600f, 1500f, ctPix, true));
        assertEquals("bone", DCMView.findWLWWPresetId(300f, 1500f, ctPix, true));
        assertEquals("other", DCMView.findWLWWPresetId(123f, 456f, ctPix, true));
    }

    @Test
    void scrollingCTSeriesPropagatesNegativeWLWWAndResetRestoresAllSlices() throws Exception {
        DCMView.copySettingsInSeries = true;
        List<DicomPix> slices = java.util.Arrays.asList(
                createPix("CT", "study-ct", "series-ct", 40f, 400f),
                createPix("CT", "study-ct", "series-ct", 45f, 380f),
                createPix("CT", "study-ct", "series-ct", 50f, 360f));
        DCMView view = create2DView(slices, true);

        view.setWLWW(-600f, 1500f);
        assertEquals("pulmonary", view.getActiveWLWWPresetId());
        assertEquals(-600f, view.getCurWL(), 0.01f);
        assertEquals(1500f, view.getCurWW(), 0.01f);

        view.setIndex(1);
        assertEquals(-600f, slices.get(1).getWindowLevel(), 0.01f);
        assertEquals(1500f, slices.get(1).getWindowWidth(), 0.01f);

        view.setIndex(2);
        assertEquals(-600f, slices.get(2).getWindowLevel(), 0.01f);
        assertEquals(1500f, slices.get(2).getWindowWidth(), 0.01f);

        view.resetWLWW();
        assertEquals("default", view.getActiveWLWWPresetId());
        assertFalse(view.hasCustomWLWW());
        assertEquals(40f, slices.get(0).getWindowLevel(), 0.01f);
        assertEquals(400f, slices.get(0).getWindowWidth(), 0.01f);
        assertEquals(45f, slices.get(1).getWindowLevel(), 0.01f);
        assertEquals(380f, slices.get(1).getWindowWidth(), 0.01f);
        assertEquals(50f, slices.get(2).getWindowLevel(), 0.01f);
        assertEquals(360f, slices.get(2).getWindowWidth(), 0.01f);
    }

    @Test
    void imageTilingImmediatelyUpdatesAndResetsAllVisibleTiles() throws Exception {
        DCMView.copySettingsInSeries = true;
        List<DicomPix> slices = java.util.Arrays.asList(
                createPix("CT", "study-tile", "series-tile", 40f, 400f),
                createPix("CT", "study-tile", "series-tile", 40f, 400f),
                createPix("CT", "study-tile", "series-tile", 40f, 400f),
                createPix("CT", "study-tile", "series-tile", 40f, 400f));
        DCMView view = create2DView(slices, true);
        view.imageTilingEnabled = true;
        view.imageRows = 2;
        view.imageCols = 2;

        view.setWLWW(300f, 1500f);
        for (DicomPix p : slices) {
            assertEquals(300f, p.getWindowLevel(), 0.01f);
            assertEquals(1500f, p.getWindowWidth(), 0.01f);
        }

        view.resetWLWW();
        for (DicomPix p : slices) {
            assertEquals(40f, p.getWindowLevel(), 0.01f);
            assertEquals(400f, p.getWindowWidth(), 0.01f);
        }
    }

    @Test
    void twoViewersSyncSameSeriesWLWWAndRespectModalityBoundary() throws Exception {
        DCMView.copySettingsInSeries = true;
        DCMView.propagateSettings = true;
        DCMView.dontPropagateWLWW = false;

        List<DicomPix> s1 = java.util.Arrays.asList(
                createPix("CT", "study-sync", "series-same", 40f, 400f),
                createPix("CT", "study-sync", "series-same", 40f, 400f));
        List<DicomPix> s2 = java.util.Arrays.asList(
                createPix("CT", "study-sync", "series-same", 40f, 400f),
                createPix("CT", "study-sync", "series-same", 40f, 400f));
        List<DicomPix> sPt = java.util.Arrays.asList(
                createPix("PT", "study-sync", "series-pt", 2.5f, 5.0f));

        DCMView view1 = create2DView(s1, true);
        DCMView view2 = create2DView(s2, false);
        DCMView ptView = create2DView(sPt, false);

        view1.setWLWW(-600f, 1500f);
        assertEquals(-600f, view2.getCurWL(), 0.01f);
        assertEquals(1500f, view2.getCurWW(), 0.01f);
        assertEquals(-600f, view2.getCurDCM().getWindowLevel(), 0.01f);
        assertEquals(1500f, view2.getCurDCM().getWindowWidth(), 0.01f);

        // view2 keeps synced WL/WW when scrolled
        view2.setIndex(1);
        assertEquals(-600f, s2.get(1).getWindowLevel(), 0.01f);
        assertEquals(1500f, s2.get(1).getWindowWidth(), 0.01f);

        // PT view must NOT be overwritten by CT WL/WW
        assertEquals(2.5f, ptView.getCurDCM().getWindowLevel(), 0.01f);
        assertEquals(5.0f, ptView.getCurDCM().getWindowWidth(), 0.01f);

        // Reset on view1 resets view2 as well
        view1.resetWLWW();
        assertEquals(40f, view2.getCurWL(), 0.01f);
        assertEquals(400f, view2.getCurWW(), 0.01f);
        assertFalse(view2.hasCustomWLWW());
    }

    @Test
    void computeBestFitDoesNotOverwriteExistingDefaultWLWW() throws Exception {
        DicomPix pix = createPix("CT", "study-bf", "series-bf", 40f, 400f);
        setField(pix, "rawShortData", new short[] { 0, 1000, 2000, 4000 });
        setField(pix, "width", 2);
        setField(pix, "height", 2);
        setField(pix, "isSigned", false);

        pix.computeBestFit();

        assertEquals(40f, pix.getSavedWL(), 0.01f);
        assertEquals(400f, pix.getSavedWW(), 0.01f);
        assertEquals(2000f, pix.getWindowLevel(), 0.01f);
        assertEquals(4000f, pix.getWindowWidth(), 0.01f);
    }

    private static Properties loadProps(String resourcePath) throws IOException {
        Properties props = new Properties();
        try (InputStream is = DCMViewWLWWSyncTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(is, "Missing resource: " + resourcePath);
            try (InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        }
        return props;
    }

    @Test
    void wlwwI18nKeysPresentAndLocalized() throws IOException {
        Properties ja = loadProps("/i18n/messages_ja.properties");
        Properties en = loadProps("/i18n/messages_en.properties");

        String[] keys = {
                "wlww_default",
                "wlww_other",
                "wlww_full_dynamic",
                "wlww_abdomen",
                "wlww_bone",
                "wlww_brain",
                "wlww_pulmonary",
                "wlww_liver",
                "wlww_mediastinum",
                "wlww_soft_tissue",
                "tt.wlww_preset",
                "vr_wlww_defaultWLWW",
                "vr_wlww_other",
                "vr_wlww_fullDynamic",
                "vr_group_wlww",
                "tools_roi.length",
                "tools_roi.rect",
                "tools_roi.oval",
                "tools_roi.poly_closed",
                "tools_roi.poly_open",
                "tools_roi.angle",
                "annotation.arrow",
                "annotation.pencil"
        };
        for (String key : keys) {
            String jaVal = ja.getProperty(key);
            String enVal = en.getProperty(key);
            assertNotNull(jaVal, "Missing JA key: " + key);
            assertNotNull(enVal, "Missing EN key: " + key);
            assertFalse(jaVal.trim().isEmpty(), "Blank JA key: " + key);
            assertFalse(enVal.trim().isEmpty(), "Blank EN key: " + key);
        }
        assertNotEquals(en.getProperty("wlww_default"), ja.getProperty("wlww_default"));
        assertNotEquals(en.getProperty("wlww_other"), ja.getProperty("wlww_other"));
    }
}
