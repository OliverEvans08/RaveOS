package me.ros;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;

import java.awt.*;
import java.io.*;
import java.nio.file.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntFunction;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static me.ros.Ui.*;

final class TrackLibrary {

    private static final System.Logger LOG =
            System.getLogger(TrackLibrary.class.getName());

    private static final int MAX_PRESET_BYTES =
            64 * 1024;

    private static final long MAX_SAMPLE_BYTES =
            64L * 1024 * 1024;

    private static final ExecutorService PREVIEWS =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(
                        r,
                        "RaveOS-instrument-preview"
                );

                t.setDaemon(true);

                return t;
            });

    private static Preview activePreview;

    private TrackLibrary() {}

    // =====================================================
    // INSTRUMENT MODEL
    // =====================================================

    static final class Preset {
        String id;
        String name;

        int type;

        int soundEngine;
        int waveform;
        int sub;
        int detune;
        int modulation;

        int attack;
        int decay;
        int sustain;
        int release;

        int gain;
        int pan;
        int cutoff;
        int resonance;
        int drive;

        int sampleRootMidi;
        int rule;
        int density;

        String sampleFile = "";

        boolean builtIn() {
            return id != null
                    && id.startsWith("builtin-");
        }

        Preset copy() {
            Preset p = new Preset();

            p.id = id;
            p.name = name;
            p.type = type;

            p.soundEngine = soundEngine;
            p.waveform = waveform;
            p.sub = sub;
            p.detune = detune;
            p.modulation = modulation;

            p.attack = attack;
            p.decay = decay;
            p.sustain = sustain;
            p.release = release;

            p.gain = gain;
            p.pan = pan;
            p.cutoff = cutoff;
            p.resonance = resonance;
            p.drive = drive;

            p.sampleRootMidi = sampleRootMidi;
            p.rule = rule;
            p.density = density;

            p.sampleFile = sampleFile;

            return p;
        }

        @Override
        public String toString() {
            return name
                    + " · "
                    + Song.TRACKS[type]
                    + " · "
                    + Song.SOUND_ENGINES[soundEngine]
                    + (sampleFile.isEmpty()
                    ? ""
                    : " · WAV")
                    + (builtIn()
                    ? " · BUILT-IN"
                    : " · CUSTOM");
        }
    }

    // =====================================================
    // LIBRARY DISCOVERY
    // =====================================================

    static List<Preset> list(
            Workspace workspace
    ) throws IOException {
        List<Preset> result = builtIns();

        try (var files =
                     Files.list(workspace.trackLibrary)) {

            for (Path file : files
                    .filter(p -> p.getFileName()
                            .toString()
                            .endsWith(".track"))
                    .sorted(
                            Comparator.comparing(
                                    p -> p.getFileName()
                                            .toString()
                                            .toLowerCase(Locale.ROOT)
                            )
                    )
                    .toList()) {

                try {
                    result.add(
                            load(workspace, file)
                    );

                } catch (IOException | RuntimeException ex) {
                    LOG.log(
                            System.Logger.Level.WARNING,
                            "Invalid instrument: " + file,
                            ex
                    );
                }
            }
        }

        return result;
    }

    // =====================================================
    // BUILT-IN INSTRUMENTS
    // =====================================================

    private static List<Preset> builtIns() {
        return new ArrayList<>(
                List.of(
                        builtin(
                                "builtin-punch-kick",
                                "Punch Kick",
                                0, 4, 0,
                                0, 0, 55,
                                0, 40, 0, 8,
                                11000, 10, 40
                        ),

                        builtin(
                                "builtin-deep-kick",
                                "Deep Sub Kick",
                                0, 0, 0,
                                88, 0, 15,
                                0, 62, 0, 10,
                                1100, 8, 26
                        ),

                        builtin(
                                "builtin-tight-clap",
                                "Tight Clap",
                                1, 4, 0,
                                0, 0, 45,
                                0, 28, 0, 8,
                                15000, 8, 22
                        ),

                        builtin(
                                "builtin-noise-snare",
                                "Noise Snare",
                                1, 4, 0,
                                0, 0, 85,
                                0, 42, 0, 12,
                                12500, 18, 34
                        ),

                        builtin(
                                "builtin-closed-hat",
                                "Closed Hat",
                                2, 4, 0,
                                0, 0, 70,
                                0, 16, 0, 5,
                                17000, 5, 12
                        ),

                        builtin(
                                "builtin-open-hat",
                                "Open Hat",
                                3, 4, 0,
                                0, 0, 60,
                                0, 58, 0, 18,
                                16000, 8, 15
                        ),

                        builtin(
                                "builtin-sub-bass",
                                "Sub Bass",
                                4, 0, 0,
                                90, 0, 12,
                                0, 35, 85, 18,
                                1200, 8, 25
                        ),

                        builtin(
                                "builtin-rave-bass",
                                "Rave Bass",
                                4, 0, 2,
                                42, 15, 35,
                                1, 42, 74, 24,
                                3200, 22, 42
                        ),

                        builtin(
                                "builtin-fm-bass",
                                "FM Bass",
                                4, 1, 0,
                                20, 0, 82,
                                0, 32, 65, 20,
                                6200, 18, 16
                        ),

                        builtin(
                                "builtin-reese-bass",
                                "Reese Bass",
                                4, 3, 2,
                                38, 82, 45,
                                2, 48, 76, 30,
                                2800, 30, 44
                        ),

                        builtin(
                                "builtin-303-acid",
                                "303 Acid",
                                5, 0, 2,
                                12, 5, 88,
                                0, 24, 50, 22,
                                4200, 78, 52
                        ),

                        builtin(
                                "builtin-fm-acid",
                                "FM Acid",
                                5, 1, 3,
                                8, 4, 95,
                                0, 22, 48, 20,
                                6000, 70, 28
                        ),

                        builtin(
                                "builtin-short-pluck",
                                "Short Pluck",
                                6, 2, 1,
                                0, 8, 48,
                                0, 22, 4, 20,
                                9500, 12, 15
                        ),

                        builtin(
                                "builtin-rave-stab",
                                "Wide Rave Stab",
                                6, 3, 2,
                                18, 55, 30,
                                0, 40, 18, 35,
                                7600, 20, 28
                        ),

                        builtin(
                                "builtin-hoover",
                                "Classic Hoover",
                                7, 3, 2,
                                24, 72, 55,
                                2, 48, 78, 46,
                                8500, 26, 36
                        ),

                        builtin(
                                "builtin-fm-bell",
                                "FM Bell Lead",
                                7, 1, 0,
                                0, 12, 94,
                                0, 70, 8, 62,
                                12500, 10, 12
                        ),

                        builtin(
                                "builtin-soft-lead",
                                "Soft Trance Lead",
                                7, 0, 1,
                                8, 20, 22,
                                18, 45, 65, 42,
                                6800, 18, 18
                        )
                )
        );
    }

    private static Preset builtin(
            String id,
            String name,
            int role,
            int engine,
            int waveform,
            int sub,
            int detune,
            int modulation,
            int attack,
            int decay,
            int sustain,
            int release,
            int cutoff,
            int resonance,
            int drive
    ) {
        Preset p = fromLane(
                new Song.Lane(1, role)
        );

        p.id = id;
        p.name = name;

        p.soundEngine = engine;
        p.waveform = waveform;

        p.sub = sub;
        p.detune = detune;
        p.modulation = modulation;

        p.attack = attack;
        p.decay = decay;
        p.sustain = sustain;
        p.release = release;

        p.cutoff = cutoff;
        p.resonance = resonance;
        p.drive = drive;

        return p;
    }

    private static Preset fromLane(Song.Lane l) {
        Preset p = new Preset();

        p.name = l.name;
        p.type = l.type;

        p.soundEngine = l.soundEngine;
        p.waveform = l.waveform;

        p.sub = l.sub;
        p.detune = l.detune;
        p.modulation = l.modulation;

        p.attack = l.attack;
        p.decay = l.decay;
        p.sustain = l.sustain;
        p.release = l.release;

        p.gain = l.gain;
        p.pan = l.pan;
        p.cutoff = l.cutoff;
        p.resonance = l.resonance;
        p.drive = l.drive;

        p.sampleRootMidi = l.sampleRootMidi;
        p.rule = l.rule;
        p.density = l.density;

        return p;
    }

    private static Preset newPreset() {
        Preset p = fromLane(
                new Song.Lane(1, 4)
        );

        p.id = UUID.randomUUID().toString();
        p.name = "My instrument";

        p.sub = 32;
        p.detune = 12;
        p.modulation = 22;

        p.attack = 3;
        p.decay = 38;
        p.sustain = 68;
        p.release = 24;

        p.cutoff = 5200;
        p.resonance = 22;

        return p;
    }

    // =====================================================
    // LIBRARY WINDOW
    // =====================================================

    static Preset choose(
            Component parent,
            Workspace workspace
    ) throws Exception {
        return showLibrary(
                parent,
                workspace,
                true
        );
    }

    static void manage(
            Component parent,
            Workspace workspace
    ) throws Exception {
        showLibrary(
                parent,
                workspace,
                false
        );
    }

    private static Preset showLibrary(
            Component parent,
            Workspace w,
            boolean picking
    ) throws Exception {
        while (true) {
            List<Preset> all = list(w);

            JTextField search = new JTextField();

            DefaultListModel<Preset> model =
                    new DefaultListModel<>();

            JList<Preset> selector =
                    new JList<>(model);

            DefaultListCellRenderer renderer =
                    new DefaultListCellRenderer();

            renderer.putClientProperty(
                    "html.disable",
                    Boolean.TRUE
            );

            selector.setCellRenderer(renderer);

            selector.setSelectionMode(
                    ListSelectionModel.SINGLE_SELECTION
            );

            JTextArea details =
                    new JTextArea(12, 27);

            details.setEditable(false);
            details.setLineWrap(true);
            details.setWrapStyleWord(true);
            details.setBackground(PANEL);
            details.setForeground(TEXT);
            details.setCaretColor(TEXT);

            selector.addListSelectionListener(e -> {
                Preset p =
                        selector.getSelectedValue();

                details.setText(
                        p == null
                                ? "No instrument selected."
                                : p.name
                                + "\n\nPattern role: "
                                + Song.TRACKS[p.type]
                                + "\nEngine: "
                                + Song.SOUND_ENGINES[p.soundEngine]
                                + "\nWaveform: "
                                + Song.WAVEFORMS[p.waveform]
                                + "\nSource: "
                                + (p.sampleFile.isEmpty()
                                ? "Synthesizer"
                                : "Imported WAV")
                                + "\n\nPattern role controls generated notes; "
                                + "engine controls sound."
                );
            });

            Runnable refresh = () -> {
                String q = search.getText()
                        .strip()
                        .toLowerCase(Locale.ROOT);

                model.clear();

                for (Preset p : all) {
                    if (p.toString()
                            .toLowerCase(Locale.ROOT)
                            .contains(q)) {

                        model.addElement(p);
                    }
                }

                if (!model.isEmpty()) {
                    selector.setSelectedIndex(0);
                }
            };

            search.getDocument().addDocumentListener(
                    new DocumentListener() {
                        @Override
                        public void insertUpdate(
                                DocumentEvent e
                        ) {
                            refresh.run();
                        }

                        @Override
                        public void removeUpdate(
                                DocumentEvent e
                        ) {
                            refresh.run();
                        }

                        @Override
                        public void changedUpdate(
                                DocumentEvent e
                        ) {
                            refresh.run();
                        }
                    }
            );

            refresh.run();

            JPanel content =
                    new JPanel(
                            new BorderLayout(8, 8)
                    );

            content.add(
                    search,
                    BorderLayout.NORTH
            );

            JSplitPane split = new JSplitPane(
                    JSplitPane.HORIZONTAL_SPLIT,
                    new JScrollPane(selector),
                    new JScrollPane(details)
            );

            split.setResizeWeight(.55);

            split.setPreferredSize(
                    new Dimension(760, 380)
            );

            content.add(
                    split,
                    BorderLayout.CENTER
            );

            String[] actions = picking
                    ? new String[]{
                    "Add selected",
                    "New",
                    "Edit",
                    "Duplicate",
                    "Delete",
                    "Close"
            }
                    : new String[]{
                    "New",
                    "Edit",
                    "Duplicate",
                    "Delete",
                    "Close"
            };

            int answer =
                    JOptionPane.showOptionDialog(
                            parent,
                            content,
                            "RaveOS · Instrument library",
                            JOptionPane.DEFAULT_OPTION,
                            JOptionPane.PLAIN_MESSAGE,
                            null,
                            actions,
                            actions[0]
                    );

            if (answer < 0
                    || actions[answer].equals("Close")) {
                return null;
            }

            Preset selected =
                    selector.getSelectedValue();

            switch (actions[answer]) {
                case "Add selected" -> {
                    if (selected != null) {
                        return selected.copy();
                    }
                }

                case "New" -> {
                    Draft draft = editPreset(
                            parent,
                            w,
                            newPreset(),
                            null
                    );

                    if (draft != null) {
                        saveDraft(w, draft, null);
                    }
                }

                case "Edit", "Duplicate" -> {
                    if (selected == null) {
                        continue;
                    }

                    Preset editable =
                            selected.copy();

                    boolean copy =
                            selected.builtIn()
                                    || actions[answer]
                                    .equals("Duplicate");

                    if (copy) {
                        editable.id =
                                UUID.randomUUID()
                                        .toString();

                        String suffix =
                                actions[answer]
                                        .equals("Duplicate")
                                        ? " Copy"
                                        : " Custom";

                        editable.name =
                                selected.name.substring(
                                        0,
                                        Math.min(
                                                selected.name.length(),
                                                64 - suffix.length()
                                        )
                                ) + suffix;

                        editable.sampleFile = "";
                    }

                    Draft draft = editPreset(
                            parent,
                            w,
                            editable,
                            librarySample(w, selected)
                    );

                    if (draft != null) {
                        saveDraft(
                                w,
                                draft,
                                copy ? null : selected
                        );
                    }
                }

                case "Delete" -> {
                    if (selected == null) {
                        continue;
                    }

                    if (selected.builtIn()) {
                        JOptionPane.showMessageDialog(
                                parent,
                                "Built-in instruments are protected."
                        );

                    } else if (confirm(
                            parent,
                            "Delete '" + selected.name + "'?"
                    )) {
                        delete(w, selected);
                    }
                }
            }
        }
    }

    // =====================================================
    // PROJECT INSTRUMENTS
    // =====================================================

    static int addToProject(
            Workspace w,
            Path dir,
            Song song,
            Preset p
    ) throws IOException {
        validatePreset(p);

        if (song.lanes.length >= Song.MAX_TRACKS) {
            throw new IllegalStateException(
                    "Maximum track count reached."
            );
        }

        String sample = "";

        Path created = null;

        int index = -1;

        try {
            Path source =
                    librarySample(w, p);

            if (source != null) {
                // Each project sample is an independent asset.
                sample = "library-"
                        + UUID.randomUUID()
                        + ".wav";

                Path target =
                        Workspace.sample(dir, sample);

                copySample(source, target);

                created = target;
            }

            index = song.addTrack(p.type);

            applyToLane(
                    p,
                    song.lanes[index],
                    sample,
                    p.id
            );

            song.generate(index);

            return index;

        } catch (IOException | RuntimeException ex) {
            if (index >= 0) {
                song.removeTrack(index);
            }

            if (created != null) {
                try {
                    Files.deleteIfExists(created);

                } catch (IOException cleanup) {
                    ex.addSuppressed(cleanup);
                }
            }

            throw ex;
        }
    }

    static Preset editLane(
            Component parent,
            Workspace w,
            Path dir,
            Song.Lane lane
    ) throws Exception {
        Preset working = fromLane(lane);

        working.id =
                UUID.randomUUID().toString();

        Path old = lane.sample.isEmpty()
                ? null
                : Workspace.sample(
                dir,
                lane.sample
        );

        Draft draft = editPreset(
                parent,
                w,
                working,
                old
        );

        if (draft == null) {
            return null;
        }

        Preset edited = draft.preset;

        edited.sampleFile = "";

        if (draft.source != null) {
            if (old != null
                    && old.toAbsolutePath()
                    .normalize()
                    .equals(
                            draft.source.toAbsolutePath()
                                    .normalize()
                    )) {

                // Preserve an unchanged sample reference.
                edited.sampleFile = lane.sample;

            } else {
                edited.sampleFile =
                        "sample-"
                                + UUID.randomUUID()
                                + ".wav";

                copySample(
                        draft.source,
                        Workspace.sample(
                                dir,
                                edited.sampleFile
                        )
                );
            }
        }

        edited.id =
                Song.libraryIdFor(lane.presetId);

        return edited;
    }

    static void applyToLane(
            Preset p,
            Song.Lane lane,
            String projectSample,
            String libraryId
    ) {
        lane.type = p.type;
        lane.name = p.name;

        lane.soundEngine = p.soundEngine;
        lane.waveform = p.waveform;

        lane.sub = p.sub;
        lane.detune = p.detune;
        lane.modulation = p.modulation;

        lane.attack = p.attack;
        lane.decay = p.decay;
        lane.sustain = p.sustain;
        lane.release = p.release;

        lane.gain = p.gain;
        lane.pan = p.pan;

        lane.cutoff = p.cutoff;
        lane.resonance = p.resonance;
        lane.drive = p.drive;

        lane.sampleRootMidi = p.sampleRootMidi;

        lane.rule = p.rule;
        lane.density = p.density;

        lane.sample = projectSample == null
                ? ""
                : projectSample;

        lane.presetId = libraryId == null
                ? ""
                : libraryId;
    }

    // =====================================================
    // INSTRUMENT DESIGNER
    // =====================================================

    private record Draft(
            Preset preset,
            Path source
    ) {}

    private static Draft editPreset(
            Component parent,
            Workspace w,
            Preset original,
            Path initialSource
    ) throws Exception {
        JTextField name =
                new JTextField(original.name, 24);

        JComboBox<String> role =
                combo(Song.TRACKS, original.type);

        JComboBox<String> engine =
                combo(
                        Song.SOUND_ENGINES,
                        original.soundEngine
                );

        JComboBox<String> waveform =
                combo(
                        Song.WAVEFORMS,
                        original.waveform
                );

        JComboBox<String> rule =
                combo(Song.RULES, original.rule);

        JSpinner density =
                number(original.density, 1, 16);

        JSpinner root =
                number(original.sampleRootMidi, 24, 96);

        JSlider sub = slider(original.sub);
        JSlider detune = slider(original.detune);

        JSlider modulation =
                slider(original.modulation);

        JSlider attack = slider(original.attack);
        JSlider decay = slider(original.decay);

        JSlider sustain =
                slider(original.sustain);

        JSlider release =
                slider(original.release);

        JSlider cutoff =
                slider(
                        cutoffToSlider(original.cutoff)
                );

        JSlider resonance =
                slider(original.resonance);

        JSlider drive = slider(original.drive);
        JSlider gain = slider(original.gain);

        JSlider pan =
                new JSlider(
                        -100, 100, original.pan
                );

        Path[] source = {initialSource};

        JLabel sample = new JLabel();

        sample.putClientProperty(
                "html.disable",
                Boolean.TRUE
        );

        sample.setText(
                initialSource == null
                        ? "Synthesizer"
                        : initialSource.getFileName()
                        .toString()
        );

        JLabel status =
                new JLabel(
                        "Audition the current settings."
                );

        JButton[] preview = new JButton[1];

        JPanel sampleButtons =
                new JPanel(
                        new FlowLayout(FlowLayout.LEFT)
                );

        sampleButtons.add(
                button("Import WAV", () -> {
                    JFileChooser chooser =
                            new JFileChooser();

                    chooser.setFileFilter(
                            new FileNameExtensionFilter(
                                    "WAV audio",
                                    "wav"
                            )
                    );

                    if (chooser.showOpenDialog(parent)
                            != JFileChooser.APPROVE_OPTION) {
                        return;
                    }

                    Path chosen =
                            chooser.getSelectedFile()
                                    .toPath();

                    if (!Files.isRegularFile(
                            chosen, NOFOLLOW_LINKS
                    ) || Files.size(chosen)
                            > MAX_SAMPLE_BYTES) {

                        throw new IOException(
                                "Invalid or oversized sample file."
                        );
                    }

                    stopPreview();

                    preview[0].setText("▶ Preview");

                    source[0] = chosen;

                    sample.setText(
                            chosen.getFileName()
                                    .toString()
                    );

                    status.setText(
                            "Sample selected; preview to audition it."
                    );
                })
        );

        sampleButtons.add(
                button("Use synthesizer", () -> {
                    stopPreview();

                    preview[0].setText("▶ Preview");

                    source[0] = null;

                    sample.setText("Synthesizer");

                    status.setText(
                            "Synthesizer selected."
                    );
                })
        );

        JTabbedPane tabs = new JTabbedPane();

        JPanel sound = fields();

        field(sound, "Sound engine", engine);
        field(sound, "Oscillator", waveform);

        sliderField(
                sound, "Sub oscillator",
                sub, v -> v + "%"
        );

        sliderField(
                sound, "Detune",
                detune, v -> v + "%"
        );

        sliderField(
                sound, "Modulation",
                modulation, v -> v + "%"
        );

        sliderField(
                sound, "Cutoff",
                cutoff, v -> sliderToCutoff(v) + " Hz"
        );

        sliderField(
                sound, "Resonance",
                resonance, v -> v + "%"
        );

        sliderField(
                sound, "Drive",
                drive, v -> v + "%"
        );

        tabs.addTab("Sound", sound);

        JPanel envelope = fields();

        sliderField(
                envelope, "Attack",
                attack, v -> v + "%"
        );

        sliderField(
                envelope, "Decay",
                decay, v -> v + "%"
        );

        sliderField(
                envelope, "Sustain",
                sustain, v -> v + "%"
        );

        sliderField(
                envelope, "Release",
                release, v -> v + "%"
        );

        tabs.addTab("Envelope", envelope);

        JPanel pattern = fields();

        field(pattern, "Pattern role", role);
        field(pattern, "Pattern behaviour", rule);
        field(pattern, "Density", density);
        field(pattern, "Sample root MIDI", root);

        tabs.addTab("Pattern", pattern);

        JPanel mix = fields();

        sliderField(
                mix, "Track level",
                gain, v -> v + "%"
        );

        sliderField(
                mix,
                "Pan",
                pan,
                v -> v == 0
                        ? "Centre"
                        : v < 0
                        ? "L " + -v
                        : "R " + v
        );

        field(mix, "Sound source", sampleButtons);
        field(mix, "Selected sample", sample);

        tabs.addTab("Level & sample", mix);

        java.util.function.Supplier<Preset> collect =
                () -> {
                    Preset p = original.copy();

                    p.name =
                            name.getText().strip();

                    p.type =
                            role.getSelectedIndex();

                    p.soundEngine =
                            engine.getSelectedIndex();

                    p.waveform =
                            waveform.getSelectedIndex();

                    p.sub = sub.getValue();
                    p.detune = detune.getValue();

                    p.modulation =
                            modulation.getValue();

                    p.attack = attack.getValue();
                    p.decay = decay.getValue();
                    p.sustain = sustain.getValue();
                    p.release = release.getValue();

                    p.gain = gain.getValue();
                    p.pan = pan.getValue();

                    // Do not quantize an existing cutoff
                    // when the user has not moved its slider.
                    p.cutoff =
                            cutoff.getValue()
                                    == cutoffToSlider(
                                    original.cutoff
                            )
                                    ? original.cutoff
                                    : sliderToCutoff(
                                    cutoff.getValue()
                            );

                    p.resonance =
                            resonance.getValue();

                    p.drive = drive.getValue();

                    p.rule =
                            rule.getSelectedIndex();

                    p.density =
                            (int) density.getValue();

                    p.sampleRootMidi =
                            (int) root.getValue();

                    p.sampleFile = "";

                    return p;
                };

        preview[0] = button(
                "▶ Preview",
                () -> {
                    if (activePreview != null) {
                        stopPreview();

                        preview[0].setText("▶ Preview");

                        status.setText(
                                "Preview stopped."
                        );

                        return;
                    }

                    density.commitEdit();
                    root.commitEdit();

                    Preset p = collect.get();

                    validatePreset(p);

                    startPreview(
                            w,
                            p,
                            source[0],
                            status,
                            preview[0]
                    );
                }
        );

        JPanel content =
                new JPanel(
                        new BorderLayout(8, 8)
                );

        JPanel header =
                new JPanel(
                        new BorderLayout(8, 4)
                );

        header.add(name, BorderLayout.CENTER);

        header.add(
                preview[0],
                BorderLayout.EAST
        );

        header.add(
                status,
                BorderLayout.SOUTH
        );

        content.add(
                header,
                BorderLayout.NORTH
        );

        content.add(
                tabs,
                BorderLayout.CENTER
        );

        content.setPreferredSize(
                new Dimension(680, 360)
        );

        try {
            while (JOptionPane.showConfirmDialog(
                    parent,
                    content,
                    "Design instrument",
                    JOptionPane.OK_CANCEL_OPTION,
                    JOptionPane.PLAIN_MESSAGE
            ) == JOptionPane.OK_OPTION) {

                stopPreview();

                preview[0].setText("▶ Preview");

                try {
                    density.commitEdit();
                    root.commitEdit();

                    Preset p = collect.get();

                    validatePreset(p);

                    return new Draft(
                            p,
                            source[0]
                    );

                } catch (Exception ex) {
                    error(parent, ex);
                }
            }

            return null;

        } finally {
            stopPreview();
        }
    }

    // =====================================================
    // EDITOR COMPONENTS
    // =====================================================

    private static JComboBox<String> combo(
            String[] values,
            int index
    ) {
        JComboBox<String> c =
                new JComboBox<>(values);

        c.setSelectedIndex(index);

        return c;
    }

    private static JPanel fields() {
        JPanel p = new JPanel(
                new GridLayout(0, 2, 10, 8)
        );

        p.setBorder(
                new EmptyBorder(12, 12, 12, 12)
        );

        return p;
    }

    private static JSlider slider(int value) {
        return new JSlider(0, 100, value);
    }

    private static void field(
            JPanel panel,
            String title,
            JComponent value
    ) {
        panel.add(new JLabel(title));
        panel.add(value);
    }

    private static void sliderField(
            JPanel panel,
            String title,
            JSlider slider,
            IntFunction<String> format
    ) {
        JPanel row = new JPanel(
                new BorderLayout(6, 0)
        );

        JLabel value = new JLabel(
                format.apply(slider.getValue())
        );

        slider.addChangeListener(
                e -> value.setText(
                        format.apply(
                                slider.getValue()
                        )
                )
        );

        row.add(slider, BorderLayout.CENTER);
        row.add(value, BorderLayout.EAST);

        field(panel, title, row);
    }

    private static int sliderToCutoff(int value) {
        return (int) Math.round(
                80 * Math.pow(
                        18000.0 / 80,
                        value / 100.0
                )
        );
    }

    private static int cutoffToSlider(int hz) {
        return (int) Math.round(
                100 * Math.log(hz / 80.0)
                        / Math.log(18000.0 / 80)
        );
    }

    // =====================================================
    // ASYNCHRONOUS INSTRUMENT PREVIEW
    // =====================================================

    private static final class Preview {
        final AtomicBoolean cancelled =
                new AtomicBoolean();

        Future<?> task;
    }

    private static void stopPreview() {
        Preview job = activePreview;

        activePreview = null;

        if (job != null) {
            job.cancelled.set(true);

            if (job.task != null) {
                job.task.cancel(true);
            }
        }
    }

    private static void startPreview(
            Workspace w,
            Preset p,
            Path source,
            JLabel status,
            JButton button
    ) {
        stopPreview();

        Preview job = new Preview();

        activePreview = job;

        button.setText("■ Stop");

        status.setText(
                "Preparing preview…"
        );

        job.task = PREVIEWS.submit(() -> {
            Path dir = null;

            String result = "Preview finished.";

            try {
                dir = Files.createTempDirectory(
                        w.trackLibrary,
                        ".preview-"
                );

                Files.createDirectory(
                        dir.resolve("Samples")
                );

                if (source != null) {
                    copySample(
                            source,
                            Workspace.sample(
                                    dir,
                                    "preview.wav"
                            )
                    );
                }

                Song s = Song.empty(
                        "Instrument preview",
                        1,
                        false
                );

                s.bpm = 120;
                s.key = 0;
                s.masterGain = 100;
                s.delay = 0;
                s.reverb = 0;
                s.swing = 0;

                Song.Lane lane =
                        new Song.Lane(1, p.type);

                s.lanes = new Song.Lane[]{lane};

                applyToLane(
                        p,
                        lane,
                        source == null
                                ? ""
                                : "preview.wav",
                        p.id
                );

                lane.setStep(0, 1, 100, 4);

                Audio.play(
                        s,
                        dir,
                        false,
                        job.cancelled,
                        null
                );

            } catch (Exception ex) {
                result =
                        job.cancelled.get()
                                || Thread.currentThread()
                                .isInterrupted()
                                ? "Preview stopped."
                                : "Preview unavailable: "
                                + ex.getMessage();

            } finally {
                if (dir != null) {
                    try (var paths = Files.walk(dir)) {
                        for (Path path : paths
                                .sorted(
                                        Comparator.reverseOrder()
                                )
                                .toList()) {

                            Files.deleteIfExists(path);
                        }

                    } catch (IOException ex) {
                        LOG.log(
                                System.Logger.Level.WARNING,
                                "Preview cleanup failed",
                                ex
                        );
                    }
                }

                String message = result;

                SwingUtilities.invokeLater(() -> {
                    if (activePreview != job) {
                        return;
                    }

                    activePreview = null;

                    button.setText("▶ Preview");

                    status.setText(message);
                });
            }
        });
    }

    // =====================================================
    // VALIDATION
    // =====================================================

    private static void validatePreset(
            Preset p
    ) throws IOException {
        if (p == null
                || p.id == null
                || !p.id.matches(
                "[a-zA-Z0-9_-]{8,80}"
        )) {
            throw new IOException(
                    "Invalid instrument ID."
            );
        }

        if (p.type < 0
                || p.type >= Song.TRACKS.length) {
            throw new IOException(
                    "Invalid instrument role."
            );
        }

        if (p.sampleFile == null) {
            throw new IOException(
                    "Invalid sample reference."
            );
        }

        Song s = Song.empty(
                "Instrument validation",
                1,
                false
        );

        s.lanes = new Song.Lane[]{
                new Song.Lane(1, p.type)
        };

        applyToLane(
                p,
                s.lanes[0],
                p.sampleFile,
                p.id
        );

        Workspace.validate(s);
    }

    private static Path librarySample(
            Workspace w,
            Preset p
    ) throws IOException {
        if (p.sampleFile.isEmpty()) {
            return null;
        }

        String file = p.sampleFile;

        if (!file.equals(p.id + ".wav")
                && !file.matches(
                java.util.regex.Pattern.quote(p.id)
                        + "-[0-9a-fA-F-]{36}[.]wav"
        )) {
            throw new IOException(
                    "Invalid instrument sample reference."
            );
        }

        Path path =
                w.trackLibrary.resolve(file);

        if (!Files.isRegularFile(
                path, NOFOLLOW_LINKS
        )) {
            throw new IOException(
                    "Missing instrument sample: " + file
            );
        }

        return path;
    }

    // =====================================================
    // SAFE SAMPLE COPYING
    // =====================================================

    private static void copySample(
            Path source,
            Path target
    ) throws IOException {
        if (!Files.isRegularFile(
                source,
                NOFOLLOW_LINKS
        )) {
            throw new IOException(
                    "Missing or invalid WAV: " + source
            );
        }

        Path temp = Files.createTempFile(
                target.getParent(),
                "sample-",
                ".tmp"
        );

        try {
            try (InputStream in =
                         Files.newInputStream(
                                 source,
                                 NOFOLLOW_LINKS
                         );

                 OutputStream out =
                         Files.newOutputStream(temp)) {

                byte[] b = new byte[65536];

                long total = 0;

                for (int n;
                     (n = in.read(b)) >= 0;) {

                    if (Thread.currentThread()
                            .isInterrupted()) {

                        throw new InterruptedIOException(
                                "Sample copy cancelled."
                        );
                    }

                    total += n;

                    if (total > MAX_SAMPLE_BYTES) {
                        throw new IOException(
                                "WAV exceeds 64 MiB."
                        );
                    }

                    out.write(b, 0, n);
                }
            }

            try {
                Audio.read(temp);

            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();

                throw new InterruptedIOException(
                        "Sample validation cancelled."
                );

            } catch (Exception ex) {
                throw new IOException(
                        "Invalid WAV sample: "
                                + ex.getMessage(),
                        ex
                );
            }

            // Deliberately do not use REPLACE_EXISTING.
            // Existing sample assets must not be overwritten.
            Files.move(temp, target);

        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // =====================================================
    // TRANSACTIONAL PRESET EDITS
    // =====================================================

    private static void saveDraft(
            Workspace w,
            Draft draft,
            Preset old
    ) throws IOException {
        Preset p = draft.preset;

        Path previous = old == null
                ? null
                : librarySample(w, old);

        Path created = null;

        p.sampleFile = "";

        try {
            if (draft.source != null) {
                if (previous != null
                        && previous.toAbsolutePath()
                        .normalize()
                        .equals(
                                draft.source.toAbsolutePath()
                                        .normalize()
                        )) {

                    p.sampleFile = old.sampleFile;

                } else {
                    p.sampleFile =
                            p.id
                                    + "-"
                                    + UUID.randomUUID()
                                    + ".wav";

                    Path target =
                            w.trackLibrary.resolve(
                                    p.sampleFile
                            );

                    copySample(
                            draft.source,
                            target
                    );

                    created = target;
                }
            }

            // Commit metadata only after its sample is ready.
            save(w, p);

        } catch (IOException | RuntimeException ex) {
            if (created != null) {
                try {
                    Files.deleteIfExists(created);

                } catch (IOException cleanup) {
                    ex.addSuppressed(cleanup);
                }
            }

            throw ex;
        }

        // Remove the previous sample only after a successful
        // metadata commit.
        if (previous != null
                && !previous.getFileName()
                .toString()
                .equals(p.sampleFile)) {

            cleanup(previous);
        }
    }

    private static void cleanup(Path path) {
        try {
            Files.deleteIfExists(path);

        } catch (IOException ex) {
            LOG.log(
                    System.Logger.Level.WARNING,
                    "Unused sample retained: " + path,
                    ex
            );
        }
    }

    // =====================================================
    // PRESET PERSISTENCE
    // =====================================================

    private static void save(
            Workspace w,
            Preset p
    ) throws IOException {
        validatePreset(p);

        if (p.builtIn()) {
            throw new IOException(
                    "Built-in instruments are read-only."
            );
        }

        librarySample(w, p);

        Properties a = new Properties();

        a.setProperty(
                "format",
                p.sampleFile.isEmpty()
                        || p.sampleFile.equals(
                        p.id + ".wav"
                )
                        ? "2"
                        : "3"
        );

        a.setProperty("id", p.id);
        a.setProperty("name", p.name);

        a.setProperty(
                "type",
                Integer.toString(p.type)
        );

        a.setProperty(
                "sound",
                p.soundEngine
                        + " " + p.waveform
                        + " " + p.sub
                        + " " + p.detune
                        + " " + p.modulation
                        + " " + p.attack
                        + " " + p.decay
                        + " " + p.sustain
                        + " " + p.release
        );

        a.setProperty(
                "gain",
                Integer.toString(p.gain)
        );

        a.setProperty(
                "pan",
                Integer.toString(p.pan)
        );

        a.setProperty(
                "cutoff",
                Integer.toString(p.cutoff)
        );

        a.setProperty(
                "resonance",
                Integer.toString(p.resonance)
        );

        a.setProperty(
                "drive",
                Integer.toString(p.drive)
        );

        a.setProperty(
                "sampleRootMidi",
                Integer.toString(p.sampleRootMidi)
        );

        a.setProperty(
                "rule",
                Integer.toString(p.rule)
        );

        a.setProperty(
                "density",
                Integer.toString(p.density)
        );

        a.setProperty(
                "sampleFile",
                p.sampleFile
        );

        Path target =
                w.trackLibrary.resolve(
                        p.id + ".track"
                );

        if (Files.isSymbolicLink(target)) {
            throw new IOException(
                    "Invalid instrument path."
            );
        }

        Path temp = Files.createTempFile(
                w.trackLibrary,
                "preset-",
                ".tmp"
        );

        try {
            try (FileOutputStream out =
                         new FileOutputStream(
                                 temp.toFile()
                         )) {

                a.store(
                        out,
                        "RaveOS instrument preset"
                );

                out.getFD().sync();
            }

            Workspace.replace(temp, target);

        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static Preset load(
            Workspace w,
            Path file
    ) throws IOException {
        if (!Files.isRegularFile(
                file, NOFOLLOW_LINKS
        )) {
            throw new IOException(
                    "Invalid preset file."
            );
        }

        Properties a = new Properties();

        try (InputStream in =
                     Files.newInputStream(
                             file,
                             NOFOLLOW_LINKS
                     )) {

            byte[] data = in.readNBytes(
                    MAX_PRESET_BYTES + 1
            );

            if (data.length > MAX_PRESET_BYTES) {
                throw new IOException(
                        "Preset too large."
                );
            }

            a.load(
                    new ByteArrayInputStream(data)
            );

        } catch (IllegalArgumentException ex) {
            throw new IOException(
                    "Malformed instrument preset.",
                    ex
            );
        }

        int version =
                parse(a, "format", 1, 3);

        String id = required(a, "id");

        if (!id.matches("[a-zA-Z0-9_-]{8,80}")
                || id.startsWith("builtin-")
                || !file.getFileName()
                .toString()
                .equals(id + ".track")) {

            throw new IOException(
                    "Invalid custom instrument ID."
            );
        }

        Preset p = fromLane(
                new Song.Lane(
                        1,
                        parse(
                                a,
                                "type",
                                0,
                                Song.TRACKS.length - 1
                        )
                )
        );

        p.id = id;

        p.name = required(a, "name");

        if (version >= 2) {
            String[] s = required(a, "sound")
                    .trim()
                    .split("\\s+");

            if (s.length != 9) {
                throw new IOException(
                        "Invalid sound fields."
                );
            }

            p.soundEngine = parseInt(
                    s[0],
                    0,
                    Song.SOUND_ENGINES.length - 1
            );

            p.waveform = parseInt(
                    s[1],
                    0,
                    Song.WAVEFORMS.length - 1
            );

            p.sub = parseInt(s[2], 0, 100);
            p.detune = parseInt(s[3], 0, 100);
            p.modulation = parseInt(s[4], 0, 100);

            p.attack = parseInt(s[5], 0, 100);
            p.decay = parseInt(s[6], 0, 100);
            p.sustain = parseInt(s[7], 0, 100);
            p.release = parseInt(s[8], 0, 100);
        }

        p.gain = parse(
                a, "gain", 0, 100
        );

        p.pan = parse(
                a, "pan", -100, 100
        );

        p.cutoff = parse(
                a, "cutoff", 80, 18000
        );

        p.resonance = parse(
                a, "resonance", 0, 100
        );

        p.drive = parse(
                a, "drive", 0, 100
        );

        p.sampleRootMidi = parse(
                a, "sampleRootMidi", 24, 96
        );

        p.rule = parse(
                a,
                "rule",
                0,
                Song.RULES.length - 1
        );

        p.density = parse(
                a, "density", 1, 16
        );

        p.sampleFile = a.getProperty(
                "sampleFile",
                ""
        );

        if (version < 3
                && !p.sampleFile.isEmpty()
                && !p.sampleFile.equals(
                id + ".wav"
        )) {
            throw new IOException(
                    "Invalid legacy sample reference."
            );
        }

        validatePreset(p);

        librarySample(w, p);

        return p;
    }

    private static void delete(
            Workspace w,
            Preset p
    ) throws IOException {
        if (p.builtIn()) {
            throw new IOException(
                    "Built-in instruments are protected."
            );
        }

        Path sample = librarySample(w, p);

        Files.deleteIfExists(
                w.trackLibrary.resolve(
                        p.id + ".track"
                )
        );

        if (sample != null) {
            cleanup(sample);
        }
    }

    private static String required(
            Properties p,
            String key
    ) throws IOException {
        String value = p.getProperty(key);

        if (value == null) {
            throw new IOException(
                    "Missing setting: " + key
            );
        }

        return value;
    }

    private static int parse(
            Properties p,
            String key,
            int min,
            int max
    ) throws IOException {
        return parseInt(
                required(p, key),
                min,
                max
        );
    }

    private static int parseInt(
            String value,
            int min,
            int max
    ) throws IOException {
        try {
            int n = Integer.parseInt(
                    value.trim()
            );

            if (n < min || n > max) {
                throw new IOException(
                        "Instrument setting out of range."
                );
            }

            return n;

        } catch (NumberFormatException ex) {
            throw new IOException(
                    "Invalid numeric setting.",
                    ex
            );
        }
    }
}
