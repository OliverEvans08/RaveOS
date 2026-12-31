package me.ros;

import javax.swing.*;
import javax.swing.border.*;
import javax.swing.plaf.ComponentUI;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.FontUIResource;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.plaf.basic.BasicSliderUI;
import javax.swing.plaf.metal.DefaultMetalTheme;
import javax.swing.plaf.metal.MetalLookAndFeel;
import java.awt.*;
import java.util.Objects;

public class Ui {

    // =====================================================
    // APPLICATION COLOUR PALETTE
    // =====================================================

    static final Color BG =
            new Color(0x101116);

    static final Color PANEL =
            new Color(0x1B1D26);

    static final Color LINE =
            new Color(0x313442);

    static final Color TEXT =
            new Color(0xF3F4FA);

    static final Color DIM =
            new Color(0xA7ADBF);

    static final Color LIME =
            new Color(0xC0FA67);

    static final Color[] COLORS = {
            LIME,
            new Color(0xFF946E),
            new Color(0xFFCF71),
            new Color(0x68DFD2),
            new Color(0x9EAAFF),
            new Color(0xE7A0F7)
    };

    private static final Color INPUT =
            new Color(0x222530);

    private static final Color SELECTION =
            new Color(0x394837);

    interface Action {
        void run() throws Exception;
    }

    // =====================================================
    // GLOBAL SWING THEME
    // =====================================================

    static void theme() {
        MetalLookAndFeel.setCurrentTheme(
                new DarkTheme()
        );

        try {
            UIManager.setLookAndFeel(
                    new MetalLookAndFeel()
            );

        } catch (UnsupportedLookAndFeelException ignored) {
        }

        for (String key : new String[]{
                "Panel.background",
                "OptionPane.background",
                "Viewport.background",
                "control",
                "Spinner.background",
                "List.background",
                "Table.background",
                "TableHeader.background",
                "ScrollPane.background",
                "CheckBox.background",
                "RadioButton.background",
                "Slider.background",
                "PopupMenu.background",
                "MenuItem.background",
                "Menu.background",
                "TabbedPane.background"
        }) {

            UIManager.put(key, PANEL);
        }

        for (String key : new String[]{
                "Label.foreground",
                "OptionPane.messageForeground",
                "TextField.foreground",
                "TextField.caretForeground",
                "List.foreground",
                "Table.foreground",
                "ComboBox.foreground",
                "CheckBox.foreground",
                "RadioButton.foreground",
                "TableHeader.foreground",
                "FormattedTextField.foreground",
                "FormattedTextField.caretForeground",
                "MenuItem.foreground",
                "Menu.foreground",
                "TabbedPane.foreground",
                "textText",
                "TextArea.foreground",
                "TextArea.caretForeground",
                "TextPane.foreground",
                "TextPane.caretForeground",
                "EditorPane.foreground",
                "EditorPane.caretForeground"
        }) {

            UIManager.put(key, TEXT);
        }

        for (String key : new String[]{
                "TextField.background",
                "FormattedTextField.background",
                "ComboBox.background",
                "TextArea.background",
                "TextPane.background",
                "EditorPane.background"
        }) {

            UIManager.put(key, INPUT);
        }

        for (String prefix : new String[]{
                "TextField",
                "FormattedTextField",
                "List",
                "Table",
                "ComboBox",
                "MenuItem",
                "Menu",
                "TextArea",
                "TextPane",
                "EditorPane"
        }) {

            UIManager.put(
                    prefix + ".selectionBackground",
                    SELECTION
            );

            UIManager.put(
                    prefix + ".selectionForeground",
                    TEXT
            );
        }

        // Keep tooltip text readable on the dark theme.
        UIManager.put(
                "ToolTip.foreground",
                new ColorUIResource(Color.WHITE)
        );

        UIManager.put(
                "ToolTip.foregroundInactive",
                new ColorUIResource(Color.WHITE)
        );

        UIManager.put("Button.background", LINE);
        UIManager.put("Button.foreground", TEXT);

        UIManager.put("Button.gradient", null);

        UIManager.put(
                "TableHeader.gradient",
                null
        );

        UIManager.put(
                "TextField.border",

                new CompoundBorder(
                        new LineBorder(LINE),

                        new EmptyBorder(
                                6, 8, 6, 8
                        )
                )
        );

        UIManager.put(
                "ScrollPane.border",
                new LineBorder(LINE)
        );

        UIManager.put(
                "ScrollBar.width",
                12
        );

        UIManager.put(
                "ScrollBarUI",
                ScrollSkin.class.getName()
        );

        UIManager.put(
                ScrollSkin.class.getName(),
                ScrollSkin.class
        );

        UIManager.put(
                "SliderUI",
                SliderSkin.class.getName()
        );

        UIManager.put(
                SliderSkin.class.getName(),
                SliderSkin.class
        );
    }

