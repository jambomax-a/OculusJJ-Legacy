package com.oculus.jj.ui;

import javax.swing.*;
import java.awt.*;
import com.oculus.jj.model.DicomPix;
import com.oculus.jj.utils.UIStyle;
import com.oculus.jj.utils.LanguageManager;
import java.awt.event.*;
import java.util.List;

/**
 * ToolbarPanel - ツールバーウィンドウ（JToolBar方式）
 * HOROS-20240407準拠: ToolbarPanel.h, ToolbarPanel.m
 * JToolBar方式で横スクロール可能。高さはFIXED_HEIGHT=40に小さくしてオーバーレイ回避。
 */
public class ToolbarPanel extends JFrame {

    private static final int FIXED_HEIGHT = 90; // ツールバー高さ（Math.maxで最小値確保）
    private static final int HIDDEN_HEIGHT = 15;
    private ViewerController viewer;

    public ViewerController getViewer() {
        return viewer;
    }
    private JToolBar toolbar;
    private JComboBox<WLWWPresetItem> wlwwCombo;
    private boolean updatingWLWWCombo = false;

    static final class WLWWPresetItem {
        final String id;
        final String label;
        final Float wl;
        final Float ww;

        WLWWPresetItem(String id, String label, Float wl, Float ww) {
            this.id = id;
            this.label = label;
            this.wl = wl;
            this.ww = ww;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public ToolbarPanel(ViewerController viewer) {
        super("Toolbar");
        this.viewer = viewer;
        setAlwaysOnTop(false);
        initializeUI();
        applicationDidChangeScreenParameters();
        setFocusableWindowState(false);
        setResizable(false);
        addWindowListener(new WindowAdapter() {
            @Override public void windowActivated(WindowEvent e) { windowDidBecomeMain(); }
        });
    }

    private JButton createToolButton(String labelKey, String tooltipKey, Runnable action) {
        JButton btn = new JButton(LanguageManager.get(labelKey));
        if (tooltipKey != null && !tooltipKey.isEmpty()) {
            btn.setToolTipText(LanguageManager.get(tooltipKey));
        }
        btn.setFont(UIStyle.MAIN_FONT);
        btn.addActionListener(e -> action.run());
        return btn;
    }

    private void initializeUI() {
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        getContentPane().setBackground(UIStyle.BACKGROUND_COLOR);
        setUndecorated(true);
        setLayout(new BorderLayout());

        // ===== Menu bar =====
        BrowserController browser = BrowserController.currentBrowser();
        if (browser != null && browser.getJMenuBar() != null) {
            JMenuBar menuBar = ViewerController.replicateMenuBar(browser.getJMenuBar(), viewer);
            menuBar.setOpaque(true);
            menuBar.setBackground(new Color(240, 240, 240));
            menuBar.setForeground(Color.BLACK);
            menuBar.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, Color.LIGHT_GRAY),
                    BorderFactory.createEmptyBorder(2, 0, 2, 0)));
            JPanel menuWrapper = new JPanel(new BorderLayout());
            menuWrapper.add(menuBar, BorderLayout.CENTER);
            add(menuWrapper, BorderLayout.NORTH);
        }


        // ===== Tool bar (横スクロール可能JToolBar) =====
        toolbar = new JToolBar();
        JScrollPane scrollPane = new JScrollPane(toolbar);
        scrollPane.setHorizontalScrollBarPolicy(javax.swing.JScrollPane.HORIZONTAL_SCROLLBAR_ALWAYS);
        scrollPane.setVerticalScrollBarPolicy(javax.swing.JScrollPane.VERTICAL_SCROLLBAR_NEVER);
        scrollPane.setBorder(null);
        scrollPane.getViewport().setBackground(new java.awt.Color(240, 240, 240));
        scrollPane.getHorizontalScrollBar().setUnitIncrement(16);
        toolbar.setBackground(java.awt.Color.GRAY);
        toolbar.setBackground(java.awt.Color.GRAY);


        toolbar.setFloatable(false);
        toolbar.setBackground(UIStyle.BACKGROUND_COLOR);
        toolbar.setBackground(new java.awt.Color(240, 240, 240));


