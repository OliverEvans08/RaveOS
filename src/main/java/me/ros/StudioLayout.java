package me.ros;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.util.Locale;

import static me.ros.Ui.*;

/**
 * Production-focused studio layout.
 *
 * Reuses the original Studio controls and action listeners.
 * Existing project files, transport, sequencer gestures,
 * instrument editing and undo history remain compatible.
 */
final class StudioLayout {

    private static final int HEADER = 38;
    private static final int TRACK = 50;
    private static final int SIDEBAR = 330;

    private static final Color HEADER_BG =
    new Color(0x222530);

    private StudioLayout() {}

    // =========================================================
    // INSTALL STUDIO WORKSPACE
    // =========================================================

    static void install(Studio studio) {

        if (Boolean.TRUE.equals(
            studio.getClientProperty("productionLayout")
            )) {

            return;
        }

        BorderLayout root =
        (BorderLayout) studio.getLayout();

        JPanel oldHeader =
        (JPanel) root.getLayoutComponent(
            BorderLayout.NORTH
        );

        JPanel sequence =
        (JPanel) root.getLayoutComponent(
            BorderLayout.CENTER
        );

        JPanel oldFooter =
        (JPanel) root.getLayoutComponent(
            BorderLayout.SOUTH
        );

        BorderLayout seqLayout =
        (BorderLayout) sequence.getLayout();

        JScrollPane timeline =
        (JScrollPane) seqLayout.getLayoutComponent(
            BorderLayout.CENTER
        );

        JPanel sidebar =
        (JPanel) seqLayout.getLayoutComponent(
            BorderLayout.WEST
        );

        Component[] rows =
        oldHeader.getComponents();

        if (rows.length != 7) {

            throw new IllegalStateException(
                "Unexpected Studio header layout."
            );
        }

        Component[] p = children(rows[0]);

        Component[] transport = children(rows[1]);

        Component[] pos = children(rows[2]);

        Component[] settings = children(rows[3]);

        Component[] length = children(rows[4]);

        Component[] master = children(rows[5]);

        Component[] edit = children(rows[6]);

        studio.removeAll();

        studio.putClientProperty(
            "productionLayout",
            true
        );

        studio.setBorder(
            new EmptyBorder(8, 10, 8, 10)
        );

        root.setVgap(6);

        // =====================================================
        // PROJECT AND TRANSPORT TOOLBARS
        // =====================================================

        JLabel title = (JLabel) p[2];

        String full = title.getText();

        title.setToolTipText(full);

        if (full.length() > 26) {

            title.setText(
                full.substring(0, 25) + "…"
            );
        }((JLabel) p[1]).setText(
            "RaveOS / Studio"
        );

        title.setFont(
            new Font(
            "SansSerif",
            Font.BOLD,
            16
            )
        );

        JPanel top = stack();

        // -----------------------------------------------------
        // Project actions
        // -----------------------------------------------------

        top.add(
            wrap(
            p[0],
            p[1],
            title,

            p[3],
            p[4],
            p[5],
            p[6],

            transport[2]
            )
        );

        // -----------------------------------------------------
        // Always-visible transport and output monitoring
        // -----------------------------------------------------

        ((JSlider) pos[2]).setPreferredSize(
            new Dimension(160, 26)
        );

        ((JSlider) master[2]).setPreferredSize(
            new Dimension(95, 26)
        );

        top.add(
            wrap(
            transport[0],

            transport[1],

            pos[0],

            pair(
            settings[2],
            settings[3]
            ),

            pair(
            settings[4],
            settings[5]
            ),

            pair(
            pos[2],
            pos[3]
            ),

            pair(
            master[1],

            valueSlider(
            (JSlider) master[2],
            false
            )
            ),

            new OutputMeter()
            )
        );

        // -----------------------------------------------------
        // Arrangement editing toolbar
        // -----------------------------------------------------

        JButton song = button(
            "Song / generator ▸",
            () -> {});

        JButton mix = button(
            "Master FX ▸",
            () -> {});

        top.add(
            wrap(
            pair(
            edit[0],
            edit[1],
            edit[2]
            ),

            edit[3],

            edit[4],

            edit[5],

            edit[6],

            button("Import instrument sample", studio::importInstrumentSample),

            primary("Import for remix", studio::importAudioTrack),

            studio.audioTimelineButton(),

            song,

            mix
            )
        );

        // =====================================================
        // COLLAPSIBLE SECONDARY CONTROLS
        // =====================================================

        JPanel advanced = stack();

        JPanel songPanel = wrap(

            pair(
            settings[0],
            settings[1]
            ),

            pair(
            settings[6],
            settings[7]
            ),

            pair(
            length[0],
            length[1],
            length[2],
            length[3]
            ),

            length[4],

            length[5],

            length[6]
        );

        JPanel mixPanel = wrap(

            pair(
            master[3],

            valueSlider(
            (JSlider) master[4],
            false
            )
            ),

            pair(
            master[5],

            valueSlider(
            (JSlider) master[6],
            false
            )
            ),

            pair(
            master[7],

            valueSlider(
            (JSlider) master[8],
            false
            )
            ),

            pair(
            master[9],

            valueSlider(
            (JSlider) master[10],
            false
            )
            )
        );

        songPanel.setVisible(false);

        mixPanel.setVisible(false);

        advanced.add(songPanel);

        advanced.add(mixPanel);

        top.add(advanced);

        song.addActionListener(e -> {

            boolean show = !songPanel.isVisible();

            songPanel.setVisible(show);

            mixPanel.setVisible(false);

            song.setText(
                show

                ? "Song / generator ▾"

                : "Song / generator ▸"
            );

            mix.setText("Master FX ▸");

            studio.revalidate();

            studio.repaint();
            });

        mix.addActionListener(e -> {

            boolean show = !mixPanel.isVisible();

            mixPanel.setVisible(show);

            songPanel.setVisible(false);

            mix.setText(
                show

                ? "Master FX ▾"

                : "Master FX ▸"
            );

            song.setText("Song / generator ▸");

            studio.revalidate();

            studio.repaint();
            });

        studio.add(
            top,
            BorderLayout.NORTH
        );

        // =====================================================
        // ARRANGEMENT WORKSPACE
        // =====================================================

        // The original Studio uses the inner viewport for zoom
        // and horizontal playback-follow calculations.
        //
        // Keep its vertical position at zero and use an outer
        // scrolling viewport for the track list.

        sequence.setBorder(null);

        timeline.setBorder(null);

        timeline.setVerticalScrollBarPolicy(
            ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER
        );

        timeline.setHorizontalScrollBarPolicy(
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        );

        timeline.setWheelScrollingEnabled(false);

        JComponent grid =
        (JComponent) timeline.getViewport().getView();

        TrackViewport tracks =
        new TrackViewport(sequence, grid);

        JScrollPane vertical = new JScrollPane(

            tracks,

            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,

            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        );

        vertical.setBorder(null);

        vertical.setWheelScrollingEnabled(false);

        vertical.getViewport().setBackground(PANEL);

        vertical.getVerticalScrollBar().setUnitIncrement(TRACK);

        // =====================================================
        // FIXED TRACK HEADING
        // =====================================================

        JPanel fixedHeading = new JPanel(null);

        fixedHeading.setBackground(HEADER_BG);

        fixedHeading.setPreferredSize(
            new Dimension(
            SIDEBAR,
            HEADER
            )
        );

        styleSidebar(
            sidebar,
            fixedHeading
        );

        // Studio rebuilds its track controls when tracks are
        // added, removed, restored by undo or otherwise replaced.

        sequence.addContainerListener(
            new ContainerAdapter() {

            @Override
            public void componentAdded(
                ContainerEvent e
            ) {

                if (e.getChild() instanceof JPanel next

                    && seqLayout.getLayoutComponent(
                    BorderLayout.WEST
                    ) == next) {

                    styleSidebar(
                        next,
                        fixedHeading
                    );

                    tracks.revalidate();

                    tracks.repaint();
                }
            }
            });

        // =====================================================
        // PINNED TIMELINE RULER
        // =====================================================

        Ruler ruler = new Ruler(
            timeline,
            grid
        );

        JPanel pinned = new JPanel(
            new BorderLayout()
        );

        pinned.setBackground(HEADER_BG);

        pinned.add(
            fixedHeading,
            BorderLayout.WEST
        );

        pinned.add(
            ruler,
            BorderLayout.CENTER
        );

        // =====================================================
        // PERSISTENT HORIZONTAL SCROLLBAR
        // =====================================================

        JScrollBar h = new JScrollBar(
            JScrollBar.HORIZONTAL
        );

        h.setModel(
            timeline.getHorizontalScrollBar().getModel()
        );

        h.setUnitIncrement(64);

        h.setBlockIncrement(500);

        h.setPreferredSize(
            new Dimension(0, 16)
        );

        JPanel bottom = new JPanel(
            new BorderLayout()
        );

        bottom.setBackground(PANEL);

        JLabel legend = label(
            "ARRANGEMENT  /  16 steps = 1 bar",
            10,
            DIM
        );

        legend.setPreferredSize(
            new Dimension(
            SIDEBAR,
            16
            )
        );

        legend.setBorder(
            new EmptyBorder(0, 8, 0, 0)
        );

        bottom.add(
            legend,
            BorderLayout.WEST
        );

        bottom.add(
            h,
            BorderLayout.CENTER
        );

        // Match the ruler and scrollbar widths when the
        // vertical scrollbar is visible.

        Runnable gutter = () -> {

            int w =
            vertical.getVerticalScrollBar().isVisible()

            ? vertical.getVerticalScrollBar().getWidth()

            : 0;

            pinned.setBorder(
                new EmptyBorder(0, 0, 0, w)
            );

            bottom.setBorder(
                new EmptyBorder(0, 0, 0, w)
            );

            pinned.revalidate();

            bottom.revalidate();

            ruler.repaint();
        };

        vertical.getVerticalScrollBar()
        .addComponentListener(

            new ComponentAdapter() {

            @Override
            public void componentShown(
                ComponentEvent e
            ) {

                gutter.run();
            }

            @Override
            public void componentHidden(
                ComponentEvent e
            ) {

                gutter.run();
            }

            @Override
            public void componentResized(
                ComponentEvent e
            ) {

                gutter.run();
            }
            });

        timeline.getViewport().addChangeListener(
            e -> ruler.repaint()
        );

        // =====================================================
        // ARRANGEMENT SCROLLING
        // =====================================================

        // Alt+wheel scrolls tracks without altering note values.
        // Existing wheel gestures remain unchanged.

        MouseWheelListener[] oldWheel =
        grid.getMouseWheelListeners();

        for (MouseWheelListener listener : oldWheel) {

            grid.removeMouseWheelListener(listener);
        }

        grid.addMouseWheelListener(e -> {

            if (e.isAltDown()) {

                scrollTracks(vertical, e);

                return;
            }

            for (MouseWheelListener listener : oldWheel) {

                listener.mouseWheelMoved(e);
            }
            });

        fixedHeading.addMouseWheelListener(
            e -> scrollTracks(vertical, e)
        );

        tracks.addMouseWheelListener(
            e -> scrollTracks(vertical, e)
        );

        // =====================================================
        // ASSEMBLE WORKSPACE
        // =====================================================

        JPanel workspace = new JPanel(
            new BorderLayout()
        );

        workspace.setBorder(
            BorderFactory.createLineBorder(LINE)
        );

        workspace.add(
            pinned,
            BorderLayout.NORTH
        );

        workspace.add(
            vertical,
            BorderLayout.CENTER
        );

        workspace.add(
            bottom,
            BorderLayout.SOUTH
        );

        studio.add(
            workspace,
            BorderLayout.CENTER
        );

        // =====================================================
        // STATUS AND EDITING HELP
        // =====================================================

        BorderLayout footerLayout =
        (BorderLayout) oldFooter.getLayout();

        JLabel help = (JLabel) children(
            footerLayout.getLayoutComponent(
            BorderLayout.CENTER
            )
        )[0];

        JLabel status = (JLabel) children(
            footerLayout.getLayoutComponent(
            BorderLayout.SOUTH
            )
        )[0];

        help.setText(

            "Click/drag: draw"

            + " · Right-click: pitch"

            + " · Wheel: velocity"

            + " · Shift: gate"

            + " · Left Ctrl: zoom"

            + " · Alt: scroll tracks"
        );

        help.setToolTipText(

            help.getText()

            + " · Space: play/stop"

            + " · Ctrl+S: save"

            + " · Home: rewind"
        );

        help.setFont(
            new Font(
            "SansSerif",
            Font.PLAIN,
            11
            )
        );

        JPanel footer = new JPanel(
            new BorderLayout(0, 2)
        );

        footer.setOpaque(false);

        footer.add(
            status,
            BorderLayout.NORTH
        );

        footer.add(
            help,
            BorderLayout.CENTER
        );

        studio.add(
            footer,
            BorderLayout.SOUTH
        );

        studio.revalidate();
    }