    // =====================================================
    // DARK LOOK AND FEEL
    // =====================================================

    private static final class DarkTheme
            extends DefaultMetalTheme {

        @Override
        public String getName() {
            return "RaveOS Dark";
        }

        @Override
        protected ColorUIResource getPrimary1() {
            return new ColorUIResource(SELECTION);
        }

        @Override
        protected ColorUIResource getPrimary2() {
            return new ColorUIResource(LINE);
        }

        @Override
        protected ColorUIResource getPrimary3() {
            return new ColorUIResource(INPUT);
        }

        @Override
        protected ColorUIResource getSecondary1() {
            return new ColorUIResource(LINE);
        }

        @Override
        protected ColorUIResource getSecondary2() {
            return new ColorUIResource(INPUT);
        }

        @Override
        protected ColorUIResource getSecondary3() {
            return new ColorUIResource(PANEL);
        }

        @Override
        public ColorUIResource getControlTextColor() {
            return new ColorUIResource(TEXT);
        }

        @Override
        public ColorUIResource getSystemTextColor() {
            return new ColorUIResource(TEXT);
        }

        @Override
        public ColorUIResource getUserTextColor() {
            return new ColorUIResource(TEXT);
        }

        @Override
        public ColorUIResource getMenuForeground() {
            return new ColorUIResource(TEXT);
        }

        @Override
        public ColorUIResource getFocusColor() {
            return new ColorUIResource(LIME);
        }

        @Override
        public FontUIResource getControlTextFont() {
            return new FontUIResource(
                    "SansSerif",
                    Font.PLAIN,
                    13
            );
        }

        @Override
        public FontUIResource getSystemTextFont() {
            return getControlTextFont();
        }

        @Override
        public FontUIResource getUserTextFont() {
            return getControlTextFont();
        }

        @Override
        public FontUIResource getMenuTextFont() {
            return getControlTextFont();
        }
    }

    // =====================================================
    // MODERN SCROLLBAR
    // =====================================================