        // Navigation tools (select/curved/wlww/zoom)
        addToolButton(toolbar, "btn_select", "tt.btn_select", () -> DCMView.currentTool = DCMView.ToolMode.tPlain);
        addToolButton(toolbar, "btn_curved", "tt.btn_curved", () -> DCMView.currentTool = DCMView.ToolMode.tCurvedROI);
        addToolButton(toolbar, "btn_wlww", "tt.btn_wlww", () -> DCMView.currentTool = DCMView.ToolMode.tWLWW);
        addWLWWPresetCombo(toolbar);
        addToolButton(toolbar, "btn_zoom", "tt.btn_zoom", () -> DCMView.currentTool = DCMView.ToolMode.tZoom);

        toolbar.addSeparator();

        // Measurement & ROI tools (open polygon: tOpenPolygon → tOPolygon 修正)
        addToolButton(toolbar, "tools_roi.length", "tt.tools_roi.length", () -> DCMView.currentTool = DCMView.ToolMode.tMesure);
        addToolButton(toolbar, "tools_roi.rect", "tt.tools_roi.rect", () -> DCMView.currentTool = DCMView.ToolMode.tOval);
        addToolButton(toolbar, "tools_roi.oval", "tt.tools_roi.oval", () -> DCMView.currentTool = DCMView.ToolMode.tOval);
        addToolButton(toolbar, "tools_roi.poly_closed", "tt.tools_roi.poly_closed", () -> DCMView.currentTool = DCMView.ToolMode.tCPolygon);
        // typo修正: tOpenPolygon → tOPolygon
        addToolButton(toolbar, "tools_roi.poly_open", "tt.tools_roi.poly_open", () -> DCMView.currentTool = DCMView.ToolMode.tOPolygon);

        toolbar.addSeparator();

        // Annotation tools (angle/arrow/pencil)
        addToolButton(toolbar, "tools_roi.angle", "tt.tools_roi.angle", () -> DCMView.currentTool = DCMView.ToolMode.tAngle);
        addToolButton(toolbar, "annotation.arrow", "tt.annotation.arrow", () -> DCMView.currentTool = DCMView.ToolMode.tArrow);
        addToolButton(toolbar, "annotation.pencil", "tt.annotation.pencil", () -> DCMView.currentTool = DCMView.ToolMode.tPencil);

        toolbar.addSeparator();

        // Point/Text + Special (axis/dangle/perp)
        addToolButton(toolbar, "btn_point", "tt.btn_point", () -> DCMView.currentTool = DCMView.ToolMode.t2DPoint);
        addToolButton(toolbar, "btn_text", "tt.btn_text", () -> DCMView.currentTool = DCMView.ToolMode.tText);
        addToolButton(toolbar, "btn_axis", "tt.btn_axis", () -> DCMView.currentTool = DCMView.ToolMode.tAxis);
        addToolButton(toolbar, "btn_dangle", "tt.btn_dangle", () -> DCMView.currentTool = DCMView.ToolMode.tDynamicAngle);
        addToolButton(toolbar, "btn_perp", "tt.btn_perp", () -> DCMView.currentTool = DCMView.ToolMode.tPerpendicular);

        toolbar.addSeparator();

        // Veterinary Cardiac Measurements (VHS / VLAS / M-VLAS)
        addToolButton(toolbar, "btn_vhs", "tt.btn_vhs", () -> {
            DCMView.currentTool = DCMView.ToolMode.tVHS;
            if (viewer != null && viewer.getImageView() != null) viewer.getImageView().repaint();
        });
        addToolButton(toolbar, "btn_vlas", "tt.btn_vlas", () -> {
            DCMView.currentTool = DCMView.ToolMode.tVLAS;
            if (viewer != null && viewer.getImageView() != null) viewer.getImageView().repaint();
        });
        addToolButton(toolbar, "btn_mvlas", "tt.btn_mvlas", () -> {
            DCMView.currentTool = DCMView.ToolMode.tMVLAS;
            if (viewer != null && viewer.getImageView() != null) viewer.getImageView().repaint();
        });

        toolbar.addSeparator();

        // CPR / Brush / Repulsor / Sync / MPR / MIP3D / VR3D
        addToolButton(toolbar, "btn_cpr", null, () -> { BrowserController current = BrowserController.currentBrowser(); if (current != null) current.cprViewer(null); });
        addToolButton(toolbar, "btn_brush", null, () -> { DCMView.currentTool = DCMView.ToolMode.tBrush; Window owner = SwingUtilities.getWindowAncestor(ToolbarPanel.this); BrushPaletteDialog.showPalette(owner instanceof Frame ? (Frame) owner : null); });
        addToolButton(toolbar, "btn_repulse", null, () -> DCMView.currentTool = DCMView.ToolMode.tRepulsor);

