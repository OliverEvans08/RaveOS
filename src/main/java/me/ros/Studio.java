package me.ros;

import javax.swing.*;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.util.ArrayDeque;
import java.util.List;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;

import static me.ros.Ui.*;
import static me.ros.Song.*;
import static java.lang.Math.*;

final class Studio extends JPanel implements Scrollable {
    private static final int HEADER_HEIGHT = 38;
    private static final int TRACK_HEIGHT = 50;
    private static final int TRACK_HEADER_WIDTH = 330;
    private static final int GRID_LEFT = 10;
    private static final int FULL_TRACK_TICKS = 2048;

    private static final Color[] TRACK_COLORS = {
            LIME,
            new Color(0xff946e),
            new Color(0xffcf71),
            new Color(0xe9b66e),
            new Color(0x68dfd2),
            new Color(0x73c9ff),
            new Color(0x9eaaff),
            new Color(0xe7a0f7)
    };

    private final Main app;
    private final Path dir;
    private final Song song;

    private JButton[] names = new JButton[0];
    private JCheckBox[] mutes = new JCheckBox[0];
    private JSlider[] volumes = new JSlider[0];
    private JSlider[] pans = new JSlider[0];

    private final JButton playButton;
    private final JButton loopButton;

    private boolean loopEnabled;

    // Live audio session.
    private Audio.Live live;

    // Transport and playback position.
    private final JSlider positionSlider = new JSlider(0, 0, 0);
    private final JLabel positionLabel = label("", 12, DIM);

    private final Timer transportTimer =
            new Timer(30, e -> pollTransport());

    private int cursorTick;
    private boolean settingPosition;
    private boolean rulerDragging;

    private final JPanel sequencer;
    private JPanel trackSidebar;

    private boolean leftControlDown;

    private int zoomAnchorViewportX = -1;
    private double zoomAnchorTick = Double.NaN;

    private final KeyEventDispatcher keyDispatcher = event -> {
        if (event.getKeyCode() == KeyEvent.VK_CONTROL
                && event.getKeyLocation()
                == KeyEvent.KEY_LOCATION_LEFT) {

            if (event.getID() == KeyEvent.KEY_PRESSED) {
                leftControlDown = true;

            } else if (event.getID() == KeyEvent.KEY_RELEASED) {
                leftControlDown = false;
            }
        }

        return false;
    };

    private final JLabel status = label("Ready", 13, DIM);
    private final JLabel lengthInfo = label("", 12, DIM);
    private final JLabel zoomValue = label("", 12, DIM);

    private final JSpinner bpm;
    private final JSpinner seed;
    private final JSpinner length;

    private final JComboBox<String> styleBox;
    private final JComboBox<String> keyBox;

    private final JSlider masterGain;
    private final JSlider reverb;
    private final JSlider delay;
    private final JSlider swing;
    private final JSlider width;
    private final JSlider zoom;

    private final TimelineGrid timeline;
    private final JScrollPane timelineScroll;

    private int stepWidth = 28;
    private int selectedBar;

    private volatile Thread worker;
    private volatile boolean exporting;

    private boolean dirty;
    private boolean syncing;

    private final Deque<Song> undo = new ArrayDeque<>();
    private final Deque<Song> redo = new ArrayDeque<>();

    private List<List<Project.Note>> clipboard;

    private AtomicBoolean playbackCancelled = new AtomicBoolean();

    private static final Object PREVIEW_LOCK = new Object();

    private static volatile SourceDataLine previewLine;
    private static volatile Thread previewWorker;

    private static volatile AtomicBoolean previewCancelled =
            new AtomicBoolean();

    // =========================================================
    // CONSTRUCTOR
    // =========================================================

    Studio(Main app, Path dir, Song song) {
        super(new BorderLayout(0, 10));

        this.app = app;
        this.dir = dir;
        this.song = song;

        setBorder(new EmptyBorder(12, 16, 12, 16));
        setBackground(BG);

        bpm = number(song.bpm, 60, 220);

        seed = number(
                song.seed,
                Integer.MIN_VALUE,
                Integer.MAX_VALUE
        );

        length = number(
                song.steps(),
                Song.MIN_TICKS,
                Song.MAX_TICKS
        );

        styleBox = new JComboBox<>(STYLES);
        keyBox = new JComboBox<>(KEYS);

        masterGain = new JSlider(0, 100, song.masterGain);
        reverb = new JSlider(0, 100, song.reverb);
        delay = new JSlider(0, 100, song.delay);
        swing = new JSlider(0, 60, song.swing);
        width = new JSlider(0, 150, song.width);
        zoom = new JSlider(0, 100, 55);

        playButton = primary("▶ Play", this::togglePlayback);

        loopButton = button(
                "Loop: Off",
                this::toggleLoop
        );

        updateLoopButton();

        bpm.setPreferredSize(new Dimension(68, 28));
        seed.setPreferredSize(new Dimension(112, 28));
        length.setPreferredSize(new Dimension(82, 28));

        styleBox.setSelectedIndex(song.style);
        keyBox.setSelectedIndex(song.key);

        timeline = new TimelineGrid();

        timelineScroll = new JScrollPane(
                timeline,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED
        );

        timelineScroll.setBorder(new LineBorder(LINE));

        timelineScroll.setPreferredSize(
                new Dimension(
                        950,
                        HEADER_HEIGHT
                                + song.lanes.length * TRACK_HEIGHT
                                + 18
                )
        );

        timelineScroll.getViewport().setBackground(PANEL);

        timelineScroll.getHorizontalScrollBar()
                .setUnitIncrement(64);

        timelineScroll.getHorizontalScrollBar()
                .setBlockIncrement(500);

        // -----------------------------------------------------
        // Playback position slider
        // -----------------------------------------------------

        positionSlider.setOpaque(false);

        positionSlider.setPreferredSize(
                new Dimension(370, 26)
        );

        positionSlider.setMaximum(song.steps() - 1);

        positionSlider.setToolTipText(
                "Drag to seek; release to play from the selected step"
        );

        positionSlider.addChangeListener(e -> {
            if (settingPosition || exporting
                    || (playbackCancelled.get() && worker != null)) {
                return;
            }

            int tick = positionSlider.getValue();

            if (positionSlider.getValueIsAdjusting()) {
                showPosition(tick, true);
            } else {
                seekTo(tick);
            }
        });

        add(buildHeader(), BorderLayout.NORTH);

        sequencer = new JPanel(new BorderLayout(0, 0));

        sequencer.setBackground(PANEL);
        sequencer.setBorder(new LineBorder(LINE));

        trackSidebar = buildTrackSidebar();

        sequencer.add(trackSidebar, BorderLayout.WEST);
        sequencer.add(timelineScroll, BorderLayout.CENTER);

        add(sequencer, BorderLayout.CENTER);

        JPanel footer = block(0);

        footer.add(
                row(label(
                        "Ruler: seek"
                                + "  •  Left-click: draw/erase"
                                + "  •  Drag: paint"
                                + "  •  Right-click: change pitch"
                                + "  •  Mouse wheel: velocity"
                                + "  •  Shift + wheel: note length"
                                + "  •  Left Ctrl + wheel: zoom",
                        12,
                        DIM
                )),
                BorderLayout.CENTER
        );

        footer.add(row(status), BorderLayout.SOUTH);

        add(footer, BorderLayout.SOUTH);

        installShortcuts();

        updateLengthInfo();
        applyZoom();
        refresh();
    }

    @Override
    public void addNotify() {
        super.addNotify();

        KeyboardFocusManager
                .getCurrentKeyboardFocusManager()
                .addKeyEventDispatcher(keyDispatcher);
    }

    @Override
    public void removeNotify() {
        KeyboardFocusManager
                .getCurrentKeyboardFocusManager()
                .removeKeyEventDispatcher(keyDispatcher);

        leftControlDown = false;

        super.removeNotify();
    }

    // =========================================================
    // HEADER AND MASTER CONTROLS
    // =========================================================

    private void togglePlayback() throws Exception {
        if (worker != null) {
            stop();
        } else {
            start(loopEnabled, null);
        }
    }

    private void toggleLoop() {
        loopEnabled = !loopEnabled;

        if (live != null) {
            live.setLoop(loopEnabled);
        }

        updateLoopButton();
    }

    private void updateLoopButton() {
        loopButton.setText(
                loopEnabled ? "Loop: On" : "Loop: Off"
        );

        loopButton.setBackground(
                loopEnabled
                        ? new Color(0x394837)
                        : LINE
        );

        loopButton.setForeground(
                loopEnabled ? LIME : TEXT
        );

        loopButton.setToolTipText(
                "Loop playback "
                        + (loopEnabled ? "enabled" : "disabled")
                        + " · applies during playback"
        );
    }