    // =========================================================
    // LAYOUT HELPERS
    // =========================================================

    private static void scrollTracks(
        JScrollPane pane,
        MouseWheelEvent e
    ) {

        JScrollBar bar =
        pane.getVerticalScrollBar();

        bar.setValue(

            bar.getValue()

            + e.getWheelRotation()
            * TRACK * 2
        );

        e.consume();
    }

    private static Component[] children(
        Component c
    ) {

        return ((Container) c).getComponents();
    }

    private static JPanel stack() {

        JPanel p = new JPanel();

        p.setOpaque(false);

        p.setLayout(new StackLayout());

        return p;
    }

    private static JPanel pair(
        Component... cs
    ) {

        JPanel p = new JPanel(
            new FlowLayout(
            FlowLayout.LEFT,
            4,
            0
            )
        );

        p.setOpaque(false);

        for (Component c : cs) {

            p.add(c);
        }

        return p;
    }

    private static JPanel wrap(
        Component... cs
    ) {

        JPanel p = new JPanel(
            new Wrap()
        );

        p.setBackground(PANEL);

        p.setAlignmentX(
            Component.LEFT_ALIGNMENT
        );

        for (Component c : cs) {

            p.add(c);
        }

        return p;
    }

    // =========================================================
    // NUMERIC MIXER CONTROLS
    // =========================================================