        JCheckBox syncCheck = new JCheckBox(LanguageManager.get("btn_sync"));
        syncCheck.setOpaque(false);
        syncCheck.setForeground(Color.WHITE);
        syncCheck.addActionListener(e -> { DCMView.syncro = syncCheck.isSelected() ? DCMView.syncroABS : DCMView.syncroOFF; });

        addToolButton(toolbar, "btn_mpr", null, () -> { if (viewer != null) MPRController.openMPR(viewer); });
        addToolButton(toolbar, "btn_mip3d", null, () -> { if (viewer != null) Viewer3DController.openMIP(viewer); });
        addToolButton(toolbar, "btn_vr3d", null, () -> { if (viewer != null) Viewer3DController.openVR(viewer); });

        toolbar.addSeparator();


        // Flip / Rotate
        addToolButton(toolbar, "btn_flip_h", null, () -> { DCMView v = viewer != null ? viewer.getImageView() : null; if (v != null) v.toggleXFlipped(); });
        addToolButton(toolbar, "btn_flip_v", null, () -> { DCMView v = viewer != null ? viewer.getImageView() : null; if (v != null) v.toggleYFlipped(); });
        addToolButton(toolbar, "btn_rot_r", null, () -> { DCMView v = viewer != null ? viewer.getImageView() : null; if (v != null) v.rotateRight(); });
        addToolButton(toolbar, "btn_rot_l", null, () -> { DCMView v = viewer != null ? viewer.getImageView() : null; if (v != null) v.rotateLeft(); });

        toolbar.addSeparator();

        // Panel toggles + Email / Print
        addToolButton(toolbar, "toolbar.annotations", "tt.toolbar.annotations", () -> toggleAnnotationsPanel());
        addToolButton(toolbar, "toolbar.orientation", "tt.toolbar.orientation", () -> toggleOrientationWidget());
        addToolButton(toolbar, "toolbar.navigator", "tt.toolbar.navigator", () -> toggleNavigatorPanel());
        addToolButton(toolbar, "toolbar.fusion", "tt.toolbar.fusion", () -> toggleFusionMode());

        JButton emailBtn = new JButton(LanguageManager.get("toolbar.email"));
        emailBtn.setFont(UIStyle.MAIN_FONT);
        if (!LanguageManager.get("toolbar.email").equals("toolbar.email")) { emailBtn.setToolTipText(LanguageManager.get("toolbar.email")); } else { emailBtn.setToolTipText("Email"); }
        emailBtn.addActionListener(e -> sendMailAction());
        toolbar.add(emailBtn);

        JButton printBtn = new JButton(LanguageManager.get("toolbar.print"));
        printBtn.setFont(UIStyle.MAIN_FONT);
        if (!LanguageManager.get("toolbar.print").equals("toolbar.print")) { printBtn.setToolTipText(LanguageManager.get("toolbar.print")); } else { printBtn.setToolTipText("Print"); }
        printBtn.addActionListener(e -> printDICOMAction());
        toolbar.add(printBtn);