    public static final class ScrollSkin
            extends BasicScrollBarUI {

        public static ComponentUI createUI(
                JComponent c
        ) {
            return new ScrollSkin();
        }

        @Override
        protected JButton createDecreaseButton(
                int orientation
        ) {
            return zeroButton();
        }

        @Override
        protected JButton createIncreaseButton(
                int orientation
        ) {
            return zeroButton();
        }

        private JButton zeroButton() {
            JButton button = new JButton();

            Dimension zero =
                    new Dimension(0, 0);

            button.setPreferredSize(zero);
            button.setMinimumSize(zero);
            button.setMaximumSize(zero);

            button.setFocusable(false);

            return button;
        }

        @Override
        protected void paintTrack(
                Graphics g,
                JComponent c,
                Rectangle r
        ) {
            g.setColor(BG);

            g.fillRect(
                    r.x,
                    r.y,
                    r.width,
                    r.height
            );
        }

        @Override
        protected void paintThumb(
                Graphics g,
                JComponent c,
                Rectangle r
        ) {
            if (!c.isEnabled() || r.isEmpty()) {
                return;
            }

            Graphics2D copy =
                    (Graphics2D) g.create();

            copy.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON
            );

            copy.setColor(
                    isThumbRollover()
                            ? DIM
                            : new Color(0x62697B)
            );

            copy.fillRoundRect(
                    r.x + 2,
                    r.y + 2,
                    Math.max(1, r.width - 4),
                    Math.max(1, r.height - 4),
                    7,
                    7
            );

            copy.dispose();
        }
    }

    // =====================================================
    // MODERN SLIDER
    // =====================================================

    public static final class SliderSkin
            extends BasicSliderUI {

        public SliderSkin(JSlider slider) {
            super(slider);
        }

        public static ComponentUI createUI(
                JComponent c
        ) {
            return new SliderSkin((JSlider) c);
        }

        @Override
        protected Dimension getThumbSize() {
            return new Dimension(13, 13);
        }

        @Override
        public void paintTrack(Graphics g) {
            Graphics2D copy =
                    (Graphics2D) g.create();

            copy.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON
            );

            copy.setColor(LINE);

            if (slider.getOrientation()
                    == JSlider.HORIZONTAL) {

                int y = trackRect.y
                        + (trackRect.height - 4) / 2;

                copy.fillRoundRect(
                        trackRect.x,
                        y,
                        trackRect.width,
                        4,
                        4,
                        4
                );

                int x = thumbRect.x
                        + thumbRect.width / 2;

                copy.setColor(
                        new Color(0x82965D)
                );

                int start = slider.getInverted()
                        ? x
                        : trackRect.x;

                int end = slider.getInverted()
                        ? trackRect.x + trackRect.width
                        : x;

                copy.fillRoundRect(
                        start,
                        y,
                        Math.max(0, end - start),
                        4,
                        4,
                        4
                );

            } else {
                int x = trackRect.x
                        + (trackRect.width - 4) / 2;

                copy.fillRoundRect(
                        x,
                        trackRect.y,
                        4,
                        trackRect.height,
                        4,
                        4
                );

                int y = thumbRect.y
                        + thumbRect.height / 2;

                copy.setColor(
                        new Color(0x82965D)
                );

                int start = slider.getInverted()
                        ? trackRect.y
                        : y;

                int end = slider.getInverted()
                        ? y
                        : trackRect.y
                        + trackRect.height;

                copy.fillRoundRect(
                        x,
                        start,
                        4,
                        Math.max(0, end - start),
                        4,
                        4
                );
            }

            copy.dispose();
        }

        @Override
        public void paintThumb(Graphics g) {
            Graphics2D copy =
                    (Graphics2D) g.create();

            copy.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON
            );

            copy.setColor(
                    slider.isEnabled()
                            ? LIME
                            : DIM
            );

            copy.fillOval(
                    thumbRect.x + 2,
                    thumbRect.y + 2,
                    thumbRect.width - 4,
                    thumbRect.height - 4
            );

            if (slider.hasFocus()) {
                copy.setColor(TEXT);

                copy.drawOval(
                        thumbRect.x,
                        thumbRect.y,
                        thumbRect.width - 1,
                        thumbRect.height - 1
                );
            }

            copy.dispose();
        }

        @Override
        public void paintFocus(Graphics g) {
            // Focus is rendered around the thumb.
        }
    }

    // =====================================================
    // ROUNDED BUTTON
    // =====================================================

    private static final class ButtonSkin
            extends BasicButtonUI {

        @Override
        public void paint(
                Graphics g,
                JComponent c
        ) {
            AbstractButton b =
                    (AbstractButton) c;

            Graphics2D copy =
                    (Graphics2D) g.create();

            copy.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON
            );

            Color background = b.getBackground();

            if (b.getModel().isPressed()
                    && b.getModel().isArmed()) {

                background = background.darker();

            } else if (b.getModel().isRollover()
                    && b.isEnabled()) {

                background = background.brighter();
            }

            if (!b.isEnabled()) {
                background = PANEL;
            }

            copy.setColor(background);

            copy.fillRoundRect(
                    0,
                    0,
                    b.getWidth(),
                    b.getHeight(),
                    9,
                    9
            );

            if (b.hasFocus()) {
                copy.setColor(LIME);

                copy.drawRoundRect(
                        1,
                        1,
                        b.getWidth() - 3,
                        b.getHeight() - 3,
                        8,
                        8
                );
            }

            copy.dispose();

            super.paint(g, c);
        }

        @Override
        protected void paintFocus(
                Graphics g,
                AbstractButton b,
                Rectangle view,
                Rectangle text,
                Rectangle icon
        ) {
            // Focus is rendered by paint().
        }
    }

    // =====================================================
    // DIALOG UTILITIES
    // =====================================================

    static void error(
            Component parent,
            Exception ex
    ) {
        JOptionPane.showMessageDialog(
                parent,

                Objects.toString(
                        ex.getMessage(),
                        ex.toString()
                ),

                "RaveOS",

                JOptionPane.ERROR_MESSAGE
        );
    }

    static void attempt(
            Component parent,
            Action a
    ) {
        try {
            a.run();

        } catch (Exception ex) {
            error(parent, ex);
        }
    }

    static boolean confirm(
            Component p,
            String msg
    ) {
        return JOptionPane.showConfirmDialog(
                p,
                msg,
                "RaveOS",
                JOptionPane.YES_NO_OPTION
        ) == JOptionPane.YES_OPTION;
    }

    // =====================================================
    // SHARED COMPONENT FACTORIES
    // =====================================================

    static JLabel label(
            String text,
            int size,
            Color color
    ) {
        JLabel label = new JLabel(text);

        label.setFont(
                new Font(
                        "SansSerif",
                        Font.BOLD,
                        size
                )
        );

        label.setForeground(color);

        return label;
    }

    static JButton button(
            String title,
            Action action
    ) {
        JButton b = new JButton(title);

        b.setUI(new ButtonSkin());

        b.setContentAreaFilled(false);
        b.setOpaque(false);
        b.setRolloverEnabled(true);

        b.setBackground(LINE);
        b.setForeground(TEXT);

        b.setFont(
                new Font(
                        "SansSerif",
                        Font.BOLD,
                        12
                )
        );

        b.setBorder(
                new EmptyBorder(
                        7, 12, 7, 12
                )
        );

        b.setCursor(
                Cursor.getPredefinedCursor(
                        Cursor.HAND_CURSOR
                )
        );

        b.addActionListener(
                e -> attempt(b, action)
        );

        return b;
    }

    static JButton primary(
            String title,
            Action action
    ) {
        JButton b = button(title, action);

        b.setBackground(LIME);

        b.setForeground(BG);

        return b;
    }

    static JPanel row(
            Component... children
    ) {
        JPanel p = new JPanel(
                new FlowLayout(
                        FlowLayout.LEFT,
                        8,
                        4
                )
        );

        p.setOpaque(false);

        for (Component child : children) {
            p.add(child);
        }

        return p;
    }

    static JPanel block(int pad) {
        JPanel p = new JPanel(
                new BorderLayout(10, 12)
        );

        p.setBorder(
                new EmptyBorder(
                        pad,
                        pad,
                        pad,
                        pad
                )
        );

        return p;
    }

    static JPanel split(
            Component west,
            Component east
    ) {
        JPanel p = block(0);

        p.setOpaque(false);

        p.add(
                west,
                BorderLayout.WEST
        );

        p.add(
                east,
                BorderLayout.EAST
        );

        return p;
    }

    static JSpinner number(
            int n,
            int min,
            int max
    ) {
        JSpinner spin = new JSpinner(
                new SpinnerNumberModel(
                        n,
                        min,
                        max,
                        1
                )
        );

        spin.setEditor(
                new JSpinner.NumberEditor(
                        spin,
                        "0"
                )
        );

        return spin;
    }
}