    private JPanel buildHeader() {
        JPanel header = new JPanel();

        header.setLayout(
                new BoxLayout(header, BoxLayout.Y_AXIS)
        );

        header.setOpaque(false);

        header.add(row(
                button("‹ Projects", () -> {
                    if (leave()) app.home();
                }),

                label("RaveOS  /", 17, LIME),

                label(song.name, 19, TEXT),

                button("Undo", this::undo),

                button("Redo", this::redo),

                button(
                        "Instrument library",
                        () -> TrackLibrary.manage(
                                this, app.workspace
                        )
                ),

                button("Save", this::save)
        ));

        header.add(row(
                playButton,
                loopButton,
                button("Export 24-bit WAV", this::export)
        ));

        // -----------------------------------------------------
        // Transport controls
        // -----------------------------------------------------

        header.add(row(
                button("|◀ Rewind", () -> seekTo(0)),
                label("POSITION", 11, LIME),
                positionSlider,
                positionLabel
        ));

        // -----------------------------------------------------
        // Song settings
        // -----------------------------------------------------

        styleBox.addActionListener(e -> {
            if (syncing) return;

            checkpoint();

            song.style = styleBox.getSelectedIndex();

            changed();
        });

        keyBox.addActionListener(e -> {
            if (syncing) return;

            checkpoint();

            song.key = keyBox.getSelectedIndex();

            changed();
        });

        bpm.addChangeListener(e -> {
            if (syncing) return;

            checkpoint();

            song.bpm = (int) bpm.getValue();

            updateLengthInfo();
            changed();
        });

        seed.addChangeListener(e -> {
            if (syncing) return;

            checkpoint();

            song.seed = (int) seed.getValue();

            changed();
        });

        header.add(row(
                label("STYLE", 11, DIM),
                styleBox,

                label("BPM", 11, DIM),
                bpm,

                label("KEY", 11, DIM),
                keyBox,

                label("SEED", 11, DIM),
                seed
        ));

        length.addChangeListener(e -> {
            if (syncing) return;

            int next = (int) length.getValue();

            if (next != song.steps()) {
                checkpoint();

                song.resize(next);

                selectedBar = Math.min(
                        selectedBar,
                        Math.max(
                                0,
                                (song.steps() - 1)
                                        / TICKS_PER_BAR
                        )
                );

                timeline.updateSize();

                updateLengthInfo();

                changed();
            }
        });

        header.add(row(
                label("LENGTH", 11, LIME),
                length,

                label("steps", 12, DIM),
                lengthInfo,

                button(
                        "Full track · 128 bars",
                        this::makeFullTrack
                ),

                button(
                        "Generate arrangement",
                        () -> generate(false)
                ),

                button(
                        "New variation",
                        () -> generate(true)
                )
        ));

        // -----------------------------------------------------
        // Master mixer
        // -----------------------------------------------------

        configureMasterSlider(
                masterGain,
                value -> song.masterGain = value
        );

        configureMasterSlider(
                reverb,
                value -> song.reverb = value
        );

        configureMasterSlider(
                delay,
                value -> song.delay = value
        );

        configureMasterSlider(
                swing,
                value -> song.swing = value
        );

        configureMasterSlider(
                width,
                value -> song.width = value
        );

        masterGain.setPreferredSize(new Dimension(92, 24));
        reverb.setPreferredSize(new Dimension(92, 24));
        delay.setPreferredSize(new Dimension(92, 24));
        swing.setPreferredSize(new Dimension(92, 24));
        width.setPreferredSize(new Dimension(92, 24));

        header.add(row(
                label("MASTER", 11, LIME),

                label("Level", 11, DIM),
                masterGain,

                label("Reverb", 11, DIM),
                reverb,

                label("Delay", 11, DIM),
                delay,

                label("Swing", 11, DIM),
                swing,

                label("Width", 11, DIM),
                width
        ));

        // -----------------------------------------------------
        // Zoom and arrangement editing
        // -----------------------------------------------------

        zoom.setPreferredSize(new Dimension(150, 24));
        zoom.setOpaque(false);

        zoom.addChangeListener(e -> applyZoom());

        header.add(row(
                label("ZOOM", 11, DIM),
                zoom,
                zoomValue,

                button("Fit song", this::fitGrid),

                button("Copy bar", this::copyBar),

                button("Paste bar", this::pasteBar),

                button("Clear bar", this::clearBar)
        ));

        return header;
    }

    private void configureMasterSlider(
            JSlider slider,
            IntConsumer setter
    ) {
        slider.setOpaque(false);

        bindSlider(slider, setter);
    }