    private static String number(
        JSlider s,
        boolean pan
    ) {

        int n = s.getValue();

        return pan

        ? (
            n == 0

            ? "C"

            : (n < 0 ? "L " : "R ")
            + Math.abs(n)
        )

        : n + "%";
    }

    private static JPanel valueSlider(
        JSlider slider,
        boolean pan
    ) {

        JPanel p = new JPanel(
            new BorderLayout(0, 0)
        );

        p.setOpaque(false);

        JLabel value = label(
            number(slider, pan),
            10,
            DIM
        );

        value.setHorizontalAlignment(
            SwingConstants.CENTER
        );

        value.setPreferredSize(
            new Dimension(36, 12)
        );

        slider.addChangeListener(

            e -> value.setText(
            number(slider, pan)
            )
        );

        p.add(
            slider,
            BorderLayout.CENTER
        );

        p.add(
            value,
            BorderLayout.SOUTH
        );

        return p;
    }

    // =========================================================
    // TRACK MIXER SIDEBAR
    // =========================================================

    private static void styleSidebar(
        JPanel sidebar,
        JPanel fixed
    ) {

        Component[] rows =
        sidebar.getComponents();

        if (rows.length == 0) {

            return;
        }

        JPanel heading =
        (JPanel) rows[0];

        Component[] h =
        heading.getComponents();

        // Move the existing Add track button into the
        // permanently visible track heading.

        if (h.length == 5) {

            fixed.removeAll();

            Component add = h[4];

            fixed.add(add);

            add.setBounds(
                5,
                4,
                132,
                30
            );

            String[] labels = {
                "M",
                "LEVEL",
                "PAN"
            };

            int[] x = {
                142,
                166,
                248
            };

            int[] w = {
                24,
                80,
                78
            };

            for (int i = 0; i < labels.length; i++) {

                JLabel l = label(
                    labels[i],
                    10,
                    DIM
                );

                l.setHorizontalAlignment(
                    SwingConstants.CENTER
                );

                fixed.add(l);

                l.setBounds(
                    x[i],
                    0,
                    w[i],
                    HEADER
                );
            }

            fixed.revalidate();

            fixed.repaint();
        }

        // Apply consistent mixer columns to every track.

        for (int i = 1; i < rows.length; i++) {

            JPanel track =
            (JPanel) rows[i];

            Component[] c =
            track.getComponents();

            if (c.length != 5

                || !(c[3] instanceof JSlider)

                || !(c[4] instanceof JSlider)) {

                continue;
            }

            track.removeAll();

            track.setLayout(null);

            // -------------------------------------------------
            // Instrument name and settings
            // -------------------------------------------------

            JButton name = (JButton) c[0];

            name.setToolTipText(

                name.getText()

                + " · instrument settings"
            );

            name.setBorder(
                new EmptyBorder(4, 5, 4, 5)
            );

            track.add(name);

            name.setBounds(
                4,
                9,
                110,
                32
            );

            // -------------------------------------------------
            // Remove track
            // -------------------------------------------------

            track.add(c[1]);

            c[1].setBounds(
                116,
                9,
                24,
                32
            );

            // -------------------------------------------------
            // Mute
            // -------------------------------------------------

            JCheckBox mute =
            (JCheckBox) c[2];

            mute.setHorizontalAlignment(
                SwingConstants.CENTER
            );

            track.add(mute);

            mute.setBounds(
                142,
                9,
                24,
                32
            );

            // -------------------------------------------------
            // Level and stereo pan
            // -------------------------------------------------

            JPanel level = valueSlider(
                (JSlider) c[3],
                false
            );

            JPanel pan = valueSlider(
                (JSlider) c[4],
                true
            );

            track.add(level);

            level.setBounds(
                166,
                4,
                80,
                42
            );

            track.add(pan);

            pan.setBounds(
                248,
                4,
                78,
                42
            );
        }
    }

