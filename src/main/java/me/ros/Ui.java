package me.ros;

import com.formdev.flatlaf.FlatDarkLaf;
import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.util.Objects;

public class Ui {
    static final Color BG = new Color(0x0D1016);
    static final Color PANEL = new Color(0x171C25);
    static final Color LINE = new Color(0x303846);
    static final Color TEXT = new Color(0xEFF4FC);
    static final Color DIM = new Color(0xA0AFC3);
    static final Color LIME = new Color(0x60EFCA);
    static final Color INPUT = new Color(0x10141C);
    static final Color SELECTION = new Color(0x1D403F);
    static final Color[] COLORS = {
        LIME, new Color(0xFF897D), new Color(0xFFCA76),
        new Color(0xBCA1FF), new Color(0x69BFFF), new Color(0xF094CA)
    };

    interface Action {
        void run() throws Exception;
    }

    static void theme() {
        FlatDarkLaf.setup();
        var d = UIManager.getDefaults();
        d.put("defaultFont", new javax.swing.plaf.FontUIResource(font(Font.PLAIN, 13)));
        for (String type : "Panel MenuBar Menu MenuItem PopupMenu OptionPane ScrollPane Viewport Table List Tree TabbedPane ToolTip CheckBox RadioButton SplitPane Slider".split(" "))
        d.put(type + ".background", PANEL);
        for (String type : "Label Menu MenuItem Button ToggleButton OptionPane Table TableHeader List Tree TabbedPane ToolTip CheckBox RadioButton".split(" "))
        d.put(type + ".foreground", TEXT);
        for (String type : "TextField FormattedTextField TextArea TextPane EditorPane Spinner ComboBox PasswordField".split(" ")) {
            d.put(type + ".background", INPUT);
            d.put(type + ".foreground", TEXT);
            d.put(type + ".caretForeground", LIME);
        }
        for (String type : "TextField FormattedTextField TextArea TextPane EditorPane ComboBox Table List Tree Menu MenuItem PasswordField".split(" ")) {
            d.put(type + ".selectionBackground", SELECTION);
            d.put(type + ".selectionForeground", TEXT);
        }
        for (String key : ("Component.focusedBorderColor Component.accentColor Component.linkColor " +
            "Button.focusedBorderColor Slider.trackValueColor Slider.thumbColor Slider.focusedColor " +
            "ProgressBar.foreground TabbedPane.underlineColor CheckBox.icon.selectedBackground " +
            "CheckBox.icon.selectedBorderColor ToggleButton.selectedBackground").split(" "))
        d.put(key, LIME);
        d.put("Component.focusColor", new Color(0x338F80));
        d.put("Component.borderColor", LINE);
        d.put("Component.focusWidth", 1);
        d.put("Component.arc", 10);
        d.put("Button.arc", 10);
        d.put("Button.background", LINE);
        d.put("Button.borderColor", LINE);
        d.put("Button.hoverBackground", new Color(0x414D60));
        d.put("Button.minimumWidth", 0);
        d.put("Button.margin", new Insets(5, 10, 5, 10));
        d.put("ToggleButton.background", LINE);
        d.put("ToggleButton.selectedForeground", BG);
        d.put("CheckBox.icon.checkmarkColor", BG);
        d.put("Slider.trackColor", new Color(0x394456));
        d.put("Slider.thumbSize", new Dimension(12, 12));
        d.put("Slider.trackWidth", 4);
        d.put("Spinner.buttonBackground", INPUT);
        d.put("ComboBox.buttonBackground", INPUT);
        d.put("ComboBox.buttonEditableBackground", INPUT);
        d.put("Table.gridColor", LINE);
        d.put("TableHeader.background", INPUT);
        d.put("TableHeader.separatorColor", INPUT);
        d.put("TabbedPane.selectedBackground", LINE);
        d.put("TabbedPane.tabHeight", 36);
        d.put("ScrollBar.width", 12);
        d.put("ScrollBar.thumbArc", 12);
        d.put("ScrollBar.thumbInsets", new Insets(2, 2, 2, 2));
        d.put("ScrollBar.track", INPUT);
        d.put("ScrollBar.thumb", new Color(0x475368));
        d.put("Separator.foreground", LINE);
        d.put("ToolTip.border", new CompoundBorder(new LineBorder(LINE), new EmptyBorder(6, 9, 6, 9)));
    }

    private static final String FAMILY = java.util.Arrays.stream(
        GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames())
    .filter("Segoe UI"::equals).findFirst().orElse(Font.SANS_SERIF);

    static Font font(int style, int size) {
        return new Font(FAMILY, style, size);
    }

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

    static JLabel label(
        String text,
        int size,
        Color color
    ) {
        JLabel label = new JLabel(text);

        label.setFont(font(size < 15 && color.equals(DIM) ? Font.PLAIN : Font.BOLD, size));

        label.setForeground(color);

        return label;
    }

    static JButton button(
        String title,
        Action action
    ) {
        JButton b = new JButton(title);

        b.setFont(font(Font.BOLD, 12));
        b.setIcon(StudioArt.action(title));
        b.setIconTextGap(6);
        b.putClientProperty("FlatLaf.style", "borderWidth: 0; focusWidth: 1");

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
        b.putClientProperty("FlatLaf.style",
            "borderWidth: 0; focusWidth: 1; hoverBackground: #89F6D8; pressedBackground: #3CC5AC");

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