    private void bindSlider(
            JSlider slider,
            IntConsumer setter
    ) {
        boolean[] mouseGesture = {false};

        slider.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (!syncing) checkpoint();

                mouseGesture[0] = true;
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                mouseGesture[0] = false;
            }
        });

        slider.addChangeListener(e -> {
            if (syncing) return;

            if (!mouseGesture[0]) checkpoint();

            setter.accept(slider.getValue());

            changed();
        });
    }

    // =========================================================
    // TRACK SIDEBAR
    // =========================================================

    private JPanel buildTrackSidebar() {
        int sidebarHeight = HEADER_HEIGHT
                + song.lanes.length * TRACK_HEIGHT;

        JPanel sidebar = new JPanel();

        sidebar.setLayout(
                new BoxLayout(sidebar, BoxLayout.Y_AXIS)
        );

        sidebar.setOpaque(true);
        sidebar.setBackground(PANEL);

        sidebar.setPreferredSize(
                new Dimension(
                        TRACK_HEADER_WIDTH,
                        sidebarHeight
                )
        );

        sidebar.setMinimumSize(
                new Dimension(
                        TRACK_HEADER_WIDTH,
                        sidebarHeight
                )
        );

        JPanel heading = new JPanel(
                new FlowLayout(FlowLayout.LEFT, 7, 5)
        );

        heading.setOpaque(true);
        heading.setBackground(PANEL);

        heading.setPreferredSize(
                new Dimension(
                        TRACK_HEADER_WIDTH,
                        HEADER_HEIGHT
                )
        );

        heading.setMinimumSize(
                new Dimension(
                        TRACK_HEADER_WIDTH,
                        HEADER_HEIGHT
                )
        );

        heading.setMaximumSize(
                new Dimension(
                        TRACK_HEADER_WIDTH,
                        HEADER_HEIGHT
                )
        );

        heading.add(label("TRACK", 10, DIM));
        heading.add(label("MUTE", 10, DIM));
        heading.add(label("LEVEL", 10, DIM));
        heading.add(label("PAN", 10, DIM));

        heading.add(
                button("+ Add track", this::addTrack)
        );

        sidebar.add(heading);

        names = new JButton[song.lanes.length];
        mutes = new JCheckBox[song.lanes.length];
        volumes = new JSlider[song.lanes.length];
        pans = new JSlider[song.lanes.length];

        for (int i = 0; i < song.lanes.length; i++) {
            final int laneIndex = i;

            Song.Lane lane = song.lanes[i];

            String trackName = lane.name;

            JPanel trackRow = new JPanel(
                    new FlowLayout(FlowLayout.LEFT, 5, 8)
            );

            trackRow.setOpaque(true);

            trackRow.setBackground(
                    i % 2 == 0
                            ? new Color(0x1d2029)
                            : new Color(0x20232d)
            );

            trackRow.setPreferredSize(
                    new Dimension(
                            TRACK_HEADER_WIDTH,
                            TRACK_HEIGHT
                    )
            );

            trackRow.setMinimumSize(
                    new Dimension(
                            TRACK_HEADER_WIDTH,
                            TRACK_HEIGHT
                    )
            );

            trackRow.setMaximumSize(
                    new Dimension(
                            TRACK_HEADER_WIDTH,
                            TRACK_HEIGHT
                    )
            );

            // Clicking a track now opens its instrument actions.
            names[i] = button(
                    trackName
                            + (lane.sample.isEmpty()
                            ? "  ›"
                            : "  WAV"),

                    () -> trackActions(laneIndex)
            );

            names[i].setPreferredSize(
                    new Dimension(100, 31)
            );

            names[i].setHorizontalAlignment(
                    SwingConstants.LEFT
            );

            names[i].setForeground(
                    TRACK_COLORS[lane.type]
            );

            // Also provide a direct right-click menu.
            JPopupMenu instrumentMenu = new JPopupMenu();

            JMenuItem editItem = new JMenuItem("Edit sound");

            editItem.addActionListener(
                    e -> attempt(
                            this,
                            () -> edit(laneIndex)
                    )
            );

            JMenuItem swapItem =
                    new JMenuItem("Swap instrument");

            swapItem.addActionListener(
                    e -> attempt(
                            this,
                            () -> swapInstrument(laneIndex)
                    )
            );

            instrumentMenu.add(editItem);
            instrumentMenu.add(swapItem);

            names[i].setComponentPopupMenu(instrumentMenu);

            trackRow.add(names[i]);

            JButton remove = button(
                    "×",
                    () -> removeTrack(laneIndex)
            );

            remove.setPreferredSize(
                    new Dimension(27, 31)
            );

            remove.setBorder(
                    new EmptyBorder(4, 6, 4, 6)
            );

            remove.setToolTipText(
                    "Remove " + trackName + " track"
            );

            trackRow.add(remove);

            // -------------------------------------------------
            // Live mute
            // -------------------------------------------------

            JCheckBox mute = new JCheckBox();

            mutes[i] = mute;

            mute.setSelected(lane.mute);
            mute.setOpaque(false);

            mute.setToolTipText("Mute " + trackName);

            mute.addActionListener(e -> {
                if (syncing) return;

                checkpoint();

                lane.mute = mute.isSelected();

                timeline.repaint();

                changed();
            });

            trackRow.add(mute);

            // -------------------------------------------------
            // Live volume
            // -------------------------------------------------

            volumes[i] = new JSlider(
                    0, 100, lane.gain
            );

            volumes[i].setPreferredSize(
                    new Dimension(70, 25)
            );

            volumes[i].setOpaque(false);

            volumes[i].setToolTipText(
                    trackName + " volume"
            );

            bindSlider(
                    volumes[i],
                    value -> lane.gain = value
            );

            trackRow.add(volumes[i]);

            // -------------------------------------------------
            // Live pan
            // -------------------------------------------------

            pans[i] = new JSlider(
                    -100, 100, lane.pan
            );

            pans[i].setPreferredSize(
                    new Dimension(70, 25)
            );

            pans[i].setOpaque(false);

            pans[i].setToolTipText(
                    trackName + " pan"
            );

            bindSlider(
                    pans[i],
                    value -> lane.pan = value
            );

            trackRow.add(pans[i]);

            sidebar.add(trackRow);
        }

        return sidebar;
    }

    private void rebuildTrackSidebar() {
        if (trackSidebar != null) {
            sequencer.remove(trackSidebar);
        }

        trackSidebar = buildTrackSidebar();

        sequencer.add(
                trackSidebar,
                BorderLayout.WEST
        );

        int height = HEADER_HEIGHT
                + song.lanes.length * TRACK_HEIGHT;

        timelineScroll.setPreferredSize(
                new Dimension(950, height + 18)
        );

        timeline.updateSize();

        timelineScroll.revalidate();
        sequencer.revalidate();
        sequencer.repaint();
    }

    private void addTrack() throws Exception {
        if (song.lanes.length >= Song.MAX_TRACKS) {
            throw new IllegalStateException(
                    "A song can contain up to "
                            + Song.MAX_TRACKS
                            + " tracks."
            );
        }

        TrackLibrary.Preset preset =
                TrackLibrary.choose(
                        this,
                        app.workspace
                );

        if (preset == null) return;

        checkpoint();

        int index = TrackLibrary.addToProject(
                app.workspace,
                dir,
                song,
                preset
        );

        clearClipboard();

        rebuildTrackSidebar();

        refresh();

        changed(true);

        status.setText(
                "Added " + preset.name
                        + " · unsaved changes"
        );

        previewFirstNote(index);
    }

    private void removeTrack(int index) throws Exception {
        if (index < 0 || index >= song.lanes.length) {
            return;
        }

        String trackName = song.lanes[index].name;

        if (!confirm(
                this,
                "Remove this " + trackName
                        + " track and all its notes?"
        )) {
            return;
        }

        checkpoint();

        stopPreview();

        song.removeTrack(index);

        clearClipboard();

        rebuildTrackSidebar();

        refresh();

        changed(true);

        status.setText(
                "Removed " + trackName
                        + " track · unsaved changes"
        );
    }

    // =========================================================
    // TRACK INSTRUMENT ACTIONS
    // =========================================================

    private void trackActions(int index) throws Exception {
        if (index < 0 || index >= song.lanes.length) {
            return;
        }

        Song.Lane lane = song.lanes[index];

        Object[] options = {
                "Edit sound",
                "Swap instrument",
                "Cancel"
        };

        int choice = JOptionPane.showOptionDialog(
                this,

                "Choose what to change on "
                        + lane.name + ".",

                "Track instrument",

                JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE,

                null,
                options,
                options[1]
        );

        if (choice == 0) {
            edit(index);

        } else if (choice == 1) {
            swapInstrument(index);
        }
    }

    // =========================================================
    // COMPATIBLE INSTRUMENT REPLACEMENT
    //
    // Percussion tracks can become other percussion tracks.
    // Melodic tracks can use other melodic instruments.
    //
    // The existing arrangement and mixer are preserved.
    // =========================================================

    private void swapInstrument(int index) throws Exception {
        if (index < 0 || index >= song.lanes.length) {
            return;
        }

        Song.Lane lane = song.lanes[index];

        boolean drums = lane.type < 4;

        TrackLibrary.Preset[] compatible =
                TrackLibrary.list(app.workspace)
                        .stream()
                        .filter(p -> (p.type < 4) == drums)
                        .toArray(TrackLibrary.Preset[]::new);

        if (compatible.length == 0) {
            throw new IllegalStateException(
                    "No compatible instruments found."
            );
        }

        JList<TrackLibrary.Preset> list =
                new JList<>(compatible);

        list.setSelectionMode(
                ListSelectionModel.SINGLE_SELECTION
        );

        list.setSelectedIndex(0);

        // Prefer the current preset if present in the library.
        for (int i = 0; i < compatible.length; i++) {
            if (compatible[i].id.equals(lane.presetId)) {
                list.setSelectedIndex(i);
                break;
            }
        }

        JScrollPane scroll = new JScrollPane(list);

        scroll.setPreferredSize(
                new Dimension(520, 280)
        );

        scroll.setBorder(
                new LineBorder(LINE)
        );

        JPanel panel = block(8);

        JPanel heading = new JPanel(
                new BorderLayout(0, 5)
        );

        heading.setOpaque(false);

        heading.add(
                label(
                        drums
                                ? "COMPATIBLE PERCUSSION INSTRUMENTS"
                                : "COMPATIBLE MELODIC INSTRUMENTS",
                        12,
                        LIME
                ),
                BorderLayout.NORTH
        );

        heading.add(
                label(
                        "Replace " + lane.name,
                        20,
                        TEXT
                ),
                BorderLayout.CENTER
        );

        panel.add(
                heading,
                BorderLayout.NORTH
        );

        panel.add(
                scroll,
                BorderLayout.CENTER
        );

        panel.add(
                label(
                        "Notes, velocity, gate, volume, pan "
                                + "and mute are preserved.",
                        12,
                        DIM
                ),
                BorderLayout.SOUTH
        );

        int result = JOptionPane.showConfirmDialog(
                this,
                panel,
                "Swap instrument",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE
        );

        if (result != JOptionPane.OK_OPTION) {
            return;
        }

        TrackLibrary.Preset preset =
                list.getSelectedValue();

        if (preset == null) return;

        // Copy samples using unique filenames. This prevents
        // replacing a WAV that an existing track or undo state
        // still references.
        String sample = "";

        if (!preset.sampleFile.isEmpty()) {
            sample = "swap-"
                    + UUID.randomUUID()
                    + ".wav";

            Path target = Workspace.sample(
                    dir,
                    sample
            );

            try {
                Files.copy(
                        app.workspace.trackLibrary.resolve(
                                preset.sampleFile
                        ),
                        target
                );

            } catch (Exception ex) {
                Files.deleteIfExists(target);

                throw ex;
            }
        }

        checkpoint();

        // Preserve arrangement role and mixer settings.
        int oldType = lane.type;

        int oldGain = lane.gain;
        int oldPan = lane.pan;
        int oldRule = lane.rule;
        int oldDensity = lane.density;

        boolean oldMute = lane.mute;

        // Keep the original arrays. Applying a preset does not
        // generate or erase any notes.
        TrackLibrary.applyToLane(
                preset,
                lane,
                sample,
                preset.id
        );

        // Melodic roles determine octave in Song.midiFor().
        // Preserve the old role so changing from bass to pluck,
        // for example, does not transpose the arrangement.
        //
        // Drum roles are allowed to change because the drum
        // synthesizer uses the role to choose its drum sound.
        if (!drums) {
            lane.type = oldType;
        }

        lane.gain = oldGain;
        lane.pan = oldPan;
        lane.rule = oldRule;
        lane.density = oldDensity;
        lane.mute = oldMute;

        refresh();

        // Publish the new instrument to the running audio engine.
        changed();

        status.setText(
                "Swapped to "
                        + lane.name
                        + " · unsaved changes"
        );

        previewFirstNote(index);
    }

    private void edit(int index) throws Exception {
        if (index < 0 || index >= song.lanes.length) {
            return;
        }

        Song.Lane lane = song.lanes[index];

        TrackLibrary.Preset edited =
                TrackLibrary.editLane(
                        this,
                        app.workspace,
                        dir,
                        lane
                );

        if (edited == null) return;

        checkpoint();

        TrackLibrary.applyToLane(
                edited,
                lane,
                edited.sampleFile,
                edited.id
        );

        changed();

        refresh();

        previewFirstNote(index);
    }

    // =========================================================
    // NOTE PREVIEW
    // =========================================================

    private void previewNote(int laneIndex, int tick) {
        // Prevent separate preview audio from interfering with
        // the song currently being played.
        if (worker != null) return;

        if (laneIndex < 0
                || laneIndex >= song.lanes.length
                || tick < 0
                || tick >= song.steps()) {
            return;
        }

        Song previewSong = song.copy();

        Song.Lane originalLane =
                previewSong.lanes[laneIndex];

        var notes = originalLane.range(tick, tick + 1);
        if (notes.isEmpty()
                || originalLane.mute
                || originalLane.gain <= 0) {

            stopPreview();

            return;
        }

        previewSong.resize(1);
        previewSong.clearNotes();

        for (int i = 0; i < previewSong.lanes.length; i++) {
            if (i != laneIndex) {
                previewSong.lanes[i].mute = true;
            }
        }

        Song.Lane previewLane =
                previewSong.lanes[laneIndex];

        notes.forEach(previewLane::add);

        AtomicBoolean cancelled = new AtomicBoolean(false);

        Thread thread = new Thread(() -> {
            SourceDataLine line = null;

            try {
                line = AudioSystem.getSourceDataLine(
                        Audio.OUTPUT
                );

                synchronized (PREVIEW_LOCK) {
                    if (cancelled.get()
                            || Thread.currentThread()
                            .isInterrupted()) {

                        line.close();

                        return;
                    }

                    previewLine = line;
                }

                line.open(Audio.OUTPUT, 32768);
                line.start();

                SourceDataLine outputLine = line;

                Audio.render(
                        previewSong,

                        dir,

                        false,

                        (bytes, length) -> writePreview(
                                outputLine,
                                bytes,
                                length,
                                cancelled
                        ),

                        null
                );

                if (!cancelled.get()
                        && !Thread.currentThread().isInterrupted()
                        && line.isOpen()) {

                    line.drain();
                }

            } catch (Exception ignored) {
                // Preview failures must not interrupt editing.

            } finally {
                if (line != null) {
                    synchronized (PREVIEW_LOCK) {
                        if (previewLine == line) {
                            previewLine = null;
                        }
                    }

                    try {
                        line.stop();
                        line.close();
                    } catch (Exception ignored) {
                    }
                }

                synchronized (PREVIEW_LOCK) {
                    if (previewWorker == Thread.currentThread()) {
                        previewWorker = null;
                    }
                }
            }

        }, "RaveOS note preview");

        thread.setDaemon(true);

        synchronized (PREVIEW_LOCK) {
            previewCancelled.set(true);

            if (previewWorker != null) {
                previewWorker.interrupt();
            }

            closePreviewLineLocked();

            previewCancelled = cancelled;

            previewWorker = thread;

            thread.start();
        }
    }

    private static void stopPreview() {
        synchronized (PREVIEW_LOCK) {
            previewCancelled.set(true);

            if (previewWorker != null) {
                previewWorker.interrupt();
                previewWorker = null;
            }

            closePreviewLineLocked();
        }
    }

    private static void closePreviewLineLocked() {
        SourceDataLine line = previewLine;

        previewLine = null;

        if (line != null) {
            try {
                line.stop();
                line.flush();
                line.close();

            } catch (Exception ignored) {
            }
        }
    }

    private static void writePreview(
            SourceDataLine line,
            byte[] bytes,
            int length,
            AtomicBoolean cancelled
    ) throws java.io.IOException {

        int offset = 0;

        while (offset < length) {
            if (cancelled.get()
                    || Thread.currentThread().isInterrupted()
                    || !line.isOpen()) {

                throw new java.io.IOException(
                        "Preview stopped."
                );
            }

            int written = line.write(
                    bytes,
                    offset,
                    length - offset
            );

            if (written <= 0) {
                if (cancelled.get() || !line.isOpen()) {
                    throw new java.io.IOException(
                            "Preview stopped."
                    );
                }

                throw new java.io.IOException(
                        "The audio device stopped accepting preview audio."
                );
            }

            offset += written;
        }
    }

    private void previewFirstNote(int laneIndex) {
        if (worker != null) return;

        if (laneIndex < 0
                || laneIndex >= song.lanes.length) {
            return;
        }

        Song.Lane lane = song.lanes[laneIndex];

        for (int tick = 0; tick < song.steps(); tick++) {
            if (lane.degree(tick) > 0 || lane.detailed.get(tick)) {
                previewNote(laneIndex, tick);

                return;
            }
        }
    }

    private void previewFirstNoteInRange(
            int startTick,
            int endTick
    ) {
        if (worker != null) return;

        int end = Math.min(
                song.steps(),
                endTick
        );

        for (int tick = Math.max(0, startTick);
             tick < end;
             tick++) {

            for (int laneIndex = 0;
                 laneIndex < song.lanes.length;
                 laneIndex++) {

                if (song.lanes[laneIndex].degree(tick) > 0 || song.lanes[laneIndex].detailed.get(tick)) {
                    previewNote(laneIndex, tick);

                    return;
                }
            }
        }
    }

    // =========================================================
    // KEYBOARD SHORTCUTS
    // =========================================================

    private void installShortcuts() {
        bind("control S", "save", this::save);
        bind("control Z", "undo", this::undo);
        bind("control Y", "redo", this::redo);

        bind("SPACE", "playStop", this::togglePlayback);

        bind("control C", "copyBar", this::copyBar);
        bind("control V", "pasteBar", this::pasteBar);

        bind("HOME", "rewind", () -> seekTo(0));
    }

    private void bind(
            String key,
            String name,
            Ui.Action action
    ) {
        getInputMap(WHEN_IN_FOCUSED_WINDOW)
                .put(
                        KeyStroke.getKeyStroke(key),
                        name
                );

        getActionMap().put(
                name,
                new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        attempt(Studio.this, action);
                    }
                }
        );
    }

    // =========================================================
    // ARRANGEMENT GENERATION
    // =========================================================

    private void makeFullTrack() throws Exception {
        if (song.steps() >= FULL_TRACK_TICKS) {
            return;
        }

        if (!confirm(
                this,
                "Create a complete 128-bar arrangement? "
                        + "Existing generated notes will be replaced."
        )) {
            return;
        }

        checkpoint();

        song.resize(FULL_TRACK_TICKS);

        song.generate();

        syncing = true;

        length.setValue(FULL_TRACK_TICKS);

        syncing = false;

        timeline.updateSize();

        updateLengthInfo();

        changed();

        previewFirstNoteInRange(
                0,
                song.steps()
        );
    }

    private void generate(boolean randomise) throws Exception {
        commit();

        if (!confirm(
                this,
                "Replace generated notes across all "
                        + song.steps()
                        + " steps? Track sounds and mixer settings will stay."
        )) {
            return;
        }

        checkpoint();

        if (randomise) {
            int nextSeed =
                    new Random().nextInt(1_000_000);

            song.seed = nextSeed;

            syncing = true;

            seed.setValue(nextSeed);

            syncing = false;
        }

        song.generate();

        changed();

        refresh();

        previewFirstNoteInRange(
                0,
                song.steps()
        );
    }

    // =========================================================
    // UNDO / REDO
    // =========================================================

    private void checkpoint() {
        undo.push(song.copy());

        while (undo.size() > 60) {
            undo.removeLast();
        }

        redo.clear();
    }

    private void undo() throws Exception {
        if (undo.isEmpty()) return;

        redo.push(song.copy());

        song.copyFrom(undo.pop());

        syncControls();

        refresh();

        changed(true);
    }

    private void redo() throws Exception {
        if (redo.isEmpty()) return;

        undo.push(song.copy());

        song.copyFrom(redo.pop());

        syncControls();

        refresh();

        changed(true);
    }

    private void syncControls() {
        syncing = true;

        bpm.setValue(song.bpm);
        seed.setValue(song.seed);
        length.setValue(song.steps());

        styleBox.setSelectedIndex(song.style);
        keyBox.setSelectedIndex(song.key);

        masterGain.setValue(song.masterGain);
        reverb.setValue(song.reverb);
        delay.setValue(song.delay);
        swing.setValue(song.swing);
        width.setValue(song.width);

        syncing = false;

        clearClipboard();

        selectedBar = Math.min(
                selectedBar,
                (song.steps() - 1) / TICKS_PER_BAR
        );

        rebuildTrackSidebar();

        updateLengthInfo();

        timeline.updateSize();
    }

    // =========================================================
    // BAR CLIPBOARD
    // =========================================================

    private void clearClipboard() {
        clipboard = null;
    }

    private void copyBar() {
        int start = selectedBar * TICKS_PER_BAR;
        if (start >= song.steps()) return;
        clipboard = new ArrayList<>();
        for (Song.Lane lane : song.lanes)
            clipboard.add(lane.range(start, start + TICKS_PER_BAR));

        status.setText(
                "Copied bar " + (selectedBar + 1)
        );
    }

    private void pasteBar() throws Exception {
        if (clipboard == null
                || clipboard.size() != song.lanes.length) {
            return;
        }

        int start = selectedBar * TICKS_PER_BAR;

        if (start >= song.steps()) {
            return;
        }

        int end = Math.min(song.steps(), start + TICKS_PER_BAR);
        int base = start * Project.STEP;
        int count = 0;
        for (int i = 0; i < song.lanes.length; i++) {
            var lane = song.lanes[i];
            count += lane.pattern.notes.size() - lane.range(start, end).size();
            for (var n : clipboard.get(i)) if (base + n.at() < song.lengthPPQ) count++;
        }
        if (count > Project.MAX_EVENTS) throw new IllegalArgumentException("Note limit exceeded");
        checkpoint();
        for (int i = 0; i < song.lanes.length; i++) {
            var lane = song.lanes[i];
            lane.erase(start, end);
            for (var n : clipboard.get(i))
                if (base + n.at() < song.lengthPPQ) lane.add(n.move(base + n.at()));
        }

        changed();

        timeline.repaint();

        previewFirstNoteInRange(
                start,
                Math.min(
                        song.steps(),
                        start + TICKS_PER_BAR
                )
        );
    }

    private void clearBar() throws Exception {
        int start = selectedBar * TICKS_PER_BAR;

        if (start >= song.steps()) {
            return;
        }

        checkpoint();

        for (Song.Lane lane : song.lanes) lane.erase(start, start + TICKS_PER_BAR);

        changed();

        timeline.repaint();
    }

    // =========================================================
    // LIVE CHANGE PUBLICATION
    // =========================================================

    private void changed() {
        changed(false);
    }

    private void changed(boolean structureChanged) {
        if (syncing) return;

        dirty = true;

        // Copy on the Swing event thread. The audio thread never
        // reads arrays that the editor is modifying directly.
        if (live != null && !playbackCancelled.get()) {
            live.update(
                    song.copy(),
                    structureChanged
            );
        }

        status.setText(
                "Unsaved changes"
                        + (exporting
                        ? " · export uses its started snapshot"
                        : live != null
                        ? " · live playback"
                        : "")
        );
    }

    // =========================================================
    // SAVE / LEAVE
    // =========================================================

    private void commit() throws Exception {
        bpm.commitEdit();
        seed.commitEdit();
        length.commitEdit();

        song.bpm = (int) bpm.getValue();
        song.seed = (int) seed.getValue();
    }

    private void save() throws Exception {
        commit();

        Workspace.save(dir, song);

        dirty = false;

        status.setText(
                "Saved · " + song.name
        );
    }

    boolean leave() {
        if (exporting) {
            JOptionPane.showMessageDialog(
                    this,
                    "Stop the export or let it finish before leaving the project."
            );

            return false;
        }

        if (dirty) {
            int choice = JOptionPane.showConfirmDialog(
                    this,

                    "Save changes to " + song.name + "?",

                    "RaveOS",

                    JOptionPane.YES_NO_CANCEL_OPTION
            );

            if (choice == JOptionPane.YES_OPTION) {
                try {
                    save();

                } catch (Exception ex) {
                    error(this, ex);

                    return false;
                }

            } else if (choice != JOptionPane.NO_OPTION) {
                return false;
            }
        }

        stop();

        return true;
    }

    // =========================================================
    // WAV EXPORT
    // =========================================================

    private void export() throws Exception {
        if (worker != null) {
            throw new IllegalStateException(
                    "Stop playback before starting an export."
            );
        }

        JFileChooser chooser = new JFileChooser(
                app.workspace.exports.toFile()
        );

        String safeName = song.name.replaceAll(
                "[^a-zA-Z0-9 _-]",
                "_"
        );

        chooser.setSelectedFile(
                app.workspace.exports
                        .resolve(safeName + ".wav")
                        .toFile()
        );

        if (chooser.showSaveDialog(this)
                != JFileChooser.APPROVE_OPTION) {
            return;
        }

        Path file = chooser.getSelectedFile()
                .toPath()
                .toAbsolutePath()
                .normalize();

        if (!file.toString()
                .toLowerCase(Locale.ROOT)
                .endsWith(".wav")) {

            file = Path.of(file + ".wav");
        }

        if (file.startsWith(app.workspace.projects)
                || file.startsWith(app.workspace.archive)) {

            throw new IllegalArgumentException(
                    "Choose an export folder outside Projects and Archive."
            );
        }

        if (!Files.isDirectory(file.getParent())) {
            throw new IllegalArgumentException(
                    "Choose an existing export folder."
            );
        }

        if (Files.exists(file)
                && !confirm(
                this,
                "Replace " + file.getFileName() + "?"
        )) {
            return;
        }

        start(false, file);
    }

    // =========================================================
    // TRANSPORT POSITION
    // =========================================================

    private int clampTick(int tick) {
        return Math.max(
                0,
                Math.min(song.steps() - 1, tick)
        );
    }

    private static String clock(double seconds) {
        long total = (long) (seconds * 10);

        return String.format(
                Locale.ROOT,
                "%02d:%02d.%d",
                total / 600,
                total / 10 % 60,
                total % 10
        );
    }

    private void showPosition(
            int tick,
            boolean reveal
    ) {
        cursorTick = clampTick(tick);

        settingPosition = true;

        try {
            positionSlider.setMaximum(
                    song.steps() - 1
            );

            positionSlider.setValue(cursorTick);

        } finally {
            settingPosition = false;
        }

        double elapsed =
                cursorTick * 15.0 / song.bpm;

        double total =
                song.lengthPPQ * 60.0 / (Project.PPQ * song.bpm);

        positionLabel.setText(
                clock(elapsed)
                        + " / "
                        + clock(total)
                        + " · Bar "
                        + (cursorTick / TICKS_PER_BAR + 1)
                        + ":"
                        + (cursorTick % TICKS_PER_BAR + 1)
        );

        timeline.setPlayhead(cursorTick);

        if (reveal) {
            Rectangle rect =
                    timeline.tickBounds(cursorTick);

            if (!timelineScroll.getViewport()
                    .getViewRect()
                    .intersects(rect)) {

                timeline.scrollRectToVisible(rect);
            }
        }
    }

    private void seekTo(int tick) {
        if (exporting
                || (worker != null && playbackCancelled.get())) {
            return;
        }

        showPosition(tick, true);

        selectedBar = cursorTick / TICKS_PER_BAR;

        // Seeking does not stop or restart the playback worker.
        if (live != null) {
            live.seek(cursorTick);
        }

        timeline.repaint();
    }

    private void pollTransport() {
        if (live == null
                || positionSlider.getValueIsAdjusting()
                || rulerDragging) {
            return;
        }

        int tick = live.position();

        showPosition(tick, true);

        status.setText(
                (loopEnabled ? "Looping" : "Playing")
                        + " · Step "
                        + (cursorTick + 1)
                        + "/"
                        + song.steps()
                        + (dirty ? " · unsaved changes" : "")
        );
    }

    // =========================================================
    // PLAYBACK CONTROL
    // =========================================================

    private void stop() {
        stopPreview();

        Thread current = worker;

        if (current == null) return;

        // Preserve the audible playback position.
        if (live != null) {
            showPosition(
                    live.position(),
                    false
            );

            live.stop();
        }

        transportTimer.stop();

        playbackCancelled.set(true);

        current.interrupt();

        playButton.setText("Stopping…");

        playButton.setEnabled(false);
        loopButton.setEnabled(false);
        positionSlider.setEnabled(false);

        status.setText("Stopping audio…");
    }

    private void start(
            boolean loop,
            Path target
    ) throws Exception {

        if (worker != null) {
            throw new IllegalStateException(
                    "Stop the current playback or render first."
            );
        }

        stopPreview();

        commit();

        Song snapshot = song.copy();

        AtomicBoolean cancelled =
                new AtomicBoolean(false);

        playbackCancelled = cancelled;

        exporting = target != null;

        // Playback uses a live session. Export uses a fixed
        // immutable-by-convention snapshot.
        Audio.Live session = exporting
                ? null
                : new Audio.Live(
                snapshot,
                loop,
                cursorTick,
                cancelled
        );

        live = session;

        playButton.setText(
                exporting
                        ? "Cancel export"
                        : "■ Stop"
        );

        playButton.setEnabled(true);

        loopButton.setEnabled(!exporting);

        positionSlider.setEnabled(!exporting);

        status.setText(
                exporting
                        ? "Rendering 24-bit WAV…"
                        : "Opening audio device…"
        );

        Thread renderThread = new Thread(() -> {
            Exception failure = null;

            Thread self = Thread.currentThread();

            try {
                if (session != null) {
                    session.run(dir);

                } else {
                    Audio.export(
                            snapshot,
                            dir,
                            target,

                            tick -> SwingUtilities.invokeLater(() -> {
                                if (worker != self
                                        || cancelled.get()) {
                                    return;
                                }

                                timeline.setPlayhead(tick);

                                status.setText(
                                        "Exporting · Step "
                                                + (tick + 1)
                                                + "/"
                                                + snapshot.steps()
                                );
                            })
                    );
                }

            } catch (Exception ex) {
                failure = ex;
            }

            boolean wasCancelled =
                    cancelled.get()
                            || self.isInterrupted()
                            || failure instanceof InterruptedException;

            Exception result = failure;

            SwingUtilities.invokeLater(() -> {
                // Ignore callbacks from obsolete workers.
                if (worker != self) {
                    return;
                }

                transportTimer.stop();

                worker = null;
                live = null;
                exporting = false;

                playButton.setText("▶ Play");

                playButton.setEnabled(true);
                loopButton.setEnabled(true);
                positionSlider.setEnabled(true);

                updateLoopButton();

                // Natural completion rewinds. Manual stopping
                // keeps the selected playback position.
                if (session != null
                        && !wasCancelled
                        && result == null) {

                    showPosition(0, true);

                } else {
                    showPosition(cursorTick, false);
                }

                status.setText(
                        (wasCancelled
                                ? "Stopped"
                                : result != null
                                ? "Render failed"
                                : target != null
                                ? "Exported · " + target
                                : "Finished")
                                + (dirty
                                ? " · unsaved changes"
                                : "")
                );

                if (!wasCancelled && result != null) {
                    Ui.error(this, result);
                }
            });

        }, "RaveOS-audio");

        worker = renderThread;

        renderThread.setDaemon(true);

        if (session != null) {
            transportTimer.start();
        }

        renderThread.start();
    }

    // =========================================================
    // UI REFRESH
    // =========================================================

    private void updateLengthInfo() {
        double seconds =
                song.lengthPPQ * 60.0 / (Project.PPQ * song.bpm);

        long wholeSeconds = Math.round(seconds);

        long minutes = wholeSeconds / 60;
        long remainder = wholeSeconds % 60;

        int bars = song.steps() / TICKS_PER_BAR;

        int extraTicks = song.steps() % TICKS_PER_BAR;

        String barText =
                bars + (bars == 1 ? " bar" : " bars");

        if (extraTicks != 0) {
            barText += " + " + extraTicks + " steps";
        }

        lengthInfo.setText(
                String.format(
                        Locale.ROOT,
                        "≈ %02d:%02d · %s",
                        minutes,
                        remainder,
                        barText
                )
        );

        int previous = cursorTick;

        showPosition(cursorTick, false);

        if (live != null && previous != cursorTick) {
            live.seek(cursorTick);
        }
    }

    private void refresh() {
        if (names.length != song.lanes.length) {
            rebuildTrackSidebar();
        }

        syncing = true;

        for (int i = 0; i < song.lanes.length; i++) {
            Song.Lane lane = song.lanes[i];

            String trackName = lane.name;

            names[i].setText(
                    trackName
                            + (lane.sample.isEmpty()
                            ? "  ›"
                            : "  WAV")
            );

            names[i].setForeground(
                    TRACK_COLORS[lane.type]
            );

            names[i].setToolTipText(
                    "Edit or swap · "
                            + Song.SOUND_ENGINES[lane.soundEngine]
                            + " · "
                            + Song.WAVEFORMS[lane.waveform]
                            + " · "
                            + RULES[lane.rule]
                            + (lane.sample.isEmpty()
                            ? " · Synth"
                            : " · " + lane.sample)
            );

            mutes[i].setToolTipText(
                    "Mute " + trackName
            );

            volumes[i].setToolTipText(
                    trackName + " volume"
            );

            pans[i].setToolTipText(
                    trackName + " pan"
            );

            mutes[i].setSelected(lane.mute);

            volumes[i].setValue(lane.gain);

            pans[i].setValue(lane.pan);
        }

        syncing = false;

        timeline.repaint();
    }

    // =========================================================
    // TIMELINE ZOOM
    // =========================================================

    private void applyZoom() {
        int nextWidth =
                4 + (int) round(zoom.getValue() * 0.44);

        if (nextWidth == stepWidth) {
            zoomValue.setText(
                    stepWidth + " px/step"
            );

            return;
        }

        int oldWidth = stepWidth;

        int oldX = timelineScroll
                .getViewport()
                .getViewPosition().x;

        stepWidth = nextWidth;

        timeline.updateSize();

        zoomValue.setText(
                stepWidth + " px/step"
        );

        int newX;

        if (!Double.isNaN(zoomAnchorTick)
                && zoomAnchorViewportX >= 0) {

            newX = (int) round(
                    GRID_LEFT
                            + zoomAnchorTick * stepWidth
                            - zoomAnchorViewportX
            );

        } else {
            newX = (int) round(
                    oldX * (stepWidth / (double) oldWidth)
            );
        }

        SwingUtilities.invokeLater(() -> {
            int maxX = Math.max(
                    0,

                    timeline.getWidth()
                            - timelineScroll.getViewport()
                            .getExtentSize().width
            );

            timelineScroll.getViewport()
                    .setViewPosition(
                            new Point(
                                    Math.max(
                                            0,
                                            Math.min(newX, maxX)
                                    ),
                                    0
                            )
                    );
        });
    }

    private void zoomByWheel(
            int amount,
            int viewportAnchorX
    ) {
        int currentValue = zoom.getValue();

        int timelineAnchorX =
                timelineScroll.getViewport()
                        .getViewPosition().x
                        + viewportAnchorX;

        zoomAnchorTick = Math.max(
                0,
                (timelineAnchorX - GRID_LEFT)
                        / (double) stepWidth
        );

        zoomAnchorViewportX = viewportAnchorX;

        zoom.setValue(
                Math.max(
                        zoom.getMinimum(),

                        Math.min(
                                zoom.getMaximum(),
                                currentValue + amount
                        )
                )
        );

        zoomAnchorTick = Double.NaN;
        zoomAnchorViewportX = -1;
    }

    private void fitGrid() {
        int available = timelineScroll
                .getViewport()
                .getExtentSize().width;

        if (available <= 0) {
            available = Math.max(
                    320,
                    timelineScroll.getWidth() - 20
            );
        }

        int targetWidth = Math.max(
                4,

                Math.min(
                        48,
                        available / Math.max(1, song.steps())
                )
        );

        int sliderValue =
                (int) round((targetWidth - 4) / 0.44);

        zoom.setValue(
                Math.max(0, Math.min(100, sliderValue))
        );

        stepWidth = Math.max(
                4,

                Math.min(
                        48,
                        4 + (int) round(zoom.getValue() * 0.44)
                )
        );

        zoomValue.setText(
                stepWidth + " px/step"
        );

        timeline.updateSize();

        timelineScroll.getHorizontalScrollBar()
                .setValue(0);
    }

    // =========================================================
    // SCROLLABLE IMPLEMENTATION
    // =========================================================

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return new Dimension(1120, 720);
    }

    @Override
    public int getScrollableUnitIncrement(
            Rectangle visibleRect,
            int orientation,
            int direction
    ) {
        return orientation == SwingConstants.HORIZONTAL
                ? 48
                : 32;
    }

    @Override
    public int getScrollableBlockIncrement(
            Rectangle visibleRect,
            int orientation,
            int direction
    ) {
        return orientation == SwingConstants.HORIZONTAL
                ? Math.max(48, visibleRect.width - 48)
                : Math.max(32, visibleRect.height - 32);
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return false;
    }

    // =========================================================
    // TIMELINE GRID
    // =========================================================

    private final class TimelineGrid extends JComponent {
        private int playhead = 0;

        private boolean drawing;
        private boolean drawValue;

        private int drawLane = -1;
        private int lastDrawTick = -1;

        private void editNotes(int track, int step) {
            Song.Lane lane = song.lanes[track];
            int base = step * Project.STEP;
            var old = lane.range(step, step + 1);
            JTextArea text = new JTextArea(10, 38);
            text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
            for (var n : old) {
                if (n.degree() == 0) text.append(n.at() + " " + n.length() + " " + n.pitch()
                        + " " + n.velocity() + (n.slide() ? " slide" : "") + "\n");
            }
            Object[] content = {
                    "480 PPQ   ·   Step starts at pulse " + base,
                    "Offset (0–119)   Duration   MIDI pitch   Velocity   [slide]",
                    new JScrollPane(text),
                    "One note per line. Grid notes remain separate.",
                    "Example   40 160 60 100     ·     Leave blank to clear PPQ notes."
            };
            while (JOptionPane.showConfirmDialog(this, content, "Edit PPQ notes",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
                List<Project.Note> replacement = new ArrayList<>();
                for (var n : old) if (n.degree() != 0) replacement.add(n.move(base));
                try {
                    for (String row : text.getText().lines().toList()) {
                        if (row.isBlank()) continue;
                        String[] f = row.trim().split("\\s+");
                        if (f.length != 4 && !(f.length == 5 && f[4].equalsIgnoreCase("slide")))
                            throw new IllegalArgumentException("Use four numbers and optional slide");
                        int offset = Integer.parseInt(f[0]);
                        if (offset < 0 || offset >= Project.STEP)
                            throw new IllegalArgumentException("Offset must be 0–119");
                        if (base + offset >= song.lengthPPQ)
                            throw new IllegalArgumentException("Offset exceeds the arrangement");
                        replacement.add(new Project.Note(base + offset, Integer.parseInt(f[1]),
                                Integer.parseInt(f[2]), Integer.parseInt(f[3]), false, f.length == 5, 0));
                    }
                    int count = replacement.size() - old.size();
                    for (var l : song.lanes) count += l.pattern.notes.size();
                    if (count > Project.MAX_EVENTS) throw new IllegalArgumentException("Note limit exceeded");
                } catch (IllegalArgumentException ex) {
                    JOptionPane.showMessageDialog(this, ex.getMessage());
                    continue;
                }
                checkpoint();
                lane.erase(step, step + 1);
                replacement.forEach(lane::add);
                changed();
                repaint();
                previewNote(track, step);
                break;
            }
        }

        TimelineGrid() {
            setOpaque(true);

            setBackground(PANEL);

            setToolTipText("");

            MouseAdapter mouse = new MouseAdapter() {

                @Override
                public void mousePressed(MouseEvent e) {
                    int tick = tickAt(e.getX());

                    if (tick < 0) {
                        return;
                    }

                    selectedBar = tick / TICKS_PER_BAR;

                    // -----------------------------------------
                    // Timeline ruler seeking
                    // -----------------------------------------

                    if (e.getY() < HEADER_HEIGHT) {
                        if (SwingUtilities.isLeftMouseButton(e)
                                && !exporting
                                && !(worker != null
                                && playbackCancelled.get())) {

                            rulerDragging = true;

                            showPosition(tick, false);
                        }

                        repaint();

                        return;
                    }

                    int laneIndex = laneAt(e.getY());

                    if (laneIndex < 0) {
                        return;
                    }

                    Song.Lane lane =
                            song.lanes[laneIndex];

                    // -----------------------------------------
                    if (e.isAltDown() && !exporting) {
                        editNotes(laneIndex, tick);
                        return;
                    }
                    // Right-click changes melodic pitch.
                    // -----------------------------------------

                    if (SwingUtilities.isRightMouseButton(e)) {
                        if (lane.type < 4) {
                            return;
                        }

                        checkpoint();

                        lane.degree(tick, lane.degree(tick) % 8 + 1);

                        changed();

                        repaint();

                        previewNote(laneIndex, tick);

                        return;
                    }

                    if (!SwingUtilities.isLeftMouseButton(e)) {
                        return;
                    }

                    // -----------------------------------------
                    // Left-click draws or erases notes.
                    // -----------------------------------------

                    checkpoint();

                    drawing = true;

                    drawLane = laneIndex;

                    lastDrawTick = tick;

                    drawValue = lane.degree(tick) == 0;

                    setDrawValue(
                            laneIndex,
                            tick,
                            drawValue
                    );

                    changed();

                    repaint();

                    if (drawValue) {
                        previewNote(laneIndex, tick);

                    } else {
                        stopPreview();
                    }
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    // Dragging the ruler previews the new
                    // playback position without drawing notes.
                    if (rulerDragging) {
                        int tick = clampTick(
                                (e.getX() - GRID_LEFT)
                                        / stepWidth
                        );

                        selectedBar = tick / TICKS_PER_BAR;

                        showPosition(tick, false);

                        return;
                    }

                    if (!drawing) {
                        return;
                    }

                    int tick = tickAt(e.getX());

                    int laneIndex = laneAt(e.getY());

                    if (tick < 0
                            || laneIndex != drawLane
                            || tick == lastDrawTick) {
                        return;
                    }

                    lastDrawTick = tick;

                    boolean addingNote =
                            drawValue
                                    && song.lanes[laneIndex]
                                    .degree(tick) == 0;

                    setDrawValue(
                            laneIndex,
                            tick,
                            drawValue
                    );

                    changed();

                    repaint();

                    if (addingNote) {
                        previewNote(laneIndex, tick);

                    } else if (!drawValue) {
                        stopPreview();
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (rulerDragging) {
                        rulerDragging = false;

                        // Commit the requested position.
                        seekTo(cursorTick);
                    }

                    drawing = false;

                    drawLane = -1;

                    lastDrawTick = -1;
                }

                @Override
                public void mouseWheelMoved(MouseWheelEvent e) {
                    // Left Ctrl + wheel controls zoom.
                    if (leftControlDown) {
                        int viewportX = e.getX()
                                - timelineScroll.getViewport()
                                .getViewPosition().x;

                        zoomByWheel(
                                -e.getWheelRotation() * 4,
                                viewportX
                        );

                        e.consume();

                        return;
                    }

                    int tick = tickAt(e.getX());

                    int laneIndex = laneAt(e.getY());

                    if (tick < 0 || laneIndex < 0) {
                        return;
                    }

                    Song.Lane lane =
                            song.lanes[laneIndex];

                    if (lane.degree(tick) == 0) {
                        return;
                    }

                    checkpoint();

                    int amount = -e.getWheelRotation();

                    if (e.isShiftDown()) {
                        lane.gate(tick, Math.clamp(lane.gate(tick) + amount, 1, 32));
                    } else {
                        lane.velocity(tick, Math.clamp(lane.velocity(tick) + amount * 5, 1, 127));
                    }

                    changed();

                    repaint();

                    previewNote(laneIndex, tick);
                }
            };

            addMouseListener(mouse);

            addMouseMotionListener(mouse);

            addMouseWheelListener(mouse);
        }

        private int tickAt(int x) {
            if (x < GRID_LEFT) {
                return -1;
            }

            int tick =
                    (x - GRID_LEFT) / stepWidth;

            return tick >= 0
                    && tick < song.steps()
                    ? tick
                    : -1;
        }

        private int laneAt(int y) {
            if (y < HEADER_HEIGHT) {
                return -1;
            }

            int lane =
                    (y - HEADER_HEIGHT) / TRACK_HEIGHT;

            return lane >= 0
                    && lane < song.lanes.length
                    ? lane
                    : -1;
        }

        private void setDrawValue(
                int laneIndex,
                int tick,
                boolean value
        ) {
            Song.Lane lane = song.lanes[laneIndex];

            if (!value || lane.degree(tick) == 0) lane.degree(tick, value ? 1 : 0);
        }

        void setPlayhead(int tick) {
            playhead = tick;

            repaint();
        }

        Rectangle tickBounds(int tick) {
            int x =
                    GRID_LEFT + tick * stepWidth;

            return new Rectangle(
                    x,
                    0,
                    stepWidth,
                    getHeight()
            );
        }

        void updateSize() {
            revalidate();

            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            int width = GRID_LEFT * 2
                    + song.steps() * stepWidth;

            int height = HEADER_HEIGHT
                    + song.lanes.length * TRACK_HEIGHT;

            return new Dimension(
                    Math.max(320, width),
                    height
            );
        }

        // =====================================================
        // TIMELINE DRAWING
        // =====================================================

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);

            Graphics2D g =
                    (Graphics2D) graphics.create();

            try {
                g.setRenderingHint(
                        RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON
                );

                int width = getWidth();
                int height = getHeight();

                g.setColor(PANEL);

                g.fillRect(0, 0, width, height);

                // Timeline ruler background.
                g.setColor(new Color(0x222530));

                g.fillRect(
                        0,
                        0,
                        width,
                        HEADER_HEIGHT
                );

                // ---------------------------------------------
                // Track backgrounds
                // ---------------------------------------------

                for (int lane = 0;
                     lane < song.lanes.length;
                     lane++) {

                    int y = HEADER_HEIGHT
                            + lane * TRACK_HEIGHT;

                    g.setColor(
                            lane % 2 == 0
                                    ? new Color(0x1d2029)
                                    : new Color(0x20232d)
                    );

                    g.fillRect(
                            0,
                            y,
                            width,
                            TRACK_HEIGHT
                    );

                    g.setColor(LINE);

                    g.drawLine(
                            0,
                            y + TRACK_HEIGHT - 1,
                            width,
                            y + TRACK_HEIGHT - 1
                    );
                }

                // Only draw the visible section of the song.
                int firstTick = Math.max(
                        0,

                        (getVisibleRect().x - GRID_LEFT)
                                / stepWidth - 1
                );

                int lastTick = Math.min(
                        song.steps(),

                        (getVisibleRect().x
                                + getVisibleRect().width
                                - GRID_LEFT)
                                / stepWidth + 2
                );

                Font tickFont = new Font(
                        Font.MONOSPACED,
                        Font.PLAIN,
                        10
                );

                g.setFont(tickFont);

                for (int tick = firstTick;
                     tick < lastTick;
                     tick++) {

                    int x =
                            GRID_LEFT + tick * stepWidth;

                    // -----------------------------------------
                    // Selected bar highlight
                    // -----------------------------------------

                    if (tick / TICKS_PER_BAR == selectedBar) {
                        g.setColor(
                                new Color(192, 250, 103, 13)
                        );

                        g.fillRect(
                                x,
                                0,
                                stepWidth,
                                height
                        );
                    }

                    // -----------------------------------------
                    // Playback position highlight
                    // -----------------------------------------

                    if (tick == playhead) {
                        g.setColor(
                                new Color(192, 250, 103, 38)
                        );

                        g.fillRect(
                                x,
                                0,
                                stepWidth,
                                height
                        );
                    }

                    // -----------------------------------------
                    // Bar and beat numbers
                    // -----------------------------------------

                    if (tick % TICKS_PER_BAR == 0) {
                        String barNumber =
                                Integer.toString(
                                        tick / TICKS_PER_BAR + 1
                                );

                        g.setColor(LIME);

                        g.drawString(
                                barNumber,
                                x + 3,
                                23
                        );

                    } else if (stepWidth >= 22
                            && tick % 4 == 0) {

                        g.setColor(DIM);

                        g.drawString(
                                "·",
                                x + stepWidth / 2,
                                23
                        );
                    }

                    // -----------------------------------------
                    // Track notes
                    // -----------------------------------------

                    for (int laneIndex = 0;
                         laneIndex < song.lanes.length;
                         laneIndex++) {

                        Song.Lane lane =
                                song.lanes[laneIndex];

                        int note = lane.degree(tick);

                        if (lane.detailed.get(tick)) {
                            g.setColor(lane.mute ? DIM : LIME);
                            g.fillRect(x + 1, HEADER_HEIGHT + laneIndex * TRACK_HEIGHT + 2,
                                    Math.max(1, stepWidth - 2), 4);
                        }
                        if (note == 0) {
                            continue;
                        }

                        int y = HEADER_HEIGHT
                                + laneIndex * TRACK_HEIGHT;

                        int inset = Math.max(
                                1,
                                Math.min(4, stepWidth / 8)
                        );

                        int cellWidth = Math.max(
                                2,
                                stepWidth - inset * 2
                        );

                        int cellHeight = 22
                                + (int) round(
                                lane.velocity(tick)
                                        / 127.0 * 9.0
                        );

                        int cellY = y
                                + (TRACK_HEIGHT - cellHeight) / 2;

                        Color color = lane.mute
                                ? TRACK_COLORS[lane.type]
                                .darker()
                                .darker()
                                : TRACK_COLORS[lane.type];

                        if (lane.velocity(tick) < 65) {
                            color = color.darker();
                        }

                        g.setColor(color);

                        g.fillRoundRect(
                                x + inset,
                                cellY,
                                cellWidth,
                                cellHeight,
                                5,
                                5
                        );

                        // Display actual note names at wider zoom.
                        if (lane.type >= 4 && stepWidth >= 30) {
                            String noteName =
                                    Song.noteName(
                                            Song.midiFor(
                                                    song,
                                                    laneIndex,
                                                    note
                                            )
                                    );

                            g.setFont(
                                    new Font(
                                            Font.SANS_SERIF,
                                            Font.BOLD,
                                            10
                                    )
                            );

                            FontMetrics noteMetrics =
                                    g.getFontMetrics();

                            g.setColor(BG);

                            g.drawString(
                                    noteName,

                                    x + (
                                            stepWidth
                                                    - noteMetrics.stringWidth(
                                                    noteName
                                            )
                                    ) / 2,

                                    cellY + cellHeight / 2 + 4
                            );

                            g.setFont(tickFont);

                        } else if (lane.type >= 4
                                && stepWidth >= 20) {

                            g.setColor(BG);

                            g.drawString(
                                    Integer.toString(note),
                                    x + stepWidth / 2 - 3,
                                    cellY + cellHeight / 2 + 4
                            );
                        }
                    }

                    // -----------------------------------------
                    // Grid divisions
                    // -----------------------------------------

                    g.setColor(
                            tick % TICKS_PER_BAR == 0
                                    ? new Color(0x68744f)
                                    : tick % 4 == 0
                                    ? new Color(0x444856)
                                    : new Color(0x30333e)
                    );

                    g.drawLine(
                            x,
                            0,
                            x,
                            height
                    );
                }

                int endX =
                        GRID_LEFT + song.steps() * stepWidth;

                g.setColor(LINE);

                g.drawLine(
                        endX,
                        0,
                        endX,
                        height
                );

                // ---------------------------------------------
                // Playback cursor and draggable ruler marker
                // ---------------------------------------------

                if (playhead >= 0
                        && playhead < song.steps()) {

                    int x = GRID_LEFT
                            + playhead * stepWidth;

                    g.setColor(LIME);

                    g.fillRect(
                            x,
                            0,
                            2,
                            height
                    );

                    Polygon marker = new Polygon();

                    marker.addPoint(x - 5, 0);
                    marker.addPoint(x + 7, 0);
                    marker.addPoint(x + 1, 8);

                    g.fillPolygon(marker);
                }

            } finally {
                g.dispose();
            }
        }

        // =====================================================
        // TIMELINE TOOLTIPS
        // =====================================================

        @Override
        public String getToolTipText(MouseEvent e) {
            int tick = tickAt(e.getX());

            if (tick < 0) {
                return null;
            }

            int laneIndex = laneAt(e.getY());

            if (laneIndex < 0) {
                return "Click or drag to seek"
                        + " · "
                        + clock(tick * 15.0 / song.bpm)
                        + " · Bar "
                        + (tick / TICKS_PER_BAR + 1)
                        + " · Step "
                        + (tick % TICKS_PER_BAR + 1);
            }

            Song.Lane lane =
                    song.lanes[laneIndex];

            int note = lane.degree(tick);

            String noteText = note == 0 && lane.detailed.get(tick) ? "PPQ notes" : note == 0
                    ? "Rest"
                    : lane.type >= 4
                    ? Song.noteName(
                    Song.midiFor(
                            song,
                            laneIndex,
                            note
                    )
            )
                    : "Hit";

            return lane.name

                    + " · Bar "
                    + (tick / TICKS_PER_BAR + 1)

                    + " · Step "
                    + (tick % TICKS_PER_BAR + 1)

                    + " · "
                    + noteText

                    + (note == 0
                    ? ""
                    : " · Velocity "
                    + lane.velocity(tick)
                    + " · Gate "
                    + lane.gate(tick)) + " · Alt-click to edit PPQ notes";
        }
    }
}
