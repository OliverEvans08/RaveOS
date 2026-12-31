package me.ros;

import javax.swing.*;
import javax.swing.event.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.text.*;
import javax.swing.undo.UndoManager;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;

final class ProjectScripts {

    private ProjectScripts() {}

    private static final Color EDITOR_BG = new Color(0x11151F);
    private static final Color FOREGROUND = new Color(0xE5EAF4);
    private static final Color GUTTER = new Color(0x1B2130);
    private static final Color SELECT = new Color(0x33486A);
    private static final Color ERROR = new Color(0xFF9292);

    private static final Font MONO =
            new Font(Font.MONOSPACED, Font.PLAIN, 14);

    private static final int PROJECT_LIMIT =
            Integer.MAX_VALUE - 1;

    // =====================================================
    // DEFAULT SCRIPT
    // =====================================================

    private static final String EXAMPLE = """
        package me.ros;
        import java.util.Arrays;

        public class ProjectScript {
            public static void run(Song song) {
                song.bpm = 150;

                int kick = -1;

                for (int i = 0; i < song.lanes.length; i++) {
                    if (song.lanes[i].type == 0) {
                        kick = i;
                        break;
                    }
                }

                if (kick < 0) kick = song.addTrack(0);

                Arrays.fill(song.lanes[kick].steps, 0);

                for (int t = 0; t < song.lengthTicks; t += 4) {
                    song.lanes[kick].steps[t] = 1;
                    song.lanes[kick].velocity[t] = 110;
                    song.lanes[kick].gate[t] = 1;
                }

                System.out.println("Updated the kick pattern.");
            }
        }
        """;

    // =====================================================
    // SCRIPT LANGUAGE REFERENCE
    // =====================================================

    private static final String GUIDE = """
        RAVEOS / SANDBOXED SCRIPTING

        The editor interprets a restricted subset of Java. It never compiles
        or launches your source as executable Java bytecode.

        There are no limits on script size, number of lines, execution time
        or console output length.

        Use the ProjectScript class and run(Song song) from the example.
        Older run(Song song, Path projectDir) headers are accepted, but
        projectDir is intentionally unavailable. Arbitrary imports, objects,
        helper methods, reflection, filesystem and network access are blocked.

        Supported: int, boolean, String, Song.Lane, var, if/else, for, while,
        break, continue, return, arithmetic, comparisons, ++, --, +=, etc.
        No new objects, threads, recursion, lambdas or arbitrary Java methods.

        SONG
        song.bpm = 60..220; key = 0..11; style = 0..5; seed = any int
        masterGain, reverb, delay = 0..100; swing = 0..60; width = 0..150
        name = 1..80 printable characters; lengthTicks and lanes are read-only.

        song.resize(1..4096);
        song.clearNotes();
        song.generate();
        song.generate(index);
        song.addTrack(type);
        song.removeTrack(index);

        TRACKS
        Song.Lane lane = song.lanes[0];

        type: 0 Kick, 1 Snare, 2 Closed Hat, 3 Open Hat, 4 Bass,
              5 Acid, 6 Stab, 7 Lead (read-only after creation)

        name = 1..64 printable characters; mute = true/false
        gain, resonance, drive, sub, detune, modulation = 0..100
        attack, decay, sustain, release = 0..100; pan = -100..100
        cutoff = 80..18000; sampleRootMidi = 24..96

        soundEngine: 0 Analog, 1 FM, 2 Pluck, 3 Supersaw, 4 Drum
        waveform: 0 Sine, 1 Triangle, 2 Saw, 3 Pulse
        rule: 0 Rave, 1 Straight, 2 Euclidean, 3 Random
        density = 1..16

        sample and presetId are read-only.

        PPQ NOTES (Song.PPQ = 480, bar = 1920, song.lengthPPQ)
        song.resizePPQ(pulses);   // exact length, 1..491520
        song.note(track, start, duration, midi, velocity, slide);
        Start and duration use pulses. Slide is optional and defaults to false.
        Use 160 for eighth triplets, 80 for sixteenth triplets, 60 for 32nds.
        Add several notes at the same start for chords. Use true on a
        touching or overlapping destination to glide from the previous note.
        song.clearNotes() clears both native and grid notes.

        LEGACY GRID (lengthTicks and resize use 16 steps per bar)

        lane.steps[0] = 1;       // 0 rest, 1..8 scale degree
        lane.velocity[0] = 110;  // 1..127
        lane.gate[0] = 4;        // 1..32 ticks

        Arrays.fill(lane.steps, 0);

        Arrays can be indexed or filled, but cannot be replaced.

        HELPERS

        Math.min(a,b)
        Math.max(a,b)
        Math.abs(a)

        Song.midiFor(song, track, degree)
        Song.noteName(midi)

        Song.TICKS_PER_BAR
        Song.MAX_TICKS
        Song.MAX_TRACKS
        Song.ENGINE_*

        System.out.println(value);
        System.err.println(value);

        RUNNING

        Save studio edits first. Run Preview uses the saved song only.
        Successful execution produces an in-memory result. Apply Changes
        checks that the saved project has not changed and creates a backup.

        Errors and stopped scripts do not save the result.

        EDITOR

        Ctrl/Command+Space: suggestions
        Ctrl/Command+S: save
        Ctrl/Command+Z: undo
        Ctrl/Command+Shift+Z: redo
        Ctrl/Command+Enter: preview
        Escape: dismiss suggestions

        Live diagnostics check syntax and allowed constructs, not all types
        or runtime values. Full checks also occur during preview.
        """;

