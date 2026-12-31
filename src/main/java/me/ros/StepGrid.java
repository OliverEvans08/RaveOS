package me.ros;

import javax.swing.*;
import java.awt.*;

import static me.ros.Ui.*;

final class StepGrid extends JPanel {

    private static final int STEP =
            Project.STEP;

    private final Project project;

    private final Project.Track track;

    private final Project.Pattern pattern;

    private final Runnable changed;

    private final JSpinner bar;
    private final JSpinner pitch;
    private final JSpinner velocity;
    private final JSpinner gate;

    private final JLabel pitchName =
            new JLabel();

    private final JToggleButton[] steps =
            new JToggleButton[16];

    StepGrid(
            Project project,
            Project.Track track,
            Project.Pattern pattern,
            Runnable changed
    ) {
        super(
                new BorderLayout(8, 8)
        );

        this.project = project;
        this.track = track;
        this.pattern = pattern;
        this.changed = changed;

        int bars = pattern == null

                ? 1

                : (pattern.length + 16 * STEP - 1)
                / (16 * STEP);

        bar = spinner(
                1,
                1,
                bars
        );

        int initial = track == null

                ? 60

                : switch (track.type) {

            case 0 -> 36;
            case 1 -> 39;
            case 2 -> 42;
            case 3 -> 46;

            case 4 -> 36 + project.key;
            case 5 -> 48 + project.key;

            default -> 60 + project.key;
        };

        pitch = spinner(
                initial,
                0,
                127
        );

        velocity = spinner(
                100,
                1,
                127
        );

        gate = spinner(
                STEP,
                1,
                Project.MAX
        );

        if (pattern == null || track == null) {

            add(
                    new JLabel(
                            "Select a track and pattern to edit its steps."
                    ),
                    BorderLayout.NORTH
            );

            return;
        }

        add(
                row(
                        new JLabel("Bar"),
                        bar,

                        new JLabel("Pitch"),
                        pitch,
                        pitchName,

                        new JLabel("Velocity"),
                        velocity,

                        new JLabel("Gate (ticks)"),
                        gate,

                        button(
                                "Generate pattern",
                                this::generate
                        )
                ),
                BorderLayout.NORTH
        );

        JPanel grid = new JPanel(
                new GridLayout(2, 8, 4, 4)
        );

        for (int i = 0; i < 16; i++) {

            final int index = i;

            steps[i] = new JToggleButton(
                    Integer.toString(i + 1)
            );

            steps[i].addActionListener(
                    e -> toggle(index)
            );

            grid.add(steps[i]);
        }

        JPanel body = new JPanel(
                new BorderLayout(4, 12)
        );

        body.add(
                grid,
                BorderLayout.NORTH
        );

        body.add(
                label(
                        "Toggle notes on the selected pitch. "
                                + "Other pitches and off-grid notes stay intact.",
                        12,
                        DIM
                ),
                BorderLayout.CENTER
        );

        add(
                body,
                BorderLayout.CENTER
        );

        bar.addChangeListener(
                e -> refresh()
        );

        pitch.addChangeListener(
                e -> refresh()
        );

        addHierarchyListener(e -> {

            if (isShowing()) {
                refresh();
            }
        });

        refresh();
    }

    private static JSpinner spinner(
            int n,
            int lo,
            int hi
    ) {
        return new JSpinner(
                new SpinnerNumberModel(
                        n,
                        lo,
                        hi,
                        1
                )
        );
    }

    private static int value(JSpinner s) {

        return ((Number) s.getValue())
                .intValue();
    }

    private int at(int i) {

        return (
                (value(bar) - 1) * 16 + i
        ) * STEP;
    }

    // =====================================================
    // SHARED PATTERN DISPLAY
    // =====================================================

    private void refresh() {

        if (pattern == null || track == null) {
            return;
        }

        int midi = value(pitch);

        pitchName.setText(
                Song.noteName(midi)
        );

        for (int i = 0; i < 16; i++) {

            int tick = at(i);

            boolean active = pattern.notes.stream()
                    .anyMatch(
                            n -> n.at() == tick
                                    && n.pitch() == midi
                    );

            JToggleButton b = steps[i];

            b.setEnabled(
                    tick < pattern.length
            );

            b.setSelected(active);

            b.setBackground(
                    active ? LIME : PANEL
            );

            b.setForeground(
                    active ? BG : TEXT
            );
        }
    }

    // =====================================================
    // SHARED NOTE EDITING
    // =====================================================

    private void toggle(int i) {

        int tick = at(i);

        int midi = value(pitch);

        if (tick >= pattern.length) {
            return;
        }

        boolean removed = pattern.notes.removeIf(

                n -> n.at() == tick
                        && n.pitch() == midi
        );

        if (!removed) {

            if (pattern.notes.size() >= Project.MAX_EVENTS) {

                error(
                        this,
                        new IllegalStateException(
                                "Note limit reached"
                        )
                );

                refresh();

                return;
            }

            pattern.notes.add(
                    new Project.Note(
                            tick,

                            value(gate),

                            midi,

                            value(velocity),

                            false,
                            false,
                            0
                    )
            );
        }

        changed.run();

        refresh();
    }

    // =====================================================
    // ALGORITHMIC PATTERN GENERATION
    // =====================================================

    private void generate() throws Exception {

        if (track.type >= Song.TRACKS.length) {

            throw new IllegalStateException(
                    "This instrument has no step generator."
            );
        }

        JComboBox<String> style =
                new JComboBox<>(Song.STYLES);

        JComboBox<String> rule =
                new JComboBox<>(Song.RULES);

        JSpinner density = spinner(
                6,
                1,
                16
        );

        JPanel form = new JPanel(
                new GridLayout(0, 2, 6, 6)
        );

        form.add(new JLabel("Style"));
        form.add(style);

        form.add(new JLabel("Rule"));
        form.add(rule);

        form.add(new JLabel("Density"));
        form.add(density);

        if (JOptionPane.showConfirmDialog(
                this,
                form,
                "Replace notes in this pattern",
                JOptionPane.OK_CANCEL_OPTION
        ) != JOptionPane.OK_OPTION) {
            return;
        }

        if (!confirm(
                this,
                "Replace all notes in the selected pattern? "
                        + "Repeated clips of this pattern will also change."
        )) {
            return;
        }

        // Song is used only as a temporary generation
        // representation. It is not an active project.

        Song seed = Song.empty(
                "Pattern",

                (pattern.length + STEP - 1)
                        / STEP,

                false
        );

        seed.bpm = Math.clamp(
                project.bpm,
                60,
                220
        );

        seed.key = project.key;

        seed.style = style.getSelectedIndex();

        seed.seed = java.util.concurrent
                .ThreadLocalRandom.current()
                .nextInt();

        int lane = seed.addTrack(
                track.type
        );

        seed.lanes[lane].rule =
                rule.getSelectedIndex();

        seed.lanes[lane].density =
                value(density);

        seed.generate(lane);

        var generated = Project.fromSong(
                        seed,
                        null
                )
                .tracks.get(0)
                .patterns.get(0)
                .notes;

        pattern.notes.clear();

        for (var n : generated) {

            if (n.at() < pattern.length) {

                pattern.notes.add(
                        new Project.Note(
                                n.at(),

                                n.length(),

                                n.pitch(),
                                n.velocity(),
                                n.accent(),
                                n.slide(),
                                0
                        )
                );
            }
        }

        changed.run();

        refresh();
    }
}