        add(scrollPane, BorderLayout.CENTER);
    } // close initializeUI()

    private void addToolButton(JToolBar bar, String labelKey, String tooltipKey, Runnable action) {
        JButton btn = createToolButton(labelKey, tooltipKey, action);
        bar.add(btn);
    }

    private void addWLWWPresetCombo(JToolBar bar) {
        WLWWPresetItem[] items = new WLWWPresetItem[] {
                new WLWWPresetItem("default", LanguageManager.get("wlww_default", "Default WL & WW"), null, null),
                new WLWWPresetItem("full_dynamic", LanguageManager.get("wlww_full_dynamic", "Full dynamic"), null, null),
                new WLWWPresetItem("other", LanguageManager.get("wlww_other", "Other"), null, null),
                new WLWWPresetItem("abdomen", LanguageManager.get("wlww_abdomen", "1 - CT - Abdomen"), 60f, 400f),
                new WLWWPresetItem("bone", LanguageManager.get("wlww_bone", "2 - CT - Bone"), 300f, 1500f),
                new WLWWPresetItem("brain", LanguageManager.get("wlww_brain", "3 - CT - Brain"), 40f, 80f),
                new WLWWPresetItem("pulmonary", LanguageManager.get("wlww_pulmonary", "4 - CT - Pulmonary"), -600f, 1500f),
                new WLWWPresetItem("liver", LanguageManager.get("wlww_liver", "5 - CT - Liver"), 40f, 150f),
                new WLWWPresetItem("mediastinum", LanguageManager.get("wlww_mediastinum", "6 - CT - Mediastinum"), 40f, 350f),
                new WLWWPresetItem("soft_tissue", LanguageManager.get("wlww_soft_tissue", "7 - CT - Soft Tissue"), 40f, 400f)
        };
        wlwwCombo = new JComboBox<>(items);
        wlwwCombo.setFont(UIStyle.MAIN_FONT);
        wlwwCombo.setFocusable(false);
        wlwwCombo.setToolTipText(LanguageManager.get("tt.wlww_preset",
                "Select WL/WW Preset (choose Default WL & WW to reset)"));
        wlwwCombo.setPreferredSize(new Dimension(170, 26));
        wlwwCombo.setMaximumSize(new Dimension(190, 28));
        wlwwCombo.setMinimumSize(new Dimension(130, 24));

        wlwwCombo.addActionListener(e -> {
            if (updatingWLWWCombo) {
                return;
            }
            Object selected = wlwwCombo.getSelectedItem();
            if (!(selected instanceof WLWWPresetItem)) {
                return;
            }
            WLWWPresetItem item = (WLWWPresetItem) selected;
            DCMView view = (viewer != null) ? viewer.getImageView() : null;
            if (view == null && BrowserController.currentBrowser() != null) {
                view = BrowserController.currentBrowser().getActiveDCMViewForEdit();
            }
            if (view == null) {
                return;
            }
            if (!view.isKeyView()) {
                view.becomeFirstResponder();
            }
            switch (item.id) {
                case "default":
                    view.resetWLWW();
                    break;
                case "full_dynamic":
                    view.applyFullDynamicWLWW();
                    break;
                case "other":
                    break;
                default:
                    if (item.wl != null && item.ww != null) {
                        view.setWLWW(item.wl, item.ww, true, item.id);
                    }
                    break;
            }
        });

        DCMView initialView = (viewer != null) ? viewer.getImageView() : null;
        if (initialView != null) {
            updateWLWWSelection(initialView.getActiveWLWWPresetId());
        }
        bar.add(wlwwCombo);
    }

    public void updateWLWWSelection(String presetId) {
        if (wlwwCombo == null) {
            return;
        }
        String target = (presetId == null || presetId.trim().isEmpty()) ? "other" : presetId;
        WLWWPresetItem match = null;
        WLWWPresetItem fallback = null;
        ComboBoxModel<WLWWPresetItem> model = wlwwCombo.getModel();
        for (int i = 0; i < model.getSize(); i++) {
            WLWWPresetItem item = model.getElementAt(i);
            if (target.equals(item.id)) {
                match = item;
                break;
            }
            if ("other".equals(item.id)) {
                fallback = item;
            }
        }
        if (match == null) {
            match = fallback;
        }
        if (match == null || match == wlwwCombo.getSelectedItem()) {
            return;
        }
        updatingWLWWCombo = true;
        try {
            wlwwCombo.setSelectedItem(match);
        } finally {
            updatingWLWWCombo = false;
        }
    }

    public int getFixedHeight() { return FIXED_HEIGHT; }
    public static int getHiddenHeight() { return HIDDEN_HEIGHT; }
    public int getExposedHeight() { return FIXED_HEIGHT; }
    public static int exposedHeight() { return FIXED_HEIGHT; }

    @Deprecated
    public JToolBar getToolbar() { return toolbar; } // 後方互換性: nullを返す（旧API）

    public void applicationDidChangeScreenParameters() {
        if (viewer == null || viewer.getGraphicsConfiguration() == null) return;
        GraphicsConfiguration gc = viewer.getGraphicsConfiguration();
        Rectangle screenBounds = gc.getBounds();
        Insets screenInsets = Toolkit.getDefaultToolkit().getScreenInsets(gc);
        int x = screenBounds.x + screenInsets.left;
        int width = screenBounds.width - screenInsets.left - screenInsets.right;
        // FIXED_HEIGHT=40 (JToolBar高さ、横スクロール可能)
        int height = Math.max(FIXED_HEIGHT, toolbar.getPreferredSize().height);
        int y = screenBounds.y + screenInsets.top;
        setBounds(x, y, width, height);
    }

    private void windowDidBecomeMain() {
        if (viewer != null && viewer.isVisible()) {
            viewer.toFront();
            this.toFront();
            viewer.requestFocus();
        } else { setVisible(false); }
    }

    // --- Action handlers (existing logic) ---

    private void toggleAnnotationsPanel() {
        // HOROS-20240407準拠: AnnotationsToolbarItemIdentifier = @"Annotations"
        // (ViewerController.m:182) - 現在ビューのアノテーション(ROI)一覧/統計/削除
        DCMView view = null;
        if (viewer != null && viewer.getImageView() != null) {
            view = viewer.getImageView();
        } else if (BrowserController.currentBrowser() != null) {
            view = BrowserController.currentBrowser().getActiveDCMViewForEdit();
        }
        if (view == null) {
            JOptionPane.showMessageDialog(this,
                    LanguageManager.get("annotations.no_viewer", "No active viewer to show annotations for."),
                    LanguageManager.get("annotations.title", "Annotations"),
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        AnnotationsPanel.toggle(this, view);
    }

    private void toggleOrientationWidget() {
        // HOROS-20240407準拠: threeDPanel: → ThreeDPositionController（シングルトン）
        BrowserController browser = BrowserController.currentBrowser();
        if (browser != null) {
            browser.threeDPanel(this);
        } else {
            JOptionPane.showMessageDialog(this, LanguageManager.get("position3d.no_viewer", "No active viewer."), LanguageManager.get("position3d.title", "3D Position"), JOptionPane.INFORMATION_MESSAGE);
        }
    }

    private void toggleNavigatorPanel() {
        // HOROS-20240407準拠: navigator: → NavigatorWindowController（シングルトン）
        BrowserController browser = BrowserController.currentBrowser();
        if (browser != null) {
            browser.navigator(this);
        } else {
            JOptionPane.showMessageDialog(this, LanguageManager.get("navigator.no_viewer", "No active viewer to navigate."), LanguageManager.get("navigator.title", "Navigator"), JOptionPane.INFORMATION_MESSAGE);
        }
    }

    private void toggleFusionMode() {
        DCMView baseView = null;
        if (viewer != null && viewer.getImageView() != null) {
            baseView = viewer.getImageView();
        } else if (BrowserController.currentBrowser() != null) {
            baseView = BrowserController.currentBrowser().getActiveDCMViewForEdit();
        }
        if (baseView == null) {
            JOptionPane.showMessageDialog(this,
                    LanguageManager.get("toolbar.fusion.no.view", "No active image view"),
                    LanguageManager.get("toolbar.fusion", "Fusion"), JOptionPane.WARNING_MESSAGE);
            return;
        }

        List<DicomPix> list = baseView.getDcmPixList();
        if (list == null || list.size() < 2) {
            JOptionPane.showMessageDialog(this,
                    LanguageManager.get("toolbar.fusion.single.image",
                            "Fusion requires at least two images in this view. Open a second image (e.g. another series or a contrast pair) in the same viewer."),
                    LanguageManager.get("toolbar.fusion", "Fusion"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        // base = current, overlay = the other image
        int cur = baseView.getCurImage();
        int overlayIdx = (cur == 0) ? 1 : 0;
        DicomPix overlay = list.get(overlayIdx);

        JFrame owner = (viewer != null) ? viewer : this;
        FusionControlsPanel.createAndShow(owner, baseView, overlay);
    }

    private void sendMailAction() {
        ViewerController vc = viewer;
        if (vc != null && vc.getImageView() != null) {
            try { java.awt.Desktop.getDesktop().mail(); } catch (java.io.IOException e) {}
        } else if (BrowserController.currentBrowser() != null) {
            BrowserController.currentBrowser().sendMail(null);
        }
    }

    private void printDICOMAction() {
        ViewerController vc = viewer;
        if (vc != null && BrowserController.currentBrowser() != null) {
            BrowserController.currentBrowser().printDICOM(null);
        }
    }

} // close ToolbarPanel class