    // =====================================================
    // ENTRY POINT
    // =====================================================

    static void show(Main app, Path projectDir) throws Exception {
        Path dir = projectDir.toRealPath();

        if (app.studio == null) {
            throw new IllegalStateException(
                    "Open a project before opening the script editor."
            );
        }

        // Resolve unsaved Studio changes before creating
        // the script preview.
        if (!app.studio.leave()) {
            return;
        }

        // Reload the saved project so the Studio and script
        // editor start from the same project state.
        app.open(dir);

        new Window(app, dir).show();
    }

    // =====================================================
    // EXPLICIT EDITOR THEME
    // =====================================================

    private static void dark(JTextComponent text) {
        text.setBackground(EDITOR_BG);
        text.setForeground(FOREGROUND);
        text.setCaretColor(Color.WHITE);

        text.setSelectionColor(SELECT);
        text.setSelectedTextColor(Color.WHITE);
        text.setDisabledTextColor(Ui.DIM);

        text.setFont(MONO);
        text.setOpaque(true);

        text.setBorder(
                BorderFactory.createEmptyBorder(8, 9, 8, 9)
        );
    }

    private static JScrollPane scroll(Component view) {
        JScrollPane pane = new JScrollPane(view);

        pane.setBackground(EDITOR_BG);
        pane.getViewport().setBackground(EDITOR_BG);

        pane.setBorder(
                BorderFactory.createLineBorder(Ui.LINE)
        );

        return pane;
    }

    // =====================================================
    // BOUNDED FILE READING
    // =====================================================

    private static byte[] readBounded(
            Path file,
            int limit
    ) throws IOException {

        if (!Files.isRegularFile(
                file,
                LinkOption.NOFOLLOW_LINKS
        )) {
            throw new IOException(
                    "Not a regular file: " + file.getFileName()
            );
        }

        try (var in = Files.newInputStream(
                file,
                LinkOption.NOFOLLOW_LINKS
        )) {
            byte[] bytes = in.readNBytes(limit + 1);

            if (bytes.length > limit) {
                throw new IOException(
                        "File exceeds the allowed size."
                );
            }

            return bytes;
        }
    }

    private record Preview(
            byte[] baseline,
            ScriptSandbox.Result result,
            int oldBpm,
            int oldTracks,
            int oldLength
    ) {}

    // =====================================================
    // MAIN IDE WINDOW
    // =====================================================

    private static final class Window {

        final Main app;

        final Path dir;
        final Path scripts;
        final Path songFile;

        final JDialog dialog;

        final JTextPane editor = new JTextPane() {
            @Override
            public boolean getScrollableTracksViewportWidth() {
                return getParent() == null
                        || getUI().getPreferredSize(this).width
                        <= getParent().getWidth();
            }
        };

        final JTextArea console = new JTextArea(7, 60);

        final JLabel status =
                Ui.label("Ready", 12, Ui.DIM);

        final JLabel diagnostics =
                Ui.label("Checking…", 12, Ui.DIM);

        final JLabel caret =
                Ui.label("Ln 1, Col 1", 12, Ui.DIM);

        final JLabel filename =
                Ui.label("New script", 13, Ui.TEXT);

        final UndoManager undo = new UndoManager();

        final JPopupMenu popup = new JPopupMenu();

        final JList<String> choices = new JList<>();

        final Timer syntaxTimer;
        final Timer checkTimer;
        final Timer completionTimer;

        final JButton open;
        final JButton save;
        final JButton fresh;
        final JButton run;
        final JButton stop;
        final JButton apply;
        final JButton close;

        final AtomicBoolean stopping =
                new AtomicBoolean();

        final JComponent gutter;

        Path selected;

        String saved = EXAMPLE;

        Preview preview;

        boolean busy;
        boolean closed;
        boolean checking;
        boolean loading;

        long revision;

        int completionStart;
        int completionEnd;

        Object errorHighlight;