    // =========================================================
    // SCROLLABLE TRACK WORKSPACE
    // =========================================================

    private static final class TrackViewport

    extends JPanel

    implements Scrollable {

        final JPanel sequence;

        final JComponent grid;

        TrackViewport(
            JPanel sequence,
            JComponent grid
        ) {

            super(null);

            this.sequence = sequence;

            this.grid = grid;

            setBackground(PANEL);

            add(sequence);
        }

        @Override
        public Dimension getPreferredSize() {

            return new Dimension(

                640,

                Math.max(
                0,

                grid.getPreferredSize().height
                - HEADER
                )
            );
        }

        @Override
        public void doLayout() {

            // Clip out the original ruler row; it is painted
            // separately in the fixed header above this viewport.

            sequence.setBounds(

                0,

                -HEADER,

                getWidth(),

                Math.max(

                getHeight() + HEADER,

                grid.getPreferredSize().height
                )
            );
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {

            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(

            Rectangle r,

            int axis,

            int direction
        ) {

            return TRACK;
        }

        @Override
        public int getScrollableBlockIncrement(

            Rectangle r,

            int axis,

            int direction
        ) {

            return Math.max(

                TRACK,

                r.height - TRACK
            );
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {

            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {

            return getParent() instanceof JViewport v

            && v.getExtentSize().height

            >= getPreferredSize().height;
        }
    }

    // =========================================================
    // PINNED, INTERACTIVE TIMELINE RULER
    // =========================================================

    private static final class Ruler extends JComponent {

        final JScrollPane timeline;

        final JComponent grid;

        final Timer timer =
        new Timer(40, e -> repaint());

        Ruler(
            JScrollPane timeline,
            JComponent grid
        ) {

            this.timeline = timeline;

            this.grid = grid;

            setPreferredSize(
                new Dimension(
                80,
                HEADER
                )
            );

            setToolTipText(
                "Click or drag to seek"
            );

            MouseAdapter mouse = new MouseAdapter() {

                @Override
                public void mousePressed(MouseEvent e) {

                    forward(e);
                }

                @Override
                public void mouseReleased(MouseEvent e) {

                    forward(e);
                }

                @Override
                public void mouseDragged(MouseEvent e) {

                    forward(e);
                }
            };

            addMouseListener(mouse);

            addMouseMotionListener(mouse);
        }

        // Preserve the original ruler's seek and drag behavior
        // by forwarding input in the original grid coordinates.

        void forward(MouseEvent e) {

            int x = e.getX()

            + timeline.getViewport()
            .getViewPosition().x;

            int y = Math.max(

                0,

                Math.min(
                HEADER - 1,
                e.getY()
                )
            );

            grid.dispatchEvent(

                new MouseEvent(

                grid,

                e.getID(),

                e.getWhen(),

                e.getModifiersEx(),

                x,

                y,

                e.getClickCount(),

                e.isPopupTrigger(),

                e.getButton()
                )
            );

            repaint();
        }

        @Override
        public void addNotify() {

            super.addNotify();

            timer.start();
        }

        @Override
        public void removeNotify() {

            timer.stop();

            super.removeNotify();
        }

        @Override
        protected void paintComponent(Graphics g) {

            g.setColor(HEADER_BG);

            g.fillRect(
                0,
                0,
                getWidth(),
                getHeight()
            );

            Graphics copy = g.create();

            try {

                copy.translate(

                    -timeline.getViewport()
                    .getViewPosition().x,

                    0
                );

                grid.paint(copy);
            } finally {

                copy.dispose();
            }
        }
    }

    // =========================================================
    // MASTER OUTPUT METER
    // =========================================================

    private static final class OutputMeter

    extends JComponent {

        final Timer timer =
        new Timer(40, e -> repaint());

        OutputMeter() {

            setPreferredSize(
                new Dimension(
                174,
                38
                )
            );

            setToolTipText(

                "Post-master sample peak and RMS, dBFS; "

                + "GR is limiter gain reduction. "

                + "Not LUFS or true peak."
            );
        }

        @Override
        public void addNotify() {

            super.addNotify();

            timer.start();
        }

        @Override
        public void removeNotify() {

            timer.stop();

            super.removeNotify();
        }

        static double db(double v) {

            return 20 * Math.log10(
                Math.max(1e-9, v)
            );
        }

        static int length(
            double db,
            int width
        ) {

            return (int) Math.round(

                width

                * Math.max(

                0,

                Math.min(
                1,

                (db + 60) / 60
                )
                )
            );
        }

        @Override
        protected void paintComponent(Graphics g) {

            Audio.Meter m = Audio.meter();

            int w = getWidth() - 8;

            double peak = db(m.peak());

            double rms = db(m.rms());

            g.setFont(
                new Font(
                "Monospaced",
                Font.PLAIN,
                10
                )
            );

            g.setColor(TEXT);

            g.drawString(

                String.format(

                Locale.ROOT,

                "PEAK %s  GR %.1f",

                peak < -60

                ? "−∞"

                : String.format(
                Locale.ROOT,
                "%.1f",
                peak
                ),

                m.reduction()
                ),

                4,

                11
            );

            // Meter backgrounds.

            g.setColor(LINE);

            g.fillRect(
                4,
                15,
                w,
                8
            );

            g.fillRect(
                4,
                26,
                w,
                5
            );

            // Peak meter. Amber indicates proximity to ceiling.

            g.setColor(

                peak > -3

                ? new Color(0xffb85d)

                : LIME
            );

            g.fillRect(
                4,
                15,
                length(peak, w),
                8
            );

            // RMS meter.

            g.setColor(
                new Color(0x73c9ff)
            );

            g.fillRect(
                4,
                26,
                length(rms, w),
                5
            );
        }
    }

    // =========================================================
    // DYNAMIC VERTICAL STACK
    // =========================================================

    /**
     * Recalculates the preferred toolbar height instead of
     * retaining a stale height after the window is resized.
     */
    private static final class StackLayout

    implements LayoutManager {

        @Override
        public void addLayoutComponent(
            String name,
            Component c
        ) {}

        @Override
        public void removeLayoutComponent(
            Component c
        ) {}

        @Override
        public Dimension preferredLayoutSize(
            Container p
        ) {

            int w = 0;
            int h = 0;

            for (Component c : p.getComponents()) {

                if (c.isVisible()) {

                    Dimension d =
                    c.getPreferredSize();

                    w = Math.max(
                        w,
                        d.width
                    );

                    h += d.height;
                }
            }

            return new Dimension(w, h);
        }

        @Override
        public Dimension minimumLayoutSize(
            Container p
        ) {

            return preferredLayoutSize(p);
        }

        @Override
        public void layoutContainer(
            Container p
        ) {

            int y = 0;

            for (Component c : p.getComponents()) {

                if (c.isVisible()) {

                    int h =
                    c.getPreferredSize().height;

                    c.setBounds(
                        0,
                        y,
                        p.getWidth(),
                        h
                    );

                    y += h;
                }
            }
        }
    }

    // =========================================================
    // RESPONSIVE WRAPPING TOOLBAR
    // =========================================================

    /**
     * Wrap entire control groups rather than separating labels
     * from their controls or clipping them at the window edge.
     */
    private static final class Wrap

    implements LayoutManager {

        final int gap = 5;

        final int pad = 4;

        @Override
        public void addLayoutComponent(
            String name,
            Component c
        ) {}

        @Override
        public void removeLayoutComponent(
            Component c
        ) {}

        private int width(Container p) {

            for (Container q = p;

                q != null;

                q = q.getParent()) {

                if (q instanceof Studio
                    && q.getWidth() > 0) {

                    return Math.max(

                        240,

                        q.getWidth()

                        - q.getInsets().left

                        - q.getInsets().right
                    );
                }
            }

            return 950;
        }

        private Dimension arrange(
            Container p,
            int width,
            boolean apply
        ) {

            int x = pad;

            int y = pad;

            int line = 0;

            int used = 0;

            for (Component c : p.getComponents()) {

                if (!c.isVisible()) {

                    continue;
                }

                Dimension d =
                c.getPreferredSize();

                if (x > pad

                    && x + d.width + pad > width) {

                    y += line + gap;

                    x = pad;

                    line = 0;
                }

                if (apply) {

                    c.setBounds(

                        x,

                        y,

                        d.width,

                        d.height
                    );
                }

                x += d.width + gap;

                line = Math.max(
                    line,
                    d.height
                );

                used = Math.max(
                    used,
                    x
                );
            }

            return new Dimension(

                Math.min(
                width,
                used + pad
                ),

                y + line + pad
            );
        }

        @Override
        public Dimension preferredLayoutSize(
            Container p
        ) {

            return arrange(
                p,
                width(p),
                false
            );
        }

        @Override
        public Dimension minimumLayoutSize(
            Container p
        ) {

            return preferredLayoutSize(p);
        }

        @Override
        public void layoutContainer(
            Container p
        ) {

            arrange(
                p,
                p.getWidth(),
                true
            );
        }
    }
}
