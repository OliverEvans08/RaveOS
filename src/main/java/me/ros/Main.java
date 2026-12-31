package me.ros;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;

import static me.ros.Ui.*;

public final class Main extends JFrame {

    Workspace workspace;
    Studio studio;

    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "on");

        SwingUtilities.invokeLater(() -> {
            theme();
            attempt(null, () -> new Main().start());
        });
    }

    private void start() throws Exception {
        setTitle("RaveOS / Algorithmic music studio");

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (studio == null || studio.leave()) {
                    dispose();
                }
            }
        });

        try {
            workspace = new Workspace(Workspace.location());

        } catch (Exception ex) {
            error(this, ex);

            if (!chooseFolder()) {
                dispose();
                return;
            }
        }

        Rectangle bounds = GraphicsEnvironment
                .getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();

        setMinimumSize(new Dimension(
                Math.min(760, bounds.width),
                Math.min(560, bounds.height)
        ));

        setBounds(bounds);

        home();

        setExtendedState(
                getExtendedState() | JFrame.MAXIMIZED_BOTH
        );

        setVisible(true);
    }

    boolean chooseFolder() throws Exception {
        JFileChooser chooser = new JFileChooser(
                workspace == null
                        ? null
                        : workspace.root.toFile()
        );

        chooser.setFileSelectionMode(
                JFileChooser.DIRECTORIES_ONLY
        );

        chooser.setDialogTitle(
                "Select workspace • existing projects stay in their original folder"
        );

        if (chooser.showOpenDialog(this)
                != JFileChooser.APPROVE_OPTION) {
            return false;
        }

        Workspace next = new Workspace(
                chooser.getSelectedFile().toPath()
        );

        Workspace.settings().put(
                "folder",
                next.root.toString()
        );

        Workspace.settings().flush();

        workspace = next;

        return true;
    }

    void display(JPanel panel) {
        if (panel instanceof Studio editor) {
            StudioLayout.install(editor);
        }

        setContentPane(panel);

        revalidate();
        repaint();
    }

    String titleInput(String initial) {
        String name = JOptionPane.showInputDialog(
                this,
                "Project name",
                initial
        );

        return name == null ? null : validateTitle(name);
    }

    private static String validateTitle(String name) {
        name = name.strip();

        if (name.isBlank()
                || name.length() > 80
                || name.codePoints().anyMatch(
                Character::isISOControl
        )) {

            throw new IllegalArgumentException(
                    "Use 1–80 characters without control characters."
            );
        }

        return name;
    }

    private void createProject() throws Exception {
        JTextField nameField = new JTextField("Untitled", 28);

        var templates = ProjectExamples.TEMPLATES;

        ButtonGroup group = new ButtonGroup();

        JRadioButton[] choices =
                new JRadioButton[templates.size()];

        JPanel templateList = new JPanel();

        templateList.setLayout(
                new BoxLayout(templateList, BoxLayout.Y_AXIS)
        );

        templateList.setBackground(PANEL);

        for (int i = 0; i < templates.size(); i++) {
            var template = templates.get(i);

            JRadioButton choice =
                    new JRadioButton(template.title());

            choice.setFont(
                    new Font("SansSerif", Font.BOLD, 14)
            );

            choice.setForeground(TEXT);
            choice.setOpaque(false);

            group.add(choice);
            choices[i] = choice;

            JLabel description = label(
                    template.description(),
                    12,
                    DIM
            );

            description.setBorder(
                    new EmptyBorder(0, 24, 0, 0)
            );

            JPanel item = new JPanel(
                    new BorderLayout(0, 3)
            );

            item.setOpaque(false);

            item.setBorder(
                    new EmptyBorder(7, 8, 7, 8)
            );

            item.add(choice, BorderLayout.NORTH);
            item.add(description, BorderLayout.CENTER);

            item.setAlignmentX(
                    Component.LEFT_ALIGNMENT
            );

            item.setMaximumSize(
                    new Dimension(
                            Integer.MAX_VALUE,
                            item.getPreferredSize().height
                    )
            );

            templateList.add(item);
        }

        choices[0].setSelected(true);

        JScrollPane templateScroll =
                new JScrollPane(templateList);

        templateScroll.setPreferredSize(
                new Dimension(500, 280)
        );

        templateScroll.setBorder(
                BorderFactory.createLineBorder(LINE)
        );

        templateScroll.getVerticalScrollBar()
                .setUnitIncrement(20);

        JPanel namePanel = new JPanel(
                new BorderLayout(0, 6)
        );

        namePanel.add(
                label("PROJECT NAME", 12, LIME),
                BorderLayout.NORTH
        );

        namePanel.add(nameField, BorderLayout.CENTER);

        JPanel templatePanel = new JPanel(
                new BorderLayout(0, 6)
        );

        templatePanel.add(
                label("PROJECT TEMPLATE", 12, LIME),
                BorderLayout.NORTH
        );

        templatePanel.add(
                templateScroll,
                BorderLayout.CENTER
        );

        JPanel panel = new JPanel(
                new BorderLayout(0, 12)
        );

        panel.add(namePanel, BorderLayout.NORTH);
        panel.add(templatePanel, BorderLayout.CENTER);

        while (true) {
            int result = JOptionPane.showOptionDialog(
                    this,
                    panel,
                    "Create new project",
                    JOptionPane.OK_CANCEL_OPTION,
                    JOptionPane.PLAIN_MESSAGE,
                    null,
                    new Object[]{
                            "Create project",
                            "Cancel"
                    },
                    "Create project"
            );

            if (result != 0) {
                return;
            }

            String name;

            try {
                name = validateTitle(nameField.getText());

            } catch (IllegalArgumentException ex) {
                error(this, ex);
                continue;
            }

            for (int i = 0; i < choices.length; i++) {
                if (choices[i].isSelected()) {
                    Song song = templates.get(i).create(name);

                    open(workspace.create(song, null));

                    return;
                }
            }
        }
    }

    // =====================================================
    // OPEN PROJECT
    // =====================================================

    void open(Path dir) throws Exception {
        Studio next = new Studio(
                this,
                dir,
                Workspace.load(dir)
        );

        display(next);

        studio = next;

        installScriptMenu(dir);
    }

    // =====================================================
    // PROMINENT SCRIPT EDITOR BUTTON
    // =====================================================

    private void installScriptMenu(Path dir) {
        JMenuBar bar = new JMenuBar();

        bar.setBackground(PANEL);

        bar.setBorder(
                new EmptyBorder(5, 10, 5, 10)
        );

        JLabel title = label(
                "RAVEOS / STUDIO",
                12,
                DIM
        );

        JButton editorButton = primary(
                "</>  OPEN SCRIPT EDITOR",
                () -> ProjectScripts.show(this, dir)
        );

        editorButton.setToolTipText(
                "Open the sandboxed project code editor "
                        + "(Ctrl/Command + Shift + E)"
        );

        int shortcut = Toolkit.getDefaultToolkit()
                .getMenuShortcutKeyMaskEx()
                | InputEvent.SHIFT_DOWN_MASK;

        JMenu scripts = new JMenu("Scripts");

        JMenuItem editor =
                new JMenuItem("Open script editor...");

        editor.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_E,
                        shortcut
                )
        );

        editor.addActionListener(
                e -> editorButton.doClick()
        );

        scripts.add(editor);

        bar.add(title);
        bar.add(Box.createHorizontalGlue());
        bar.add(scripts);
        bar.add(Box.createHorizontalStrut(12));
        bar.add(editorButton);

        setJMenuBar(bar);

        revalidate();
        repaint();
    }

    // =====================================================
    // PROJECT DASHBOARD
    // =====================================================

    void home() throws Exception {
        var entries = workspace.list();

        studio = null;

        setJMenuBar(null);

        JPanel page = new JPanel(
                new BorderLayout(0, 16)
        );

        page.setBackground(BG);

        page.setBorder(
                new EmptyBorder(20, 24, 16, 24)
        );

        JPanel top = new JPanel(
                new BorderLayout(0, 18)
        );

        top.setOpaque(false);

        top.add(
                split(
                        row(
                                label("RaveOS", 26, LIME),
                                label("/ MUSIC STUDIO", 12, DIM)
                        ),
                        row(
                                button(
                                        "Change workspace",
                                        () -> {
                                            if (chooseFolder()) {
                                                home();
                                            }
                                        }
                                )
                        )
                ),
                BorderLayout.NORTH
        );

        JPanel heading = new JPanel(
                new BorderLayout(0, 4)
        );

        heading.setOpaque(false);

        heading.add(
                label("Projects", 30, TEXT),
                BorderLayout.NORTH
        );

        heading.add(
                label(
                        entries.size()
                                + (entries.size() == 1
                                ? " project"
                                : " projects")
                                + " in this workspace",
                        13,
                        DIM
                ),
                BorderLayout.SOUTH
        );

        top.add(
                split(
                        heading,
                        row(
                                primary(
                                        "+ New project",
                                        this::createProject
                                )
                        )
                ),
                BorderLayout.SOUTH
        );

        page.add(top, BorderLayout.NORTH);

        JPanel center = new JPanel(
                new BorderLayout(0, 10)
        );

        center.setBackground(PANEL);

        center.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(LINE),
                        new EmptyBorder(12, 12, 12, 12)
                )
        );

        if (entries.isEmpty()) {
            JPanel empty = new JPanel(
                    new GridBagLayout()
            );

            empty.setOpaque(false);

            JPanel message = new JPanel();
            message.setOpaque(false);

            message.setLayout(
                    new BoxLayout(
                            message,
                            BoxLayout.Y_AXIS
                    )
            );

            JLabel title = label(
                    "Your studio is ready",
                    24,
                    TEXT
            );

            JLabel subtitle = label(
                    "Start from scratch or choose a built-in project template.",
                    14,
                    DIM
            );

            JButton create = primary(
                    "Create your first project",
                    this::createProject
            );

            title.setAlignmentX(
                    Component.CENTER_ALIGNMENT
            );

            subtitle.setAlignmentX(
                    Component.CENTER_ALIGNMENT
            );

            create.setAlignmentX(
                    Component.CENTER_ALIGNMENT
            );

            message.add(title);
            message.add(Box.createVerticalStrut(8));
            message.add(subtitle);
            message.add(Box.createVerticalStrut(20));
            message.add(create);

            empty.add(message);

            center.add(
                    empty,
                    BorderLayout.CENTER
            );

        } else {
            DefaultTableModel model =
                    new DefaultTableModel(
                            new String[]{
                                    "Project",
                                    "Generator",
                                    "BPM",
                                    "Last saved"
                            },
                            0
                    ) {
                        @Override
                        public boolean isCellEditable(
                                int row,
                                int column
                        ) {
                            return false;
                        }

                        @Override
                        public Class<?> getColumnClass(
                                int column
                        ) {
                            return column == 2
                                    ? Integer.class
                                    : String.class;
                        }
                    };

            DateTimeFormatter dateFormat =
                    DateTimeFormatter.ofPattern(
                            "dd MMM yyyy  HH:mm"
                    );

            for (var entry : entries) {
                Song song = entry.song();

                model.addRow(new Object[]{
                        song.name,
                        Song.STYLES[song.style],
                        song.bpm,
                        dateFormat.format(
                                Instant.ofEpochMilli(
                                        entry.modified()
                                ).atZone(
                                        ZoneId.systemDefault()
                                )
                        )
                });
            }

            JTable table = new JTable(model);

            table.setSelectionMode(
                    ListSelectionModel.SINGLE_SELECTION
            );

            table.setRowHeight(48);

            table.setFont(
                    new Font(
                            "SansSerif",
                            Font.PLAIN,
                            14
                    )
            );

            table.setSelectionBackground(
                    new Color(0x34452D)
            );

            table.setSelectionForeground(LIME);
            table.setGridColor(LINE);

            table.setShowVerticalLines(false);
            table.setFillsViewportHeight(true);

            table.getTableHeader().setPreferredSize(
                    new Dimension(10, 36)
            );

            table.getTableHeader()
                    .setReorderingAllowed(false);

            table.getColumnModel().getColumn(0)
                    .setPreferredWidth(360);

            table.getColumnModel().getColumn(1)
                    .setPreferredWidth(180);

            table.getColumnModel().getColumn(2)
                    .setPreferredWidth(70);

            table.getColumnModel().getColumn(2)
                    .setMaxWidth(100);

            table.getColumnModel().getColumn(3)
                    .setPreferredWidth(210);

            table.setRowSelectionInterval(0, 0);

            JScrollPane list =
                    new JScrollPane(table);

            list.setBorder(null);

            center.add(
                    list,
                    BorderLayout.CENTER
            );

            java.util.function.Supplier<Workspace.Entry>
                    selected = () -> {

                int row = table.getSelectedRow();

                if (row < 0) {
                    throw new IllegalArgumentException(
                            "Select a project."
                    );
                }

                return entries.get(
                        table.convertRowIndexToModel(row)
                );
            };

            JButton launch = primary(
                    "Open studio",
                    () -> open(selected.get().dir())
            );

            table.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2
                            && table.rowAtPoint(
                            e.getPoint()
                    ) >= 0) {

                        launch.doClick();
                    }
                }
            });

            center.add(
                    row(
                            launch,

                            button("Rename", () -> {
                                Workspace.Entry item =
                                        selected.get();

                                Song song =
                                        Workspace.load(
                                                item.dir()
                                        );

                                String name =
                                        titleInput(song.name);

                                if (name != null) {
                                    song.name = name;

                                    Workspace.save(
                                            item.dir(),
                                            song
                                    );

                                    home();
                                }
                            }),

                            button("Duplicate", () -> {
                                Workspace.Entry item =
                                        selected.get();

                                Song song =
                                        Workspace.load(
                                                item.dir()
                                        );

                                String name =
                                        titleInput(
                                                song.name + " copy"
                                        );

                                if (name != null) {
                                    song.name = name;

                                    workspace.create(
                                            song,
                                            item.dir()
                                    );

                                    home();
                                }
                            }),

                            button("Archive", () -> {
                                Workspace.Entry item =
                                        selected.get();

                                if (confirm(
                                        this,
                                        "Move "
                                                + item.song().name
                                                + " to the Archive folder?"
                                )) {

                                    Files.move(
                                            item.dir(),
                                            workspace.archive.resolve(
                                                    item.dir()
                                                            .getFileName()
                                            )
                                    );

                                    home();
                                }
                            })
                    ),
                    BorderLayout.SOUTH
            );
        }

        page.add(
                center,
                BorderLayout.CENTER
        );

        JPanel footer = new JPanel(
                new BorderLayout(10, 0)
        );

        footer.setOpaque(false);

        footer.add(
                label("WORKSPACE", 11, LIME),
                BorderLayout.WEST
        );

        JLabel path = label(
                workspace.root.toString(),
                12,
                DIM
        );

        path.setToolTipText(
                workspace.root.toString()
        );

        footer.add(
                path,
                BorderLayout.CENTER
        );

        footer.add(
                button("Refresh", this::home),
                BorderLayout.EAST
        );

        page.add(
                footer,
                BorderLayout.SOUTH
        );

        display(page);

        if (!workspace.warnings.isEmpty()) {
            JOptionPane.showMessageDialog(
                    this,
                    "Skipped unreadable projects\n"
                            + String.join(
                            "\n",
                            workspace.warnings
                    )
            );
        }
    }
}