        Window(Main app, Path dir) throws IOException {
            this.app = app;
            this.dir = dir;

            scripts = dir.resolve("Scripts");

            if (Files.exists(
                    scripts,
                    LinkOption.NOFOLLOW_LINKS
            ) && !Files.isDirectory(
                    scripts,
                    LinkOption.NOFOLLOW_LINKS
            )) {
                throw new IOException(
                        "Scripts must be a real project directory, "
                                + "not a symbolic link."
                );
            }

            Files.createDirectories(scripts);

            songFile = dir.resolve("song.ros");

            dialog = new JDialog(
                    app,
                    "RaveOS / Script IDE",
                    true
            );

            dialog.setDefaultCloseOperation(
                    WindowConstants.DO_NOTHING_ON_CLOSE
            );

            dialog.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    close();
                }
            });

            dark(editor);
            dark(console);

            // Custom transfer handler to accept only plain text
            // and avoid IntelliJ custom DataFlavor ClassNotFoundExceptions
            // during paste.
            editor.setTransferHandler(new TransferHandler() {
                @Override
                public boolean canImport(TransferSupport support) {
                    return support.isDataFlavorSupported(DataFlavor.stringFlavor);
                }

                @Override
                public boolean importData(TransferSupport support) {
                    if (!canImport(support)) {
                        return false;
                    }
                    try {
                        String text = (String) support.getTransferable()
                                .getTransferData(DataFlavor.stringFlavor);
                        if (text != null) {
                            editor.replaceSelection(text);
                            return true;
                        }
                    } catch (Exception ignored) {
                        // Ignore flavor construction or transfer errors
                    }
                    return false;
                }
            });

            console.setEditable(false);
            console.setLineWrap(true);
            console.setWrapStyleWord(true);

            console.setText(
                    "Sandbox ready. Run Preview uses the last saved song.\n"
                            + "No script changes are saved until "
                            + "Apply Changes is pressed."
            );

            open = Ui.button("Open", this::open);

            save = Ui.button("Save", this::save);

            fresh = Ui.button("New", () -> {
                if (discard()) {
                    load(EXAMPLE, null);
                }
            });

            run = Ui.primary(
                    "▶ Run preview",
                    this::run
            );

            stop = Ui.button("Stop", () -> {
                stopping.set(true);
                stopEnabled(false);
                status.setText("Stopping…");
            });

            apply = Ui.primary(
                    "Apply changes",
                    this::apply
            );

            close = Ui.button("Close", this::close);

            stop.setEnabled(false);
            apply.setEnabled(false);

            gutter = new Gutter(editor);

            // ---------------------------------------------
            // Debounced background editor services
            // ---------------------------------------------

            syntaxTimer = new Timer(
                    90,
                    e -> highlight()
            );

            syntaxTimer.setRepeats(false);

            checkTimer = new Timer(
                    450,
                    e -> check()
            );

            checkTimer.setRepeats(false);

            completionTimer = new Timer(
                    180,
                    e -> suggest(false)
            );

            completionTimer.setRepeats(false);

            AbstractDocument document =
                    (AbstractDocument) editor.getDocument();

            document.setDocumentFilter(new DocumentFilter() {

                @Override
                public void insertString(
                        FilterBypass fb,
                        int offset,
                        String text,
                        AttributeSet a
                ) throws BadLocationException {

                    replace(fb, offset, 0, text, a);
                }

                @Override
                public void replace(
                        FilterBypass fb,
                        int offset,
                        int length,
                        String text,
                        AttributeSet a
                ) throws BadLocationException {

                    if (text == null) {
                        text = "";
                    }

                    text = text
                            .replace("\r\n", "\n")
                            .replace('\r', '\n')
                            .replace("\t", "    ");

                    // No source length limit.
                    fb.replace(offset, length, text, a);
                }
            });

            // Ignore highlighting-only changes in undo history.

            undo.setLimit(200);

            document.addUndoableEditListener(e -> {
                if (e.getEdit()
                        instanceof AbstractDocument.DefaultDocumentEvent event
                        && event.getType()
                        == DocumentEvent.EventType.CHANGE) {

                    return;
                }

                undo.addEdit(e.getEdit());
            });

            document.addDocumentListener(
                    new DocumentListener() {

                        @Override
                        public void insertUpdate(DocumentEvent e) {
                            changed();
                        }

                        @Override
                        public void removeUpdate(DocumentEvent e) {
                            changed();
                        }

                        @Override
                        public void changedUpdate(DocumentEvent e) {
                            // Syntax highlighting is not a source edit.
                        }
                    }
            );

            editor.addCaretListener(e -> {
                Element root = document.getDefaultRootElement();

                int line = root.getElementIndex(e.getDot());

                caret.setText(
                        "Ln " + (line + 1)
                                + ", Col "
                                + (e.getDot()
                                - root.getElement(line).getStartOffset()
                                + 1)
                );

                gutter.repaint();

                if (popup.isVisible()) {
                    completionTimer.restart();
                }
            });

            editor.addFocusListener(new FocusAdapter() {
                @Override
                public void focusLost(FocusEvent e) {
                    popup.setVisible(false);
                }
            });

            setupCompletion();
            shortcuts();

            load(EXAMPLE, null);

            // ---------------------------------------------
            // IDE toolbar
            // ---------------------------------------------

            JPanel top = new JPanel(
                    new BorderLayout(0, 5)
            );

            top.add(
                    Ui.row(
                            Ui.label(
                                    "SCRIPT IDE",
                                    22,
                                    Ui.LIME
                            ),
                            Ui.label(
                                    "SANDBOX ACTIVE / SAVED SONG ONLY",
                                    12,
                                    Ui.DIM
                            )
                    ),
                    BorderLayout.NORTH
            );

            top.add(
                    Ui.row(
                            fresh,
                            open,
                            save,
                            Ui.button(
                                    "Language guide",
                                    this::guide
                            ),
                            run,
                            stop,
                            apply
                    ),
                    BorderLayout.CENTER
            );

            top.add(filename, BorderLayout.SOUTH);

            // ---------------------------------------------
            // Code editor and output console
            // ---------------------------------------------

            JScrollPane code = scroll(editor);

            code.setRowHeaderView(gutter);

            code.getRowHeader().setBackground(GUTTER);

            JPanel output = new JPanel(
                    new BorderLayout(0, 4)
            );

            output.add(
                    Ui.label(
                            "OUTPUT / EXECUTION CONSOLE",
                            12,
                            Ui.LIME
                    ),
                    BorderLayout.NORTH
            );

            output.add(
                    scroll(console),
                    BorderLayout.CENTER
            );

            JSplitPane split = new JSplitPane(
                    JSplitPane.VERTICAL_SPLIT,
                    code,
                    output
            );

            split.setResizeWeight(.78);
            split.setContinuousLayout(true);
            split.setBorder(null);

            // ---------------------------------------------
            // Status bar
            // ---------------------------------------------

            JPanel bottom = new JPanel(
                    new BorderLayout(0, 4)
            );

            JPanel info = new JPanel(
                    new BorderLayout(6, 0)
            );

            info.add(
                    diagnostics,
                    BorderLayout.CENTER
            );

            info.add(
                    caret,
                    BorderLayout.EAST
            );

            bottom.add(info, BorderLayout.NORTH);

            bottom.add(
                    Ui.row(status, close),
                    BorderLayout.SOUTH
            );

            JPanel panel = new JPanel(
                    new BorderLayout(0, 8)
            );

            panel.setBackground(Ui.BG);

            panel.setBorder(
                    BorderFactory.createEmptyBorder(
                            12, 12, 12, 12
                    )
            );

            panel.add(top, BorderLayout.NORTH);
            panel.add(split, BorderLayout.CENTER);
            panel.add(bottom, BorderLayout.SOUTH);

            dialog.setContentPane(panel);

            Rectangle screen = GraphicsEnvironment
                    .getLocalGraphicsEnvironment()
                    .getMaximumWindowBounds();

            dialog.setSize(
                    Math.min(1100, screen.width),
                    Math.min(820, screen.height)
            );

            dialog.setLocationRelativeTo(app);

            SwingUtilities.invokeLater(
                    () -> split.setDividerLocation(.76)
            );
        }

        void show() {
            dialog.setVisible(true);
        }

        void stopEnabled(boolean value) {
            stop.setEnabled(value);
        }

        // =================================================
        // SOURCE CHANGE HANDLING
        // =================================================

        void changed() {
            revision++;

            preview = null;

            apply.setEnabled(false);

            if (!loading) {
                filename.setText(
                        (selected == null
                                ? "New script"
                                : selected.getFileName().toString())
                                + "  •  modified"
                );

                completionTimer.restart();
            }

            syntaxTimer.restart();
            checkTimer.restart();

            diagnostics.setText("Checking…");
            diagnostics.setForeground(Ui.DIM);

            gutter.revalidate();
            gutter.repaint();
        }

        boolean discard() {
            return editor.getText().equals(saved)
                    || Ui.confirm(
                    dialog,
                    "Discard unsaved script edits?"
            );
        }

        void close() {
            if (busy || !discard()) {
                return;
            }

            closed = true;

            popup.setVisible(false);

            syntaxTimer.stop();
            checkTimer.stop();
            completionTimer.stop();

            dialog.dispose();
        }

        void load(String source, Path path) {
            loading = true;

            try {
                selected = path;

                editor.setText(source);
                editor.setCaretPosition(0);

                saved = editor.getText();

                filename.setText(
                        path == null
                                ? "New script"
                                : path.getFileName().toString()
                );

                undo.discardAllEdits();

                popup.setVisible(false);

                completionTimer.stop();

            } finally {
                loading = false;
            }
        }

        // =================================================
        // OPEN SCRIPT
        // =================================================

        void open() throws IOException {
            if (busy || !discard()) {
                return;
            }

            JFileChooser chooser =
                    new JFileChooser(scripts.toFile());

            chooser.setFileFilter(
                    new FileNameExtensionFilter(
                            "Java scripts",
                            "java"
                    )
            );

            if (chooser.showOpenDialog(dialog)
                    != JFileChooser.APPROVE_OPTION) {
                return;
            }

            Path file = chooser.getSelectedFile()
                    .toPath()
                    .toAbsolutePath()
                    .normalize();

            String text = new String(
                    Files.readAllBytes(file),
                    StandardCharsets.UTF_8
            )
                    .replace("\r\n", "\n")
                    .replace('\r', '\n')
                    .replace("\t", "    ");

            // No size limit on scripts.
            load(text, file);
        }

        // =================================================
        // PROTECTED SCRIPT SAVING
        // =================================================

        void save() throws IOException {
            if (busy) {
                return;
            }

            String name = JOptionPane.showInputDialog(
                    dialog,
                    "Save script in the project's Scripts folder:",
                    selected == null
                            ? "pattern.java"
                            : selected.getFileName().toString()
            );

            if (name == null) {
                return;
            }

            name = name.strip();

            if (!name.endsWith(".java")) {
                name += ".java";
            }

            if (!name.matches(
                    "[a-zA-Z0-9_-]{1,80}\\.java"
            )) {
                throw new IOException(
                        "Invalid script filename."
                );
            }

            if (!Files.isDirectory(
                    scripts,
                    LinkOption.NOFOLLOW_LINKS
            )) {
                throw new IOException(
                        "Scripts directory is unavailable."
                );
            }

            Path target = scripts.resolve(name);

            if (Files.exists(
                    target,
                    LinkOption.NOFOLLOW_LINKS
            )) {
                if (!Files.isRegularFile(
                        target,
                        LinkOption.NOFOLLOW_LINKS
                )) {
                    throw new IOException(
                            "Cannot replace a non-regular file."
                    );
                }

                if (!Ui.confirm(
                        dialog,
                        "Replace " + name + "?"
                )) {
                    return;
                }
            }

            Path temp = Files.createTempFile(
                    scripts,
                    "script-",
                    ".tmp"
            );

            try {
                Files.writeString(
                        temp,
                        editor.getText(),
                        StandardCharsets.UTF_8
                );

                Workspace.replace(temp, target);

            } finally {
                Files.deleteIfExists(temp);
            }

            selected = target;
            saved = editor.getText();

            filename.setText(name);
            status.setText("Script saved.");
        }

        // =================================================
        // LANGUAGE GUIDE
        // =================================================

        void guide() {
            JTextArea text =
                    new JTextArea(GUIDE, 30, 76);

            dark(text);

            text.setEditable(false);
            text.setCaretPosition(0);

            JOptionPane.showMessageDialog(
                    dialog,
                    scroll(text),
                    "Sandbox API reference",
                    JOptionPane.PLAIN_MESSAGE
            );
        }

        // =================================================
        // EXECUTION STATE
        // =================================================

        void setBusy(boolean value) {
            busy = value;

            editor.setEditable(!value);

            fresh.setEnabled(!value);
            open.setEnabled(!value);
            save.setEnabled(!value);

            run.setEnabled(!value);
            close.setEnabled(!value);

            stop.setEnabled(value);

            apply.setEnabled(
                    !value && preview != null
            );

            popup.setVisible(false);
        }

        // =================================================
        // SANDBOXED PREVIEW EXECUTION
        // =================================================

        void run() {
            if (busy) {
                return;
            }

            String source = editor.getText();

            preview = null;

            stopping.set(false);

            setBusy(true);

            status.setText(
                    "Executing sandbox preview…"
            );

            console.setText(
                    "Running against the saved project. "
                            + "No changes will be written.\n"
            );

            new SwingWorker<Preview, Void>() {

                @Override
                protected Preview doInBackground()
                        throws Exception {

                    byte[] before = readBounded(
                            songFile,
                            PROJECT_LIMIT
                    );

                    Song song = Workspace.load(dir);

                    if (!Arrays.equals(
                            before,
                            readBounded(
                                    songFile,
                                    PROJECT_LIMIT
                            )
                    )) {
                        throw new IOException(
                                "Saved project changed while loading. Retry."
                        );
                    }

                    return new Preview(
                            before,
                            ScriptSandbox.run(
                                    source,
                                    song,
                                    stopping
                            ),
                            song.bpm,
                            song.lanes.length,
                            song.steps()
                    );
                }

                @Override
                protected void done() {
                    try {
                        Preview result = get();

                        if (stopping.get()) {
                            throw new IllegalStateException(
                                    "Script stopped."
                            );
                        }

                        preview = result;

                        Song song = result.result.song();

                        console.setText(
                                result.result.output()
                                        + "\nPREVIEW COMPLETE — nothing saved\n"
                                        + "BPM: "
                                        + result.oldBpm
                                        + " → "
                                        + song.bpm
                                        + "\n"
                                        + "Tracks: "
                                        + result.oldTracks
                                        + " → "
                                        + song.lanes.length
                                        + "\n"
                                        + "Steps: "
                                        + result.oldLength
                                        + " → "
                                        + song.steps()
                                        + "\n"
                                        + "Apply changes to commit the "
                                        + "resulting arrangement, notes and settings."
                        );

                        status.setText(
                                "Preview ready. Review before applying."
                        );

                    } catch (Exception ex) {
                        preview = null;

                        console.setText(
                                "PREVIEW FAILED / CANCELLED\n"
                                        + message(ex)
                                        + "\nNo script changes were saved."
                        );

                        status.setText("Nothing applied.");

                    } finally {
                        setBusy(false);

                        console.setCaretPosition(0);
                    }
                }

            }.execute();
        }

        // =================================================
        // VALIDATED PROJECT COMMIT
        // =================================================

        void apply() throws Exception {
            if (busy || preview == null) {
                return;
            }

            Preview result = preview;

            if (!Ui.confirm(
                    dialog,
                    "Apply the preview to the current project?\n"
                            + "A backup will be created and the "
                            + "Studio will reload."
            )) {
                return;
            }

            // Ensure the project has not changed since preview.
            byte[] current = readBounded(
                    songFile,
                    PROJECT_LIMIT
            );

            if (!Arrays.equals(result.baseline, current)) {
                invalidate();
                return;
            }

            Song updated = result.result.song().copy();

            // Validate the resulting song before saving.
            Workspace.validate(updated);

            // Preserve the existing project before applying.
            Path backup = Files.createTempFile(
                    dir,
                    "song-before-script-",
                    ".ros.bak"
            );

            try {
                Files.write(backup, current);

            } catch (IOException ex) {
                Files.deleteIfExists(backup);
                throw ex;
            }

            // Check again immediately before committing.
            if (!Arrays.equals(
                    result.baseline,
                    readBounded(songFile, PROJECT_LIMIT)
            )) {
                Files.deleteIfExists(backup);
                invalidate();
                return;
            }

            // Commit the actual script result to disk.
            // Do not call Studio.leave() here, because it
            // could save the old Studio state over the project.
            Workspace.save(dir, updated);

            preview = null;

            apply.setEnabled(false);

            status.setText(
                    "Script applied successfully."
            );

            console.append(
                    "\n\nSAVED — Backup: "
                            + backup.getFileName()
            );

            // Rebuild the Studio using the newly saved song.
            try {
                app.open(dir);

            } catch (Exception ex) {
                app.studio = null;
                app.home();

                throw new IOException(
                        "Script changes were saved successfully, "
                                + "but the Studio could not reload. "
                                + "Reopen the project manually.",
                        ex
                );
            }

            JOptionPane.showMessageDialog(
                    dialog,
                    "Script applied successfully.\n"
                            + "The project has been updated.\n\n"
                            + "Backup: " + backup.getFileName(),
                    "Script Applied",
                    JOptionPane.INFORMATION_MESSAGE
            );
        }

        void invalidate() {
            preview = null;

            apply.setEnabled(false);

            status.setText(
                    "Saved song changed. Run a new preview."
            );

            console.append(
                    "\nPreview invalidated. Nothing applied."
            );
        }

        // =================================================
        // LIVE BACKGROUND DIAGNOSTICS
        // =================================================

        void check() {
            if (closed) {
                return;
            }

            if (checking || busy) {
                checkTimer.restart();
                return;
            }

            checking = true;

            long version = revision;

            String source = editor.getText();

            new SwingWorker<String, Void>() {

                @Override
                protected String doInBackground() {
                    try {
                        ScriptSandbox.check(source);
                        return null;

                    } catch (Exception ex) {
                        return message(ex);
                    }
                }

                @Override
                protected void done() {
                    checking = false;

                    if (closed || version != revision) {
                        return;
                    }

                    try {
                        showDiagnostic(get());

                    } catch (Exception ex) {
                        showDiagnostic(message(ex));
                    }
                }

            }.execute();
        }

        void showDiagnostic(String error) {
            if (errorHighlight != null) {
                editor.getHighlighter()
                        .removeHighlight(errorHighlight);

                errorHighlight = null;
            }

            diagnostics.setForeground(
                    error == null ? Ui.LIME : ERROR
            );

            diagnostics.setText(
                    error == null
                            ? "Syntax / sandbox structure OK"
                            : error.replace('\n', ' ')
            );

            diagnostics.setToolTipText(error);

            if (error == null) {
                return;
            }

            Matcher m = Pattern.compile(
                    "^Line (\\d+):"
            ).matcher(error);

            if (m.find()) {
                int i = Integer.parseInt(m.group(1)) - 1;

                Element root = editor.getDocument()
                        .getDefaultRootElement();

                if (i >= 0 && i < root.getElementCount()) {
                    Element line = root.getElement(i);

                    try {
                        errorHighlight =
                                editor.getHighlighter().addHighlight(
                                        line.getStartOffset(),

                                        Math.min(
                                                editor.getDocument().getLength(),
                                                line.getEndOffset()
                                        ),

                                        new DefaultHighlighter
                                                .DefaultHighlightPainter(
                                                new Color(0x552C38)
                                        )
                                );

                    } catch (BadLocationException ignored) {
                    }
                }
            }
        }

        // =================================================
        // SYNTAX HIGHLIGHTING
        // =================================================

        void highlight() {
            StyledDocument doc =
                    editor.getStyledDocument();

            String source = editor.getText();

            doc.setCharacterAttributes(
                    0,
                    doc.getLength(),
                    style(FOREGROUND),
                    true
            );

            Matcher m = TOKENS.matcher(source);

            while (m.find()) {
                Color c = m.group(1) != null
                        ? new Color(0x7F98A8)

                        : m.group(2) != null
                        ? new Color(0xB8E994)

                        : m.group(3) != null
                        ? new Color(0xE6BC79)

                        : m.group(4) != null
                        ? new Color(0xC5A0FF)

                        : new Color(0x79C7FF);

                doc.setCharacterAttributes(
                        m.start(),
                        m.end() - m.start(),
                        style(c),
                        true
                );
            }

            gutter.revalidate();
            gutter.repaint();
        }

        // =================================================
        // AUTOCOMPLETE POPUP
        // =================================================

        void setupCompletion() {
            popup.setFocusable(false);

            popup.setBorder(
                    BorderFactory.createLineBorder(Ui.LINE)
            );

            choices.setFocusable(false);

            choices.setFont(MONO);

            choices.setBackground(GUTTER);
            choices.setForeground(FOREGROUND);

            choices.setSelectionBackground(SELECT);
            choices.setSelectionForeground(Color.WHITE);

            choices.setSelectionMode(
                    ListSelectionModel.SINGLE_SELECTION
            );

            choices.setFixedCellHeight(24);

            choices.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (choices.getSelectedIndex() >= 0) {
                        accept();
                    }
                }
            });

            JScrollPane list = scroll(choices);

            list.setPreferredSize(
                    new Dimension(250, 180)
            );

            list.setFocusable(false);

            popup.add(list);
        }

        // =================================================
        // CONTEXT-SENSITIVE CODE SUGGESTIONS
        // =================================================

        void suggest(boolean explicit) {
            if (busy
                    || closed
                    || !editor.isFocusOwner()
                    || editor.getSelectionStart()
                    != editor.getSelectionEnd()) {

                popup.setVisible(false);
                return;
            }

            String text = editor.getText();

            int pos = editor.getCaretPosition();
            int start = pos;

            while (start > 0
                    && Character.isJavaIdentifierPart(
                    text.charAt(start - 1)
            )) {

                start--;
            }

            String prefix = text.substring(start, pos);

            // Do not suggest Java identifiers inside strings or comments.

            Matcher tokens = TOKENS.matcher(text);

            while (tokens.find()
                    && tokens.start() < pos) {

                if (pos <= tokens.end()
                        && (tokens.group(1) != null
                        || tokens.group(2) != null)) {

                    popup.setVisible(false);
                    return;
                }
            }

            String context = text.substring(
                    Math.max(
                            0,
                            text.lastIndexOf('\n', start - 1) + 1
                    ),
                    start
            ).stripTrailing();

            if (!explicit
                    && prefix.length() < 2
                    && !context.endsWith(".")) {

                popup.setVisible(false);
                return;
            }

            var items = new LinkedHashSet<String>();

            if (context.endsWith("song.")) {

                items.addAll(
                        List.of(ScriptSandbox.SONG_MEMBERS)
                );

            } else if (context.endsWith("Arrays.")) {

                items.add("fill(");

            } else if (context.endsWith("Math.")) {

                items.addAll(
                        List.of("min(", "max(", "abs(")
                );

            } else if (context.endsWith("System.")) {

                items.addAll(List.of("out", "err"));

            } else if (
                    context.endsWith("System.out.")
                            || context.endsWith("System.err.")
            ) {

                items.add("println(");

            } else if (context.endsWith("Song.")) {

                items.addAll(List.of(
                        "Lane",
                        "PPQ", "TICKS_PER_BAR",
                        "MAX_TICKS",
                        "MAX_TRACKS",
                        "ENGINE_ANALOG",
                        "ENGINE_FM",
                        "ENGINE_PLUCK",
                        "ENGINE_SUPERSAW",
                        "ENGINE_DRUM",
                        "midiFor(",
                        "noteName("
                ));

            } else if (context.endsWith(".")) {

                items.addAll(
                        List.of(ScriptSandbox.LANE_MEMBERS)
                );

                items.add("length");

            } else {

                items.addAll(List.of(
                        "song",
                        "int",
                        "boolean",
                        "String",
                        "var",
                        "if",
                        "else",
                        "for",
                        "while",
                        "break",
                        "continue",
                        "return",
                        "true",
                        "false",
                        "Song",
                        "Arrays",
                        "Math",
                        "System"
                ));

                // Discover locally declared variables.

                Matcher locals = Pattern.compile(
                        "\\b(?:int|boolean|String|var|Song\\.Lane)"
                                + "\\s+([a-zA-Z_$][a-zA-Z0-9_$]*)"
                ).matcher(
                        text.substring(0, pos)
                );

                while (locals.find()) {
                    items.add(locals.group(1));
                }
            }

            String[] matches = items.stream()
                    .filter(s ->
                            s.startsWith(prefix)
                                    && !s.equals(prefix)
                    )
                    .sorted()
                    .toArray(String[]::new);

            if (matches.length == 0) {
                popup.setVisible(false);
                return;
            }

            completionStart = start;
            completionEnd = pos;

            choices.setListData(matches);
            choices.setSelectedIndex(0);

            try {
                var bounds = editor.modelToView2D(pos);

                if (bounds == null) {
                    return;
                }

                Rectangle r = bounds.getBounds();

                if (!popup.isVisible()) {
                    popup.show(
                            editor,
                            r.x,
                            r.y + r.height
                    );
                }

            } catch (
                    BadLocationException
                    | IllegalComponentStateException ignored
            ) {
                popup.setVisible(false);
            }
        }

        void accept() {
            String choice = choices.getSelectedValue();

            if (choice == null || !popup.isVisible()) {
                return;
            }

            int end = editor.getCaretPosition();

            if (completionEnd != end
                    || completionStart > end) {

                popup.setVisible(false);
                return;
            }

            String prefix = editor.getText()
                    .substring(completionStart, end);

            if (!choice.startsWith(prefix)) {
                popup.setVisible(false);
                return;
            }

            editor.select(completionStart, end);

            editor.replaceSelection(choice);

            popup.setVisible(false);

            completionTimer.stop();

            editor.requestFocusInWindow();
        }

        // =================================================
        // IDE KEYBOARD SHORTCUTS
        // =================================================

        void shortcuts() {
            int menu = Toolkit.getDefaultToolkit()
                    .getMenuShortcutKeyMaskEx();

            bind(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_SPACE, menu
                    ),
                    "suggest",
                    () -> suggest(true)
            );

            bind(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_S, menu
                    ),
                    "save",
                    () -> Ui.attempt(dialog, this::save)
            );

            bind(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_ENTER, menu
                    ),
                    "preview",
                    this::run
            );

            bind(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_Z, menu
                    ),
                    "undo",
                    () -> {
                        if (editor.isEditable()
                                && undo.canUndo()) {
                            undo.undo();
                        }
                    }
            );

            bind(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_Z,
                            menu | InputEvent.SHIFT_DOWN_MASK
                    ),
                    "redo",
                    () -> {
                        if (editor.isEditable()
                                && undo.canRedo()) {
                            undo.redo();
                        }
                    }
            );

            bind(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_Y, menu
                    ),
                    "redo2",
                    () -> {
                        if (editor.isEditable()
                                && undo.canRedo()) {
                            undo.redo();
                        }
                    }
            );

            bind(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_ESCAPE, 0
                    ),
                    "escape",
                    () -> popup.setVisible(false)
            );

            bind(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_TAB, 0
                    ),
                    "tab",
                    () -> {
                        if (popup.isVisible()) {
                            accept();

                        } else if (editor.isEditable()) {
                            editor.replaceSelection("    ");
                        }
                    }
            );

            // Enter either accepts completion or auto-indents.

            bind(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_ENTER, 0
                    ),
                    "enter",
                    () -> {
                        if (popup.isVisible()) {
                            accept();
                            return;
                        }

                        if (!editor.isEditable()) {
                            return;
                        }

                        int pos = editor.getSelectionStart();

                        String source = editor.getText();

                        int line = source.lastIndexOf(
                                '\n',
                                pos - 1
                        ) + 1;

                        String before = source.substring(
                                line,
                                pos
                        );

                        String indent = before.substring(
                                0,
                                before.length()
                                        - before.stripLeading().length()
                        );

                        editor.replaceSelection(
                                "\n"
                                        + indent
                                        + (before.stripTrailing()
                                        .endsWith("{")
                                        ? "    "
                                        : "")
                        );
                    }
            );

            navigation(
                    KeyEvent.VK_UP,
                    -1,
                    DefaultEditorKit.upAction
            );

            navigation(
                    KeyEvent.VK_DOWN,
                    1,
                    DefaultEditorKit.downAction
            );
        }

        void navigation(
                int key,
                int delta,
                String fallback
        ) {
            Action original =
                    editor.getActionMap().get(fallback);

            bind(
                    KeyStroke.getKeyStroke(key, 0),
                    "navigate" + key,
                    () -> {
                        if (popup.isVisible()) {
                            int next = Math.max(
                                    0,
                                    Math.min(
                                            choices.getModel().getSize() - 1,
                                            choices.getSelectedIndex() + delta
                                    )
                            );

                            choices.setSelectedIndex(next);
                            choices.ensureIndexIsVisible(next);

                        } else if (original != null) {

                            original.actionPerformed(
                                    new ActionEvent(
                                            editor,
                                            ActionEvent.ACTION_PERFORMED,
                                            fallback
                                    )
                            );
                        }
                    }
            );
        }

        void bind(
                KeyStroke key,
                String name,
                Runnable action
        ) {
            editor.getInputMap().put(key, name);

            editor.getActionMap().put(
                    name,
                    new AbstractAction() {
                        @Override
                        public void actionPerformed(ActionEvent e) {
                            action.run();
                        }
                    }
            );
        }
    }

    // =====================================================
    // ERROR FORMATTING
    // =====================================================

    private static String message(Throwable e) {
        while (e instanceof java.util.concurrent.ExecutionException
                && e.getCause() != null) {

            e = e.getCause();
        }

        return e.getMessage() == null
                ? e.getClass().getSimpleName()
                : e.getMessage();
    }

    // =====================================================
    // SYNTAX STYLES
    // =====================================================

    private static SimpleAttributeSet style(Color color) {
        SimpleAttributeSet a = new SimpleAttributeSet();

        StyleConstants.setForeground(a, color);
        StyleConstants.setFontFamily(a, MONO.getFamily());
        StyleConstants.setFontSize(a, MONO.getSize());

        return a;
    }

    private static final Pattern TOKENS = Pattern.compile(

            "(//[^\\n]*|/\\*[\\s\\S]*?(?:\\*/|\\z))"

                    + "|(\"(?:\\\\.|[^\"\\\\\\n])*\"?)"

                    + "|(\\b\\d+\\b)"

                    + "|(\\b(?:package|import|public|class|static"
                    + "|void|int|boolean|var|if|else|for|while"
                    + "|break|continue|return|throws|true|false|new)\\b)"

                    + "|(\\b(?:Song|String|Arrays|Math|System"
                    + "|ProjectScript|run)\\b)"
    );

    // =====================================================
    // LINE NUMBER GUTTER
    // =====================================================

    private static final class Gutter extends JComponent {

        final JTextPane editor;

        Gutter(JTextPane editor) {
            this.editor = editor;

            setOpaque(true);
            setBackground(GUTTER);
            setFont(MONO);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(
                    58,
                    editor.getPreferredSize().height
            );
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);

            g.setColor(GUTTER);

            g.fillRect(
                    0,
                    0,
                    getWidth(),
                    getHeight()
            );

            g.setFont(MONO);

            FontMetrics fm = g.getFontMetrics();

            Element root = editor.getDocument()
                    .getDefaultRootElement();

            Rectangle clip = g.getClipBounds();

            int first = Math.max(
                    0,
                    root.getElementIndex(
                            editor.viewToModel2D(
                                    new Point(
                                            0,
                                            Math.max(0, clip.y)
                                    )
                            )
                    ) - 1
            );

            int active = root.getElementIndex(
                    editor.getCaretPosition()
            );

            for (int i = first;
                 i < root.getElementCount();
                 i++) {

                try {
                    var bounds = editor.modelToView2D(
                            root.getElement(i).getStartOffset()
                    );

                    if (bounds == null) {
                        break;
                    }

                    Rectangle r = bounds.getBounds();

                    if (r.y > clip.y + clip.height) {
                        break;
                    }

                    String n = Integer.toString(i + 1);

                    g.setColor(
                            i == active
                                    ? Ui.LIME
                                    : Ui.DIM
                    );

                    g.drawString(
                            n,
                            getWidth()
                                    - 9
                                    - fm.stringWidth(n),
                            r.y + fm.getAscent()
                    );

                } catch (BadLocationException ignored) {
                    break;
                }
            }
        }
    }
}
