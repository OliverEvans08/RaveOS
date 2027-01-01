package me.ros;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.awt.datatransfer.DataFlavor;
import java.io.File;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import static me.ros.Ui.*;
final class AudioTimeline extends JDialog {
    private static final int LABEL = 190, ROW = 78, HEADER = 32;
    private final Studio studio;
    private final Song song;
    private final Path dir;
    private final Canvas canvas = new Canvas();
    private final JScrollPane scroll = new JScrollPane(canvas);
    private final JLabel status = label("Import a recording, sync its tempo, then arrange it against your beat.", 12, DIM);
    private final JLabel tempoStatus = label("BPM helper · select an audio clip", 12, DIM);
    private final Map<String, TempoDetector.Result> tempos = new HashMap<>();
    private final Map<String, SwingWorker<TempoDetector.Result, Void>> tempoJobs = new HashMap<>();
    private final Set<String> tempoFailures = new HashSet<>();
    private String requestedTempo;
    private final JComboBox<String> snap = new JComboBox<>(new String[] {
        "Off", "1/32", "1/16", "1/8", "Beat", "Bar"
        });
    private final JCheckBox beatGrid = new JCheckBox("Source beats", true);
    private final JSlider zoom = new JSlider(0, 44, 22);
    private static final int WAVE_BINS = 32768;
    private record Wave(float[] peaks, int frames) {
        float peak(double from, double to) {
            int a = Math.max(0, Math.min(peaks.length - 1, (int)Math.floor(from * peaks.length / frames)));
            int b = Math.max(a, Math.min(peaks.length - 1, (int)Math.ceil(to * peaks.length / frames) - 1));
            float v = 0;
            for (int i = a; i <= b; i++) v = Math.max(v, peaks[i]);
            return v;
        }
    }
    private final Map<String, Wave> wave = new LinkedHashMap<>(32, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Wave> e) {
            return size() > 32;
        }
    };
    private final Set<String> pendingWave = new HashSet<>();
    private final javax.swing.Timer timer;
    private int track = -1, clip = -1, cursor = 0;
    private int dragStartX, dragStartY, dragOriginal, dragEdge, dragTrack = -1;
    private AudioTrack dragOwner;
    private AudioTrack.Region dragRegion, dragPreview;
    private final JLabel selectionTitle = label("NO CLIP SELECTED", 13, TEXT);
    private final JLabel selectionInfo = label("Click a waveform to edit", 11, DIM);
    private final JLabel positionInfo = label("1.1.1", 12, DIM);
    private final JComboBox<AudioTrack.Mode> quickMode = new JComboBox<>(AudioTrack.Mode.values());
    private final JSpinner quickSource = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 300.0, .01));
    private final JSpinner quickGain = new JSpinner(new SpinnerNumberModel(100, 0, 200, 1));
    private final JSpinner quickPitch = new JSpinner(new SpinnerNumberModel(0.0, -12.0, 12.0, .1));
    private final JSpinner projectTempo = new JSpinner(new SpinnerNumberModel(138, 60, 220, 1));
    private JButton quickApply, quickFit, quickAlign, muteButton, playButton, loopButton, trackMixButton;
    private final List<JButton> clipButtons = new ArrayList<>();
    private AudioTrack inspectedTrack;
    private AudioTrack.Region inspectedRegion, clickedRegion;
    private double clickedSeconds = Double.NaN;
    private int inspectedBpm = -1;
    private boolean refreshingInspector;
    private SwingWorker<Imported, Void> importJob;
    private boolean importing;
    private int lastLength = -1, lastTracks = -1;
    private double px() {
        return 2.0 * Math.pow(2, zoom.getValue() / 4.0) / Project.BAR;
    }
    private int x(double tick) {
        return LABEL + (int) Math.round(tick * px());
    }
    private int tick(int x) {
        return Math.max(0, Math.min(Project.MAX - 1, (int) Math.round((x - LABEL) / px())));
    }
    private int snapped(int t) {
        int step = switch (snap.getSelectedIndex()) {
            case 1 -> Project.STEP / 2;
            case 2 -> Project.STEP;
            case 3 -> Project.STEP * 2;
            case 4 -> Project.PPQ;
            case 5 -> Project.BAR;
            default -> 1;
        };
        return Math.max(0, Math.min((Project.MAX - 1) / step * step, (int) Math.round(t / (double) step) * step));
    }

    AudioTimeline(Studio studio, Song song, Path dir) {
        super(SwingUtilities.getWindowAncestor(studio), "RaveOS / Audio tracks & remix timeline", ModalityType.MODELESS);
        this.studio = studio;
        this.song = song;
        this.dir = dir;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.setBorder(new EmptyBorder(8, 8, 4, 8));
        snap.setSelectedIndex(2);
        projectTempo.setValue(song.bpm);
        projectTempo.setPreferredSize(new Dimension(70, 28));
        playButton = button("Play", studio::audioTogglePlayback);
        loopButton = button("Loop", () -> {
            studio.audioToggleLoop();
            updateInspector();
            });
        JButton more = button("More ▾", () -> {});
        more.addActionListener(e -> menu().show(more, 0, more.getHeight()));
        top.add(row(primary("+ Import recording", () -> importAudio(true)), playButton,
            loopButton,
            button("Undo", studio::audioUndo), button("Redo", studio::audioRedo),
            label("PROJECT BPM", 11, DIM), projectTempo,
            button("Set BPM", () -> {
            projectTempo.commitEdit();
            studio.audioApplyTempo((Integer)projectTempo.getValue());
            update();
            }), more), BorderLayout.NORTH);
        zoom.setPreferredSize(new Dimension(105, 24));
        top.add(row(clipButton("Split", this::split), clipButton("Duplicate", this::duplicate),
            clipButton("Repeat…", this::repeat), clipButton("Delete", this::deleteClip),
            label("CURSOR", 11, DIM), positionInfo, label("SNAP", 11, DIM), snap,
            label("ZOOM", 11, DIM), zoom, button("Fit", this::fit)), BorderLayout.CENTER);
        zoom.addChangeListener(e -> update());
        add(top, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        add(inspector(), BorderLayout.EAST);
        JPanel footer = new JPanel(new BorderLayout());
        status.setBorder(new EmptyBorder(6, 9, 8, 9));
        footer.add(status, BorderLayout.NORTH);
        tempoStatus.setBorder(new EmptyBorder(0, 9, 6, 9));
        footer.add(tempoStatus, BorderLayout.SOUTH);
        add(footer, BorderLayout.SOUTH);
        installKeys();
        canvas.setTransferHandler(new TransferHandler() {
            @Override public boolean canImport(TransferSupport support) {
                return !importing && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }
            @Override public boolean importData(TransferSupport support) {
                if (!canImport(support)) return false;
                try {
                    var files = (List<?>)support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (files.size() != 1 || !(files.get(0) instanceof File file)) {
                        status.setText("Drop one recording at a time.");
                        return false;
                    }
                    int at = support.isDrop() ? snapped(tick(support.getDropLocation().getDropPoint().x)) : 0;
                    startImport(file.toPath(), true, at);
                    return true;
                } catch (Exception ex) {
                    error(AudioTimeline.this, ex);
                    return false;
                }
            }
            });
        scroll.getHorizontalScrollBar().setUnitIncrement(32);
        scroll.getVerticalScrollBar().setUnitIncrement(ROW);
        setSize(1320, 620);
        setMinimumSize(new Dimension(1050, 460));
        setLocationRelativeTo(studio);
        timer = new javax.swing.Timer(50, e -> {
            if (!studio.isShowing()) {
                dispose();
                return;
            }
            if (lastLength != song.lengthPPQ || lastTracks != song.audioTracks.size()) update();
            updateInspector();
            updateTempoStatus();
            canvas.repaint();
            });
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                timer.stop();
                for (var job : tempoJobs.values()) job.cancel(true);
                tempoJobs.clear();
                requestedTempo = null;
            }
            });
        timer.start();
        update();
        updateInspector();
    }
    private JButton clipButton(String title, Ui.Action action) {
        JButton b = button(title, action);
        clipButtons.add(b);
        return b;
    }
    private JPanel inspector() {
        JPanel outer = new JPanel(new BorderLayout());
        outer.setBackground(PANEL);
        outer.setPreferredSize(new Dimension(285, 400));
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(new EmptyBorder(12, 10, 12, 10));
        p.add(label("REMIX / CLIP", 11, LIME));
        p.add(Box.createVerticalStrut(8));
        p.add(selectionTitle);
        p.add(selectionInfo);
        p.add(Box.createVerticalStrut(12));
        quickSource.setEditor(new JSpinner.NumberEditor(quickSource, "0.00"));
        quickMode.setRenderer(modeRenderer());
        quickMode.setToolTipText("Original = untouched speed; Stretch = sync without changing pitch; Repitch = classic speed/pitch change");
        quickSource.setToolTipText("Original recording tempo; 0 = unknown");
        p.add(field("Playback", quickMode));
        p.add(field("Source BPM (0 = unknown)", quickSource));
        p.add(field("Clip volume (%)", quickGain));
        p.add(field("Pitch (semitones)", quickPitch));
        quickMode.addActionListener(e -> {
            if (!refreshingInspector) quickPitch.setEnabled(inspectedRegion != null && quickMode.getSelectedItem() == AudioTrack.Mode.STRETCH);
            });
        quickApply = clipButton("Apply clip settings", this::applyQuick);
        p.add(row(quickApply));
        p.add(row(clipButton("Tempo help…", this::detectSelectedTempo), clipButton("Analyse", this::redetectTempo)));
        quickFit = clipButton("Fit to beats…", this::fitBeats);
        quickAlign = clipButton("Align beat…", this::alignBeat);
        p.add(row(quickFit, quickAlign));
        p.add(row(clipButton("← Nudge", () -> nudge(-1)), clipButton("Nudge →", () -> nudge(1))));
        p.add(row(clipButton("Fades…", this::clipMix), clipButton("Warp map…", this::warpMarkers)));
        p.add(Box.createVerticalStrut(12));
        p.add(label("TRACK", 11, LIME));
        muteButton = button("Mute", this::toggleMute);
        trackMixButton = button("Track mix…", this::settings);
        p.add(row(muteButton, trackMixButton));
        JTextArea help = new JTextArea("Drag clip to move. Drag either edge inward to trim. Click a waveform beat, then Align beat. Click ruler to seek (1/16). Right-click for more edits.\n\nStretch keeps pitch; Repitch gives classic sampler character.");
        help.setEditable(false);
        help.setFocusable(false);
        help.setLineWrap(true);
        help.setWrapStyleWord(true);
        help.setOpaque(false);
        help.setForeground(DIM);
        help.setFont(new Font("SansSerif", Font.PLAIN, 12));
        help.setRows(6);
        p.add(help);
        JScrollPane pane = new JScrollPane(p);
        pane.setBorder(null);
        pane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        outer.add(pane);
        return outer;
    }
    private ListCellRenderer<? super AudioTrack.Mode> modeRenderer() {
        return new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                String text = value == AudioTrack.Mode.STRETCH ? "Sync · keep pitch" : value == AudioTrack.Mode.REPITCH ? "Sync · classic repitch" : "Original · no sync";
                return super.getListCellRendererComponent(list, text, index, selected, focus);
            }
        };
    }
    private JPanel field(String name, JComponent input) {
        JPanel p = new JPanel(new BorderLayout(3, 3));
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(3, 0, 3, 0));
        p.add(label(name, 11, DIM), BorderLayout.NORTH);
        p.add(input);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, 57));
        return p;
    }
    private void updateInspector() {
        AudioTrack t = track >= 0 && track < song.audioTracks.size() ? song.audioTracks.get(track) : null;
        AudioTrack.Region r = t != null && clip >= 0 && clip < t.regions.size() ? t.regions.get(clip) : null;
        if (inspectedBpm != song.bpm) {
            projectTempo.setValue(song.bpm);
            inspectedBpm = song.bpm;
        }
        positionInfo.setText(RemixEdits.position(cursor));
        String transport = studio.audioPlaying() ? "Stop" : "Play";
        if (!transport.equals(playButton.getText())) {
            playButton.setText(transport);
            playButton.setIcon(StudioArt.action(transport));
        }
        loopButton.setText(studio.audioLooping() ? "Loop: On" : "Loop: Off");
        trackMixButton.setEnabled(t != null);
        muteButton.setEnabled(t != null);
        muteButton.setText(t != null && t.mute ? "Unmute" : "Mute");
        if (t != inspectedTrack || r != inspectedRegion) {
            inspectedTrack = t;
            inspectedRegion = r;
            refreshingInspector = true;
            try {
                selectionTitle.setText(r == null ? "NO CLIP SELECTED" : "CLIP " + (clip + 1) + " / " + t.regions.size());
                quickMode.setSelectedItem(r == null ? AudioTrack.Mode.ORIGINAL : r.mode());
                quickSource.setValue(r == null ? 0.0 : r.sourceBpm());
                quickGain.setValue(r == null ? 100 : r.gain());
                quickPitch.setValue(r == null ? 0.0 : r.pitch());
            } finally {
                refreshingInspector = false;
            }
        }
        String info = r == null ? "Click a waveform to edit" : RemixEdits.position(r.at()) + " · " + String.format(Locale.ROOT, "%.2f s", r.playbackFrames(song.bpm)/(double)Audio.RATE);
        selectionInfo.setText(info + (r != null && !r.anchors().isEmpty() ? " · custom map" : ""));
        quickSource.setToolTipText(r != null && !r.anchors().isEmpty() ? "Custom warp map controls timing; source BPM is reference only" : "Original recording tempo; 0 = unknown");
        for (JButton b : clipButtons) b.setEnabled(r != null);
        quickMode.setEnabled(r != null);
        quickSource.setEnabled(r != null);
        quickGain.setEnabled(r != null);
        quickPitch.setEnabled(r != null && quickMode.getSelectedItem() == AudioTrack.Mode.STRETCH);
    }
    private void applyQuick() throws Exception {
        var r = selectedClip();
        quickSource.commitEdit();
        quickGain.commitEdit();
        quickPitch.commitEdit();
        var mode = (AudioTrack.Mode)quickMode.getSelectedItem();
        double source = ((Number)quickSource.getValue()).doubleValue();
        if (source != 0 && source < 20) throw new IllegalArgumentException("Source BPM must be 0 (unknown) or 20–300.");
        if (mode != AudioTrack.Mode.ORIGINAL && source == 0 && (mode != AudioTrack.Mode.STRETCH || r.anchors().isEmpty()))
        throw new IllegalArgumentException("Enter source BPM or use Tempo help / Fit to beats.");
        if (mode != AudioTrack.Mode.STRETCH && (!r.anchors().isEmpty() || r.pitch() != 0)
            && !confirm(this, "This mode removes the custom warp map and independent pitch. Continue?")) return;
        var next = r.warp(mode, source).mix(((Number)quickGain.getValue()).intValue(), r.fadeIn(), r.fadeOut(),
            mode == AudioTrack.Mode.STRETCH ? ((Number)quickPitch.getValue()).doubleValue() : 0);
        replaceClip(next, "Clip settings applied");
    }
    private void fitBeats() {
        var r = selectedClip();
        int suggested = Math.max(1, Math.min(Project.MAX / Project.PPQ, (int)Math.round((r.end(song.bpm)-r.at())/Project.PPQ)));
        JSpinner beats = new JSpinner(new SpinnerNumberModel(suggested, 1, Project.MAX / Project.PPQ, 1));
        JPanel p = new JPanel(new GridLayout(0, 1, 4, 4));
        p.add(new JLabel("Fit this source range to a musical length, preserving pitch."));
        p.add(row(new JLabel("Beats (4 = one bar)"), beats));
        if (!r.anchors().isEmpty()) p.add(new JLabel("This replaces the existing custom warp map."));
        if (JOptionPane.showConfirmDialog(this, p, "Fit clip to beats", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
        attempt(this, () -> {
            beats.commitEdit();
            replaceClip(RemixEdits.fit(r, (Integer)beats.getValue()), "Clip fitted to " + beats.getValue() + " beats");
            });
    }
    private void nudge(int direction) {
        var r = selectedClip();
        int amount = switch (snap.getSelectedIndex()) {
            case 1 -> Project.STEP/2;
            case 2 -> Project.STEP;
            case 3 -> Project.STEP*2;
            case 4 -> Project.PPQ;
            case 5 -> Project.BAR;
            default -> 1;
        };
        int at = Math.max(0, r.at()+direction*amount);
        var next = r.move(at);
        replaceClip(next, "Clip nudged to " + RemixEdits.position(at));
        cursor = at;
        updateInspector();
    }
    private void toggleMute() {
        var t = selectedTrack();
        studio.audioCheckpoint();
        t.mute = !t.mute;
        commit();
    }
    private void menuItem(JPopupMenu m, String title, boolean enabled, Ui.Action action) {
        JMenuItem item = new JMenuItem(title);
        item.setEnabled(enabled);
        item.addActionListener(e -> attempt(this, action));
        m.add(item);
    }
    private JPopupMenu menu() {
        boolean t = track >= 0 && track < song.audioTracks.size(), r = t && clip >= 0 && clip < song.audioTracks.get(track).regions.size();
        JPopupMenu m = new JPopupMenu();
        menuItem(m, "Import clip into selected track…", t, () -> importAudio(false));
        m.addSeparator();
        menuItem(m, "Split at cursor", r, this::split);
        menuItem(m, "Duplicate", r, this::duplicate);
        menuItem(m, "Repeat…", r, this::repeat);
        menuItem(m, "Exact trim / position…", r, this::trim);
        menuItem(m, "Crossfade overlapping clips", r, this::crossfade);
        menuItem(m, "Advanced tempo / tap / known beats…", r, this::detectSelectedTempo);
        menuItem(m, "Custom warp markers…", r, this::warpMarkers);
        menuItem(m, "Clip gain / fades / pitch…", r, this::clipMix);
        menuItem(m, "Delete clip", r, this::deleteClip);
        m.addSeparator();
        menuItem(m, "Track settings…", t, this::settings);
        menuItem(m, "Remove track…", t, this::deleteTrack);
        JCheckBoxMenuItem grid = new JCheckBoxMenuItem("Show analysed source beats", beatGrid.isSelected());
        grid.addActionListener(e -> {
            beatGrid.setSelected(grid.isSelected());
            canvas.repaint();
            });
        m.add(grid);
        return m;
    }
    private void key(String stroke, String name, Ui.Action action) {
        canvas.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(stroke), name);
        canvas.getActionMap().put(name, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                attempt(AudioTimeline.this, action);
            }
            });
    }
    private void installKeys() {
        canvas.setFocusable(true);
        key("SPACE", "play", studio::audioTogglePlayback);
        key("S", "split", this::split);
        key("control D", "duplicate", this::duplicate);
        key("DELETE", "delete", this::deleteClip);
        key("control Z", "undo", studio::audioUndo);
        key("control Y", "redo", studio::audioRedo);
    }
    private void fit() {
        int width = Math.max(100, scroll.getViewport().getWidth() - LABEL - 8);
        zoom.setValue(Math.max(0, Math.min(44, (int) Math.floor(4 * Math.log(width * (double) Project.BAR / (2 * song.lengthPPQ)) / Math.log(2)))));
    }
    private void update() {
        lastLength = song.lengthPPQ;
        lastTracks = song.audioTracks.size();
        canvas.setPreferredSize(new Dimension(Math.max(700, x(song.lengthPPQ) + 160), Math.max(220, HEADER + ROW * song.audioTracks.size() + 12)));
        canvas.revalidate();
        canvas.repaint();
    }
    private AudioTrack selectedTrack() {
        if (track < 0 || track >= song.audioTracks.size()) throw new IllegalArgumentException("Select an audio track first");
        return song.audioTracks.get(track);
    }
    private AudioTrack.Region selectedClip() {
        AudioTrack t = selectedTrack();
        if (clip < 0 || clip >= t.regions.size()) throw new IllegalArgumentException("Select an audio clip first");
        return t.regions.get(clip);
    }
    private void checkCapacity(boolean newTrack) {
        if (newTrack && song.audioTracks.size() >= AudioTrack.MAX_TRACKS) throw new IllegalArgumentException("16 audio tracks maximum");
        if (song.audioTracks.stream().mapToInt(t -> t.regions.size()).sum() >= AudioTrack.MAX_REGIONS)
        throw new IllegalArgumentException("Audio region limit reached");
    }
    private int requiredLength(AudioTrack.Region r) {
        return AudioTrack.requiredEnd(r, song.bpm);
    }
    private void extendTo(int end) {
        if (end > song.lengthPPQ) song.resize(AudioTrack.wholeSteps(end));
    }
    void importNewTrack() throws Exception {
        importAudio(true);
    }
    private void commit() {
        studio.audioChanged();
        update();
        updateInspector();
    }
    private record Imported(int frames, TempoDetector.Result tempo) {}
    private void importAudio(boolean newTrack) throws Exception {
        if (importing) return;
        if (!newTrack) selectedTrack();
        checkCapacity(newTrack);
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(newTrack ? "Import full audio recording as a track" : "Add audio clip to selected track");
        chooser.setFileFilter(new FileNameExtensionFilter("Audio files", "wav", "mp3", "flac", "ogg", "opus", "m4a", "aac", "aiff", "aif", "wma", "alac", "au", "mp4", "webm"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        startImport(chooser.getSelectedFile().toPath(), newTrack, newTrack ? 0 : cursor);
    }
    private void startImport(Path source, boolean newTrack, int at) throws Exception {
        if (importing) return;
        checkCapacity(newTrack);
        String asset = "backing-" + UUID.randomUUID() + ".wav";
        Path target = Workspace.sample(dir, asset);
        AudioTrack destination = newTrack ? null : selectedTrack();
        if (at >= Project.MAX) throw new IllegalArgumentException("No room left in the arrangement");
        importing = true;
        status.setText("Decoding recording and estimating source BPM…");
        importJob = new SwingWorker<Imported, Void>() {
            @Override protected Imported doInBackground() throws Exception {
                int frames = AudioAsset.convert(source, target, AudioAsset.MAX_FRAMES);
                TempoDetector.Result result;
                try {
                    result = TempoDetector.detect(target);
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    result = TempoDetector.Result.unknown();
                }
                return new Imported(frames, result);
            }
            @Override protected void done() {
                boolean added = false;
                try {
                    Imported imported = get();
                    int frames = imported.frames();
                    if (!isDisplayable() || !studio.isShowing()) return;
                    checkCapacity(newTrack);
                    int dest = newTrack ? -1 : song.audioTracks.indexOf(destination);
                    if (!newTrack && dest < 0) throw new IllegalArgumentException("Destination track changed during import");
                    var tempo = imported.tempo();
                    AudioTrack.Region r = reviewImport(source, new AudioTrack.Region(asset, at, 0, frames), tempo);
                    if (r == null || !isDisplayable() || !studio.isShowing()) return;
                    checkCapacity(newTrack);
                    dest = newTrack ? -1 : song.audioTracks.indexOf(destination);
                    if (!newTrack && dest < 0) throw new IllegalArgumentException("Destination track changed during import");
                    int end = requiredLength(r);
                    tempos.put(asset, tempo);
                    boolean extended = end > song.lengthPPQ;
                    studio.audioCheckpoint();
                    extendTo(end);
                    if (newTrack) {
                        String name = source.getFileName().toString().replaceFirst("\\.[^.]+$", "").replaceAll("\\p{Cntrl}", "").strip();
                        if (name.isEmpty()) name = "Audio track";
                        if (name.length() > 80) name = name.substring(0, 80);
                        song.audioTracks.add(new AudioTrack(name));
                        dest = song.audioTracks.size() - 1;
                    }
                    track = dest;
                    AudioTrack t = selectedTrack();
                    t.regions.add(r);
                    clip = t.regions.size() - 1;
                    added = true;
                    commit();
                    cursor = r.at();
                    if (newTrack) fit();
                    status.setText("Imported · " + r.mode() + " · " + (r.sourceBpm() > 0 ? bpmText(r.sourceBpm()) + " → " : "")
                        + song.bpm + " BPM" + (extended ? " · arrangement extended" : ""));
                } catch (Exception e) {
                    if (isDisplayable()) {
                        status.setText("Import failed");
                        error(AudioTimeline.this, e.getCause() instanceof Exception ex ? ex : e);
                    }
                } finally {
                    importing = false;
                    importJob = null;
                    if (!added && isDisplayable()) status.setText("Import not added");
                    if (!added) try {
                        Files.deleteIfExists(target);
                    } catch (Exception ignored) {}
                }
            }
        };
        importJob.execute();
    }
    private AudioTrack.Region reviewImport(Path source, AudioTrack.Region original, TempoDetector.Result result) {
        JComboBox<AudioTrack.Mode> mode = new JComboBox<>(AudioTrack.Mode.values());
        mode.setRenderer(modeRenderer());
        mode.setSelectedItem(result.found() && result.confidence().startsWith("Strong") ? AudioTrack.Mode.STRETCH : AudioTrack.Mode.ORIGINAL);
        JSpinner tempo = new JSpinner(new SpinnerNumberModel(result.found() ? result.bpm() : 0.0, 0.0, 300.0, .01));
        tempo.setEditor(new JSpinner.NumberEditor(tempo, "0.00"));
        JCheckBox align = new JCheckBox("Trim to estimated first beat at the clip start (optional)");
        JPanel panel = new JPanel(new GridLayout(0, 1, 4, 5));
        panel.add(new JLabel(source.getFileName().toString()));
        panel.add(new JLabel("Project: " + song.bpm + " BPM · " + AudioAsset.duration(original.frames())));
        panel.add(new JLabel(result.found() ? "Estimate: " + bpmText(result.bpm()) + " BPM · " + result.confidence() : "No reliable tempo estimate. Enter a known BPM, or keep Original."));
        panel.add(row(new JLabel("Source BPM (0 = unknown)"), tempo));
        if (result.found()) {
            JPanel choices = row(new JLabel("Candidates:"), button(bpmText(result.bpm()), () -> tempo.setValue(result.bpm())));
            for (double alt:result.alternatives()) choices.add(button(bpmText(alt), () -> tempo.setValue(alt)));
            panel.add(choices);
        }
        panel.add(row(new JLabel("Playback"), mode));
        panel.add(new JLabel("Stretch keeps pitch; Repitch changes speed and pitch; Original does neither."));
        align.setEnabled(RemixEdits.suggestedBeat(original.warp(AudioTrack.Mode.ORIGINAL, result.found()?result.bpm():0), result) >= 0);
        panel.add(align);
        panel.add(new JLabel("Beat phase is not a downbeat. Vocal-only estimates can be wrong."));
        JLabel preview = new JLabel();
        panel.add(preview);
        Runnable refresh = () -> {
            try {
                double v = ((Number)tempo.getValue()).doubleValue();
                var r = original.warp((AudioTrack.Mode)mode.getSelectedItem(), v);
                int phase = RemixEdits.suggestedBeat(r, result);
                align.setEnabled(phase >= 0);
                if (phase < 0) align.setSelected(false);
                if (align.isSelected() && phase > 0) r = r.range(r.at(), r.offset()+phase, r.frames()-phase);
                int end = requiredLength(r);
                preview.setText(String.format(Locale.ROOT, "Result: %.2f seconds · ends near %s", r.playbackFrames(song.bpm)/(double)Audio.RATE, RemixEdits.position(end)));
            } catch (IllegalArgumentException ex) {
                preview.setText("Check source tempo or arrangement length.");
            }
        };
        tempo.addChangeListener(e -> refresh.run());
        mode.addActionListener(e -> refresh.run());
        align.addActionListener(e -> refresh.run());
        refresh.run();
        while (JOptionPane.showConfirmDialog(this, panel, "Import & sync recording", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            try {
                tempo.commitEdit();
                var r = original.warp((AudioTrack.Mode)mode.getSelectedItem(), ((Number)tempo.getValue()).doubleValue());
                int phase = RemixEdits.suggestedBeat(r, result);
                if (align.isSelected() && phase > 0) r = r.range(r.at(), r.offset()+phase, r.frames()-phase);
                requiredLength(r);
                return r;
            } catch (Exception ex) {
                error(this, ex);
            }
        }
        return null;
    }
    private String selectedTempoAsset() {
        if (track < 0 || track >= song.audioTracks.size()) return null;
        var regions = song.audioTracks.get(track).regions;
        if (clip >= 0 && clip < regions.size()) return regions.get(clip).asset();
        return regions.size() == 1 ? regions.get(0).asset() : null;
    }
    private static String bpmText(double bpm) {
        return String.format(Locale.ROOT, "%.2f", bpm).replaceFirst("\\.?0+$", "");
    }
    private void updateTempoStatus() {
        String asset = selectedTempoAsset();
        String text = "Select an audio clip to adjust tempo, pitch and volume.";
        if (asset != null) {
            var regions = song.audioTracks.get(track).regions;
            var r = regions.get(clip >= 0 && clip < regions.size() ? clip : 0);
            text = r.mode() + " · " + (r.sourceBpm() > 0 ? bpmText(r.sourceBpm()) + (r.mode() == AudioTrack.Mode.ORIGINAL ? " BPM source" : " → " + song.bpm + " BPM") : "source BPM unset");
            if (!r.anchors().isEmpty()) text += " · " + r.anchors().size() + " warp markers";
            if (r.pitch() != 0) text += String.format(Locale.ROOT, " · %+.2f st", r.pitch());
            if (r.mode() == AudioTrack.Mode.REPITCH) text += String.format(Locale.ROOT, " · %+.2f st", 12 * Math.log(r.speed(song.bpm)) / Math.log(2));
            if (tempoJobs.containsKey(asset)) text += " · analysing…";
            else if (tempoFailures.contains(asset)) text += " · analysis failed; enter BPM manually";
            else if (tempos.containsKey(asset) && tempos.get(asset).found()) text += " · " + tempos.get(asset).confidence();
        }
        if (!text.equals(tempoStatus.getText())) tempoStatus.setText(text);
    }
    private void selectSingleClip() {
        if (clip < 0 && selectedTrack().regions.size() == 1) clip = 0;
        selectedClip();
    }
    private void detectSelectedTempo() {
        selectSingleClip();
        String asset = selectedClip().asset();
        showTempo(asset, tempos.getOrDefault(asset, TempoDetector.Result.unknown()));
    }
    private void redetectTempo() {
        selectSingleClip();
        String asset = selectedClip().asset();
        tempos.remove(asset);
        requestedTempo = asset;
        analyseTempo(asset);
    }
    private void analyseTempo(String asset) {
        if (tempos.containsKey(asset) || tempoJobs.containsKey(asset)) return;
        tempoFailures.remove(asset);
        SwingWorker<TempoDetector.Result, Void> job = new SwingWorker<>() {
            @Override protected TempoDetector.Result doInBackground() throws Exception {
                return TempoDetector.detect(Workspace.sample(dir, asset));
            }
            @Override protected void done() {
                tempoJobs.remove(asset);
                if (!isDisplayable() || !studio.isShowing() || isCancelled()) return;
                boolean show = asset.equals(requestedTempo) && asset.equals(selectedTempoAsset());
                if (asset.equals(requestedTempo)) requestedTempo = null;
                TempoDetector.Result result;
                try {
                    result = get();
                    tempos.put(asset, result);
                } catch (Exception e) {
                    tempoFailures.add(asset);
                    updateTempoStatus();
                    if (show) error(AudioTimeline.this, e.getCause() instanceof Exception ex ? ex : e);
                    return;
                }
                updateTempoStatus();
                canvas.repaint();
                if (show) attempt(AudioTimeline.this, () -> showTempo(asset, result));
            }
        };
        tempoJobs.put(asset, job);
        updateTempoStatus();
        job.execute();
    }
    private void showTempo(String asset, TempoDetector.Result result) {
        if (!asset.equals(selectedTempoAsset())) return;
        selectSingleClip();
        var original = selectedClip();
        JPanel panel = new JPanel(new GridLayout(0, 1, 5, 6));
        panel.add(new JLabel("Original: unchanged speed and pitch. Stretch: synced, original pitch."));
        panel.add(new JLabel("Repitch: synced, classic speed/pitch change."));
        panel.add(new JLabel("Project BPM: " + song.bpm + " · source BPM is the recording's original tempo."));
        panel.add(new JLabel(result.found() ? "Estimated source: " + bpmText(result.bpm()) + " BPM · " + result.confidence()
            : "No cached estimate. Re-analyse BPM or enter the original tempo manually."));
        JComboBox<AudioTrack.Mode> mode = new JComboBox<>(AudioTrack.Mode.values());
        mode.setSelectedItem(original.mode());
        JSpinner source = new JSpinner(new SpinnerNumberModel(original.sourceBpm() > 0 ? original.sourceBpm()
            : result.found() ? result.bpm() : (double) song.bpm, 20.0, 300.0, 0.01));
        source.setEditor(new JSpinner.NumberEditor(source, "0.00"));
        JCheckBox known = new JCheckBox("Source BPM is known", original.sourceBpm() > 0 || result.found());
        panel.add(row(new JLabel("Playback mode:"), mode));
        panel.add(row(new JLabel("Source BPM:"), source, known));
        if (result.found()) {
            JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
            options.add(new JLabel("Detected candidates:"));
            options.add(button(bpmText(result.bpm()), () -> {
                source.setValue(result.bpm());
                known.setSelected(true);
                }));
            for (double alt : result.alternatives())
            options.add(button(bpmText(alt), () -> {
                source.setValue(alt);
                known.setSelected(true);
                }));
            panel.add(options);
        }
        ArrayDeque<Long> taps = new ArrayDeque<>();
        long[] lastTap = {
            0
        };
        JLabel tapHint = new JLabel("Tap at least 4 beats to estimate source BPM.");
        JButton tap = button("Tap tempo", () -> {
            long now = System.nanoTime();
            if (lastTap[0] != 0) {
                long interval = now - lastTap[0];
                if (interval > 3_000_000_000L || interval < 200_000_000L) taps.clear();
                else {
                    taps.addLast(interval);
                    if (taps.size() > 8) taps.removeFirst();
                }
            }
            lastTap[0] = now;
            if (taps.size() >= 3) {
                long[] sorted = taps.stream().mapToLong(Long::longValue).sorted().toArray();
                double value = 60_000_000_000.0 / ((sorted[(sorted.length-1)/2] + sorted[sorted.length/2]) / 2.0);
                if (value >= 20 && value <= 300) {
                    source.setValue(Math.round(value * 100) / 100.0);
                    known.setSelected(true);
                    tapHint.setText("Tapped: " + bpmText(value) + " BPM");
                } else tapHint.setText("Tapped tempo outside 20–300 BPM.");
            } else tapHint.setText("Keep tapping…");
            });
        panel.add(row(tap, tapHint));
        JCheckBox all = new JCheckBox("Apply to all clips using this recording", true);
        panel.add(all);
        JTextField first = new JTextField("0.000", 7), last = new JTextField("4.000", 7), intervals = new JTextField("8", 4);
        panel.add(row(new JLabel("Known beat A (s)"), first, new JLabel("Beat B (s)"), last, new JLabel("Beat intervals"), intervals,
            button("Calculate BPM", () -> {
            double a = Double.parseDouble(first.getText()), b = Double.parseDouble(last.getText());
            int n = Integer.parseInt(intervals.getText());
            double v = 60.0*n/(b-a);
            if (!Double.isFinite(a) || !Double.isFinite(b) || a < 0 || b <= a || n < 1 || !Double.isFinite(v) || v < 20 || v > 300)
            throw new IllegalArgumentException("Use two ordered beat times and a valid beat interval count (20–300 BPM)");
            source.setValue(Math.round(v * 100.0) / 100.0);
            known.setSelected(true);
            })));
        panel.add(new JLabel("Use Align beat for phase; Warp markers for recordings whose tempo varies."));
        if (Double.isFinite(result.phaseSeconds())) panel.add(new JLabel(String.format(Locale.ROOT,
            "Estimated beat phase: %.3f s (concentration %.2f; not a detected downbeat)", result.phaseSeconds(), result.phaseStrength())));
        panel.add(new JLabel("Changing to Original or Repitch clears custom markers and independent pitch."));
        Object[] choices = {
            "Apply warp", "Apply source BPM to project", "Cancel"
        };
        int choice = JOptionPane.showOptionDialog(this, panel, "RaveOS / Audio warp & tempo",
            JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, choices, choices[0]);
        if (choice < 0 || choice == 2 || !studio.isShowing() || !asset.equals(selectedTempoAsset())) return;
        attempt(this, () -> {
            source.commitEdit();
            double tempo = known.isSelected() ? ((Number) source.getValue()).doubleValue() : 0;
            AudioTrack.Mode playback = (AudioTrack.Mode) mode.getSelectedItem();
            if (choice == 1) {
                if (tempo < 60 || tempo > 220) throw new IllegalArgumentException("Set a known source BPM within the project range (60–220).");
                studio.audioApplyTempo((int) Math.round(tempo));
                update();
                return;
            }
            if (playback != AudioTrack.Mode.ORIGINAL && tempo == 0 && (playback != AudioTrack.Mode.STRETCH || original.anchors().isEmpty()))
            throw new IllegalArgumentException("Stretch and Repitch require a source BPM or an explicit stretch map.");
            if (playback != AudioTrack.Mode.STRETCH && song.audioTracks.stream().flatMap(t -> t.regions.stream()).anyMatch(r -> r.asset().equals(asset) && (!r.anchors().isEmpty() || r.pitch() != 0))
                && !confirm(this, "Switching mode removes custom warp markers and independent pitch on affected clips. Continue?")) return;
            var replacements = new ArrayList<AudioTrack>();
            for (int i = 0; i < song.audioTracks.size(); i++) {
                AudioTrack copy = song.audioTracks.get(i).copy();
                for (int j = 0; j < copy.regions.size(); j++) {
                    var r = copy.regions.get(j);
                    if (r.asset().equals(asset) && (all.isSelected() || (i == track && j == clip)))
                    copy.regions.set(j, r.warp(playback, tempo));
                }
                replacements.add(copy);
            }
            int end = AudioTrack.requiredLength(replacements, song.bpm);
            studio.audioCheckpoint();
            extendTo(end);
            for (int i = 0; i < replacements.size(); i++) {
                var regions = song.audioTracks.get(i).regions;
                regions.clear();
                regions.addAll(replacements.get(i).regions);
            }
            commit();
            status.setText(playback + " applied · project tempo " + song.bpm + " BPM");
            });
    }
    private void split() {
        var r = selectedClip();
        checkCapacity(false);
        List<AudioTrack.Region> halves = r.split(cursor, song.bpm);
        studio.audioCheckpoint();
        AudioTrack t = selectedTrack();
        t.regions.set(clip, halves.get(0));
        t.regions.add(clip + 1, halves.get(1));
        clip++;
        commit();
        status.setText("Clip split at " + RemixEdits.position(cursor));
    }
    private void duplicate() {
        var r = selectedClip();
        checkCapacity(false);
        int at = requiredLength(r);
        var copy = r.move(at);
        int end = requiredLength(copy);
        studio.audioCheckpoint();
        extendTo(end);
        AudioTrack t = selectedTrack();
        t.regions.add(clip + 1, copy);
        clip++;
        commit();
    }
    private void replaceClip(AudioTrack.Region next, String message) {
        if (next.equals(selectedClip())) return;
        int end = requiredLength(next);
        studio.audioCheckpoint();
        extendTo(end);
        selectedTrack().regions.set(clip, next);
        commit();
        status.setText(message);
    }
    private void repeat() {
        var r = selectedClip();
        int period = requiredLength(r) - r.at();
        JSpinner copies = new JSpinner(new SpinnerNumberModel(4, 1, 128, 1));
        JSpinner spacing = new JSpinner(new SpinnerNumberModel(period / (double)Project.PPQ, 1.0 / Project.PPQ, Project.MAX / (double)Project.PPQ, .25));
        spacing.setEditor(new JSpinner.NumberEditor(spacing, "0.######"));
        JPanel panel = new JPanel(new GridLayout(0, 2, 6, 6));
        panel.add(new JLabel("Additional copies"));
        panel.add(copies);
        panel.add(new JLabel("Spacing in beats (4 = one bar)"));
        panel.add(spacing);
        if (JOptionPane.showConfirmDialog(this, panel, "Repeat audio clip", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        try {
            copies.commitEdit();
            spacing.commitEdit();
        } catch (java.text.ParseException ex) {
            throw new IllegalArgumentException("Enter valid repeat values", ex);
        }
        int count = ((Number)copies.getValue()).intValue(), step = Math.max(1, (int)Math.round(((Number)spacing.getValue()).doubleValue()*Project.PPQ));
        if (song.audioTracks.stream().mapToInt(t -> t.regions.size()).sum() + count > AudioTrack.MAX_REGIONS)
        throw new IllegalArgumentException("Audio region limit reached");
        List<AudioTrack.Region> next = new ArrayList<>();
        int end = 0;
        for (int i = 1; i <= count; i++) {
            long pos = r.at() + (long)i * step;
            if (pos >= Project.MAX) throw new IllegalArgumentException("Repeated clips exceed arrangement limit");
            var n = r.move((int)pos);
            next.add(n);
            end = Math.max(end, requiredLength(n));
        }
        studio.audioCheckpoint();
        extendTo(end);
        selectedTrack().regions.addAll(clip + 1, next);
        clip += count;
        commit();
        status.setText(count + " repeated clips added");
    }
    private void clipMix() {
        selectSingleClip();
        var r = selectedClip();
        JSpinner gain = new JSpinner(new SpinnerNumberModel(r.gain(), 0, 200, 1));
        JSpinner in = new JSpinner(new SpinnerNumberModel(r.fadeIn(), 0, 30000, 1));
        JSpinner out = new JSpinner(new SpinnerNumberModel(r.fadeOut(), 0, 30000, 1));
        JSpinner pitch = new JSpinner(new SpinnerNumberModel(r.pitch(), -12.0, 12.0, .01));
        pitch.setEnabled(r.mode() == AudioTrack.Mode.STRETCH);
        JPanel p = new JPanel(new GridLayout(0, 2, 8, 6));
        p.add(new JLabel("Clip gain (%)"));
        p.add(gain);
        p.add(new JLabel("Fade in (ms)"));
        p.add(in);
        p.add(new JLabel("Fade out (ms)"));
        p.add(out);
        p.add(new JLabel("Pitch (semitones, Stretch mode)"));
        p.add(pitch);
        p.add(new JLabel("Minimum safety fade: 2 ms"));
        p.add(new JLabel("Pitch does not alter clip duration"));
        if (JOptionPane.showConfirmDialog(this, p, "Clip mix / pitch", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        attempt(this, () -> {
            gain.commitEdit();
            in.commitEdit();
            out.commitEdit();
            pitch.commitEdit();
            replaceClip(r.mix(((Number)gain.getValue()).intValue(), ((Number)in.getValue()).intValue(),
                ((Number)out.getValue()).intValue(), ((Number)pitch.getValue()).doubleValue()), "Clip mix updated");
            });
    }
    private void crossfade() {
        selectSingleClip();
        var r = selectedClip();
        var list = selectedTrack().regions;
        int other = -1;
        long overlap = 0;
        boolean selectedFirst = true;
        long a = AudioTrack.frames(r.at(), song.bpm), b = a+r.playbackFrames(song.bpm);
        for (int i = 0; i < list.size(); i++) {
            if (i == clip) continue;
            var q = list.get(i);
            long c = AudioTrack.frames(q.at(), song.bpm), d = c+q.playbackFrames(song.bpm);
            if (!(a<c && c<b && b<d || c<a && a<d && d<b)) continue;
            long n = Math.min(b, d)-Math.max(a, c);
            if (n > overlap) {
                other = i;
                overlap = n;
                selectedFirst = a<c;
            }
        }
        if (other < 0) throw new IllegalArgumentException("Overlap the end of one clip with the beginning of another on this track first");
        int ms = (int)Math.round(overlap*1000.0/Audio.RATE);
        if (ms < 2 || ms > 30000) throw new IllegalArgumentException("Crossfade overlap must be 2–30000 ms");
        var q = list.get(other);
        var left = selectedFirst ? r : q;
        var right = selectedFirst ? q : r;
        if (!confirm(this, "Apply complementary " + ms + " ms fades to the largest overlapping clip pair?")) return;
        studio.audioCheckpoint();
        list.set(selectedFirst ? clip : other, left.mix(left.gain(), left.fadeIn(), ms, left.pitch()));
        list.set(selectedFirst ? other : clip, right.mix(right.gain(), ms, right.fadeOut(), right.pitch()));
        commit();
        status.setText("Crossfade applied · " + ms + " ms");
    }
    private void alignBeat() {
        selectSingleClip();
        var r = selectedClip();
        var result = tempos.getOrDefault(r.asset(), TempoDetector.Result.unknown());
        double suggested = 0;
        if (result.found() && Double.isFinite(result.phaseSeconds()) && result.phaseStrength() >= .20
            && (r.sourceBpm() == 0 || Math.abs(r.sourceBpm()-result.bpm()) < .15)) {
            double period = 60 / result.bpm(), start = r.offset() / (double)Audio.RATE;
            double first = result.phaseSeconds() + Math.ceil((start-result.phaseSeconds())/period)*period;
            suggested = Math.max(0, first-start);
            if (suggested*Audio.RATE >= r.frames()) suggested = 0;
        }
        final double detected = suggested;
        boolean clicked = clickedRegion == r && Double.isFinite(clickedSeconds);
        JTextField source = new JTextField(String.format(Locale.ROOT, "%.6f", clicked ? clickedSeconds : suggested));
        JTextField target = new JTextField(RemixEdits.position(cursor));
        JCheckBox trimBefore = new JCheckBox("Trim pre-roll at that beat instead of moving the whole clip");
        trimBefore.setEnabled(r.anchors().isEmpty());
        JPanel p = new JPanel(new GridLayout(0, 1, 4, 5));
        p.add(new JLabel("Align a known beat, not necessarily the first vocal syllable."));
        p.add(row(new JLabel("Source beat (seconds from clip trim start)"), source));
        JPanel shortcuts = row();
        if (RemixEdits.suggestedBeat(r, result) >= 0) shortcuts.add(button("Use detected beat", () -> source.setText(String.format(Locale.ROOT, "%.6f", detected))));
        if (clicked) shortcuts.add(button("Use clicked waveform point", () -> source.setText(String.format(Locale.ROOT, "%.6f", clickedSeconds))));
        if (shortcuts.getComponentCount() > 0) p.add(shortcuts);
        p.add(row(new JLabel("Target (bar.beat.step; e.g. 2.1.1)"), target));
        p.add(trimBefore);
        p.add(new JLabel("An analysed phase is only a suggestion. Audition against the drums."));
        if (JOptionPane.showConfirmDialog(this, p, "Align source beat to project", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        double sec = Double.parseDouble(source.getText());
        int tick = RemixEdits.parsePosition(target.getText());
        if (!Double.isFinite(sec) || sec < 0 || sec * Audio.RATE >= r.frames() || tick < 0 || tick >= Project.MAX)
        throw new IllegalArgumentException("Invalid beat time or target position");
        int frame = (int)Math.round(sec * Audio.RATE);
        if (frame >= r.frames()) throw new IllegalArgumentException("Beat is outside clip");
        AudioTrack.Region next;
        if (trimBefore.isSelected()) next = r.range(tick, r.offset()+frame, r.frames()-frame);
        else {
            int position = tick - (int)Math.round(AudioTrack.ticks(Math.round(r.outputPosition(frame, song.bpm)), song.bpm));
            if (position < 0) throw new IllegalArgumentException("Beat alignment would start before the project. Choose a later target or trim pre-roll.");
            next = r.move(position);
        }
        replaceClip(next, "Beat aligned to " + RemixEdits.position(tick) + " · verify by ear");
    }
    private void warpMarkers() {
        selectSingleClip();
        var r = selectedClip();
        JTextArea area = new JTextArea(10, 36);
        StringBuilder text = new StringBuilder();
        if (r.anchors().isEmpty()) {
            int ticks = Math.max(1, (int)Math.round(AudioTrack.ticks(r.playbackFrames(song.bpm), song.bpm)));
            text.append(String.format(Locale.ROOT, "%.6f, %d%n", r.frames()/(double)Audio.RATE, ticks));
        } else for (var a : r.anchors()) text.append(String.format(Locale.ROOT, "%.6f, %d%n", a.source()/(double)Audio.RATE, a.tick()));
        area.setText(text.toString());
        JPanel p = new JPanel(new BorderLayout(4, 6));
        JPanel hints = new JPanel(new GridLayout(0, 1, 2, 2));
        hints.add(new JLabel("Each line: source seconds from trim start, target PPQ from clip start."));
        hints.add(new JLabel("(0,0) is implicit. Last line must match the clip's exact source end."));
        hints.add(new JLabel("480 PPQ = beat · 1920 = bar. Both columns must increase."));
        hints.add(new JLabel("Example: put a vocal attack at the next beat with 0.48, 480."));
        hints.add(new JLabel("Stretch preserves pitch; markers guide timing, not waveform-level transient placement."));
        p.add(hints, BorderLayout.NORTH);
        p.add(new JScrollPane(area), BorderLayout.CENTER);
        Object[] options = {
            "Apply markers", "Clear markers", "Cancel"
        };
        int option = JOptionPane.showOptionDialog(this, p, "Custom warp map", JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (option < 0 || option == 2) return;
        if (option == 1) {
            if (r.anchors().isEmpty()) return;
            double bpm = r.sourceBpm() > 0 ? r.sourceBpm() : r.anchors().get(r.anchors().size()-1).tick()*60.0*Audio.RATE/(r.frames()*(double)Project.PPQ);
            replaceClip(r.warp(AudioTrack.Mode.STRETCH, bpm).map(List.of()), "Custom markers cleared");
            return;
        }
        List<AudioTrack.Anchor> markers = new ArrayList<>();
        for (String line : area.getText().split("\\R")) {
            if (line.isBlank()) continue;
            String[] values = line.split(",", -1);
            if (values.length != 2) throw new IllegalArgumentException("Use source seconds, target PPQ on each line");
            double time = Double.parseDouble(values[0].strip());
            if (!Double.isFinite(time) || time < 0 || time*Audio.RATE > r.frames()+.5) throw new IllegalArgumentException("Marker outside source trim");
            int frame = (int)Math.round(time*Audio.RATE), target = Integer.parseInt(values[1].strip());
            if (frame == 0 && target == 0 && markers.isEmpty()) continue;
            markers.add(new AudioTrack.Anchor(frame, target));
        }
        if (markers.isEmpty()) throw new IllegalArgumentException("Enter at least the end marker, or use Clear markers");
        replaceClip(r.map(markers), "Custom warp map applied · " + markers.size() + " markers");
    }
    private void trim() throws Exception {
        var r = selectedClip();
        int max = AudioAsset.inspect(Workspace.sample(dir, r.asset()));
        JTextField at = new JTextField("" + r.at()), from = new JTextField(String.format(Locale.ROOT, "%.6f", r.offset()/(double)Audio.RATE)), duration = new JTextField(String.format(Locale.ROOT, "%.6f", r.frames()/(double)Audio.RATE));
        JPanel p = new JPanel(new GridLayout(0, 2, 8, 6));
        p.add(new JLabel("Position (PPQ)"));
        p.add(at);
        p.add(new JLabel("Source offset (seconds)"));
        p.add(from);
        p.add(new JLabel("Source duration (seconds)"));
        p.add(duration);
        if (JOptionPane.showConfirmDialog(this, p, "Non-destructive trim", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        double start = Double.parseDouble(from.getText()), len = Double.parseDouble(duration.getText());
        if (!Double.isFinite(start) || !Double.isFinite(len) || start < 0 || len <= 0 || (start + len) * Audio.RATE > max + .5) throw new IllegalArgumentException("Invalid source range");
        var next = r.range(Integer.parseInt(at.getText()), (int)Math.round(start*Audio.RATE), (int)Math.round(len*Audio.RATE));
        if ((long)next.offset()+next.frames()>max) throw new IllegalArgumentException("Trim exceeds the source");
        int end = requiredLength(next);
        studio.audioCheckpoint();
        extendTo(end);
        selectedTrack().regions.set(clip, next);
        commit();
    }
    private void deleteClip() {
        selectedClip();
        studio.audioCheckpoint();
        selectedTrack().regions.remove(clip);
        clip = -1;
        commit();
    }
    private void deleteTrack() {
        selectedTrack();
        if (!confirm(this, "Remove this audio track and all its clips?")) return;
        studio.audioCheckpoint();
        song.audioTracks.remove(track);
        track = -1;
        clip = -1;
        commit();
    }
    private void settings() {
        var t = selectedTrack();
        JTextField name = new JTextField(t.name);
        JSlider gain = new JSlider(0, 100, t.gain), pan = new JSlider(-100, 100, t.pan);
        JCheckBox mute = new JCheckBox("Mute", t.mute);
        JPanel p = new JPanel(new GridLayout(0, 2, 8, 6));
        p.add(new JLabel("Name"));
        p.add(name);
        p.add(new JLabel("Volume (0–100)"));
        p.add(gain);
        p.add(new JLabel("Pan (L–R)"));
        p.add(pan);
        p.add(mute);
        if (JOptionPane.showConfirmDialog(this, p, "Audio track settings", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        String n = name.getText().strip();
        if (n.isBlank() || n.length()>80 || n.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Use a name of 1–80 characters");
        studio.audioCheckpoint();
        t.name = n;
        t.gain = gain.getValue();
        t.pan = pan.getValue();
        t.mute = mute.isSelected();
        commit();
    }
    private Wave waveform(String name) {
        Wave cached = wave.get(name);
        if (cached != null || wave.containsKey(name)) return cached;
        if (pendingWave.size() >= 2 || !pendingWave.add(name)) return null;
        new SwingWorker<Wave, Void>() {
            @Override protected Wave doInBackground() throws Exception {
                AudioAsset a = AudioAsset.open(Workspace.sample(dir, name));
                int bins = Math.min(WAVE_BINS, a.frames);
                float[] data = new float[bins];
                for (int i = 0; i<bins; i++) {
                    if ((i & 127) == 0) Audio.check(null);
                    int begin = (int)((long)i*a.frames/bins), end = (int)((long)(i+1)*a.frames/bins);
                    float peak = 0;
                    for (int f = begin; f<end; f++) peak = Math.max(peak, Math.max(Math.abs(a.left(f)), Math.abs(a.right(f))));
                    data[i] = peak;
                }
                return new Wave(data, a.frames);
            }
            @Override protected void done() {
                pendingWave.remove(name);
                if (!isDisplayable()) return;
                try {
                    wave.put(name, get());
                } catch (Exception e) {
                    wave.put(name, null);
                }
                canvas.repaint();
            }
        }.execute();
        return null;
    }
    private final class Canvas extends JPanel {
        Canvas() {
            setBackground(BG);
            MouseAdapter mouse = new MouseAdapter() {
                private void select(MouseEvent e) {
                    dragPreview = null;
                    dragRegion = null;
                    dragOwner = null;
                    dragTrack = -1;
                    dragEdge = 0;
                    if (e.getY()<HEADER) {
                        if (e.getX() >= LABEL) {
                            cursor = snapped(tick(e.getX()));
                            studio.audioSeek(cursor);
                        }
                        updateInspector();
                        repaint();
                        return;
                    }
                    int index = (e.getY()-HEADER)/ROW;
                    clickedRegion = null;
                    clickedSeconds = Double.NaN;
                    track = index<song.audioTracks.size()?index:-1;
                    clip = -1;
                    if (track >= 0 && e.getX() >= LABEL) {
                        cursor = snapped(tick(e.getX()));
                        var regions = selectedTrack().regions;
                        for (int i = regions.size()-1; i >= 0; i--) {
                            var r = regions.get(i);
                            int a = x(r.at()), b = Math.max(a+4, x(r.end(song.bpm)));
                            if (e.getX() >= a && e.getX()<b) {
                                clip = i;
                                dragStartX = e.getX();
                                dragStartY = e.getY();
                                dragOriginal = r.at();
                                dragOwner = selectedTrack();
                                dragRegion = r;
                                clickedRegion = r;
                                double output = Math.max(0, Math.min(r.playbackFrames(song.bpm)-1, (e.getX()-a)/(double)Math.max(1, b-a)*r.playbackFrames(song.bpm)));
                                clickedSeconds = Math.min(r.frames()-1, r.sourcePosition(output, song.bpm))/Audio.RATE;
                                if (b-a >= 18) {
                                    if (e.getX()-a <= 7) dragEdge = -1;
                                    else if (b-e.getX() <= 7) dragEdge = 1;
                                }
                                break;
                            }
                        }
                    }
                    updateInspector();
                    repaint();
                }
                @Override public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    select(e);
                    if (e.isPopupTrigger()) {
                        menu().show(Canvas.this, e.getX(), e.getY());
                        dragRegion = null;
                    }
                }
                @Override public void mouseDragged(MouseEvent e) {
                    if (dragRegion == null || !SwingUtilities.isLeftMouseButton(e) || Math.abs(e.getX()-dragStartX)<3 && Math.abs(e.getY()-dragStartY)<3 && dragPreview == null)return;
                    if (track<0 || track >= song.audioTracks.size() || song.audioTracks.get(track) != dragOwner || clip<0 || clip >= dragOwner.regions.size() || dragOwner.regions.get(clip) != dragRegion) {
                        dragPreview = null;
                        dragRegion = null;
                        repaint();
                        return;
                    }
                    var r = dragRegion;
                    try {
                        int delta = (int)Math.round((e.getX()-dragStartX)/px());
                        if (dragEdge != 0) {
                            int boundary = dragEdge<0?r.at():(int)Math.round(r.end(song.bpm));
                            int cut = snapped(boundary+delta);
                            dragPreview = RemixEdits.trim(r, cut, song.bpm, dragEdge<0);
                            dragTrack = track;
                        } else {
                            int at = delta == 0?dragOriginal:snapped(dragOriginal+delta);
                            dragPreview = r.move(at);
                            requiredLength(dragPreview);
                            int target = (e.getY()-HEADER)/ROW;
                            dragTrack = e.getY() >= HEADER && target<song.audioTracks.size()?target:track;
                        }
                        status.setText((dragEdge == 0?"Move to ":"Trim · start ")+RemixEdits.position(dragPreview.at())+" · end "+RemixEdits.position(requiredLength(dragPreview)));
                    } catch (IllegalArgumentException ex) {
                        dragPreview = null;
                        status.setText("Outside valid edit range · move back inside the clip or project");
                    }
                    repaint();
                }
                @Override public void mouseReleased(MouseEvent e) {
                    if (e.isPopupTrigger()) {
                        select(e);
                        menu().show(Canvas.this, e.getX(), e.getY());
                        dragRegion = null;
                        return;
                    }
                    var next = dragPreview;
                    var original = dragRegion;
                    var owner = dragOwner;
                    int dest = dragTrack;
                    dragPreview = null;
                    dragRegion = null;
                    dragOwner = null;
                    dragTrack = -1;
                    if (next != null) attempt(AudioTimeline.this, () -> {
                        if (track<0 || track >= song.audioTracks.size() || song.audioTracks.get(track) != owner || clip<0 || clip >= owner.regions.size() || owner.regions.get(clip) != original || dest<0 || dest >= song.audioTracks.size())return;
                        if (next.equals(original) && dest == track)return;
                        int end = requiredLength(next);
                        studio.audioCheckpoint();
                        extendTo(end);
                        if (dest == track) owner.regions.set(clip, next);
                        else {
                            owner.regions.remove(clip);
                            track = dest;
                            selectedTrack().regions.add(next);
                            clip = selectedTrack().regions.size()-1;
                        }
                        cursor = next.at();
                        commit();
                        status.setText("Clip edited · " + RemixEdits.position(cursor));
                        });
                    repaint();
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }
        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D)graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setFont(Ui.font(Font.PLAIN, 12));
                Rectangle bounds = g.getClipBounds();
                g.setColor(PANEL);
                g.fillRect(0, 0, getWidth(), HEADER);
                g.setColor(DIM);
                g.drawString("AUDIO TRACKS", 12, 20);
                if (px()*Project.PPQ >= 12) {
                    int first = Math.max(0, (int)((bounds.x-LABEL)/px()/Project.PPQ));
                    int last = Math.min(song.lengthPPQ/Project.PPQ, (int)((bounds.x+bounds.width-LABEL)/px()/Project.PPQ)+1);
                    g.setColor(new Color(0x262E3B));
                    for (int beat = first; beat <= last; beat++) if (beat%4 != 0) {
                        int bx = x(beat*(double)Project.PPQ);
                        g.drawLine(bx, HEADER, bx, getHeight());
                    }
                }
                for (int bar = 0; bar <= Math.min(256, (song.lengthPPQ+Project.BAR-1)/Project.BAR); bar++) {
                    int bx = x(bar*(double)Project.BAR);
                    if (bx<bounds.x-80 || bx>bounds.x+bounds.width)continue;
                    g.setColor(LINE);
                    g.drawLine(bx, 0, bx, getHeight());
                    g.setColor(DIM);
                    g.drawString(""+(bar+1), bx+3, 20);
                }
                for (int i = 0; i<song.audioTracks.size(); i++) {
                    AudioTrack t = song.audioTracks.get(i);
                    int y = HEADER+i*ROW;
                    g.setColor(i == track?Ui.SELECTION:PANEL);
                    g.fillRect(0, y, LABEL-1, ROW-1);
                    Color accent = Ui.COLORS[i % Ui.COLORS.length];
                    g.setColor(accent);
                    g.fillRect(0, y, 3, ROW-1);
                    g.setColor(TEXT);
                    String name = t.name;
                    while (name.length()>1 && g.getFontMetrics().stringWidth(name)>LABEL-18)name = name.substring(0, name.length()-1);
                    g.drawString(name, 8, y+22);
                    g.setColor(DIM);
                    g.drawString((t.mute?"MUTED · ":"")+t.gain+"% · "+t.regions.size()+" clips", 8, y+43);
                    g.setColor(LINE);
                    g.drawLine(0, y+ROW-1, getWidth(), y+ROW-1);
                    for (int j = 0; j<t.regions.size(); j++) {
                        var r = t.regions.get(j);
                        if (i == track && j == clip && dragPreview != null && dragTrack == track)r = dragPreview;
                        int at = r.at();
                        int x0 = x(at), x1 = Math.max(x0+4, x(at+r.end(song.bpm)-r.at()));
                        x1 = Math.min(x1, x(Project.MAX));
                        int w = x1-x0;
                        if (w <= 0 || x1<bounds.x || x0>bounds.x+bounds.width)continue;
                        boolean selected = i == track && j == clip;
                        g.setColor(Ui.INPUT);
                        g.fillRoundRect(x0, y+5, w, ROW-10, 10, 10);
                        g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), selected ? 60 : 30));
                        g.fillRoundRect(x0, y+5, w, ROW-10, 10, 10);
                        Wave data = waveform(r.asset());
                        if (data != null) {
                            g.setColor(t.mute ? DIM : accent);
                            int mid = y+ROW/2+5;
                            int lo = Math.max(x0, bounds.x), hi = Math.min(x1, bounds.x+bounds.width);
                            long length = r.playbackFrames(song.bpm);
                            for (int xx = lo; xx<hi; xx++) {
                                double from = r.offset()+r.sourcePosition((xx-x0)/(double)w*length, song.bpm);
                                double to = r.offset()+r.sourcePosition((xx+1-x0)/(double)w*length, song.bpm);
                                int h = (int)(data.peak(from, to)*22);
                                g.drawLine(xx, mid-h, xx, mid+h);
                            }
                        }
                        if (beatGrid.isSelected() && r.sourceBpm()>0 && px()*Project.PPQ >= 6) {
                            var result = tempos.get(r.asset());
                            if (result != null && Double.isFinite(result.phaseSeconds()) && Math.abs(result.bpm()-r.sourceBpm())<.15) {
                                double period = 60.0*Audio.RATE/result.bpm(), phase = result.phaseSeconds()*Audio.RATE;
                                double first = phase+Math.ceil((r.offset()-phase)/period)*period;
                                g.setColor(new Color(0x66e4dca0, true));
                                for (double f = first; f<r.offset()+r.frames(); f += period) {
                                    int bx = x(at+AudioTrack.ticks(Math.round(r.outputPosition(f-r.offset(), song.bpm)), song.bpm));
                                    if (bx >= bounds.x && bx <= bounds.x+bounds.width) g.drawLine(bx, y+22, bx, y+ROW-6);
                                }
                            }
                        }
                        g.setColor(new Color(0xffcf79));
                        for (var marker:r.anchors()) {
                            int bx = Math.min(x1-1, x(at+marker.tick()));
                            if (bx >= bounds.x && bx <= bounds.x+bounds.width) {
                                g.drawLine(bx, y+6, bx, y+ROW-6);
                                g.fillRect(bx-2, y+6, 5, 5);
                            }
                        }
                        g.setColor(selected ? TEXT : accent.darker());
                        g.drawRoundRect(x0, y+5, w-1, ROW-10, 10, 10);
                        if (i == track && j == clip && w >= 18) {
                            g.setColor(LIME);
                            g.fillRect(x0+2, y+25, 3, ROW-37);
                            g.fillRect(x1-5, y+25, 3, ROW-37);
                        }
                        if (w>65) {
                            Shape old = g.getClip();
                            g.clipRect(x0+3, y+5, w-6, ROW-10);
                            g.setColor(TEXT);
                            String caption = String.format(Locale.ROOT, "%s · %.2fs", r.mode(), r.playbackFrames(song.bpm)/(double)Audio.RATE);
                            if (r.sourceBpm() > 0) caption += " · " + bpmText(r.sourceBpm()) + " BPM";
                            g.drawString(caption, x0+5, y+19);
                            g.setClip(old);
                        }
                    }
                }
                if (dragPreview != null && dragTrack >= 0 && dragTrack != track) {
                    int y = HEADER+dragTrack*ROW;
                    int a = x(dragPreview.at()), b = Math.max(a+4, x(dragPreview.end(song.bpm)));
                    g.setColor(new Color(0x8053C4AD, true));
                    g.fillRoundRect(a, y+5, b-a, ROW-10, 6, 6);
                    g.setColor(LIME);
                    g.drawRoundRect(a, y+5, b-a, ROW-10, 6, 6);
                }
                if (song.audioTracks.isEmpty()) {
                    g.setColor(DIM);
                    g.drawString("Import a recording, backing track or stem to begin.", LABEL+12, HEADER+35);
                }
                if (x(song.lengthPPQ) < getWidth()) {
                    g.setColor(new Color(0x88000000, true));
                    g.fillRect(x(song.lengthPPQ), HEADER, getWidth()-x(song.lengthPPQ), getHeight()-HEADER);
                }
                g.setColor(new Color(0xffc66e));
                g.drawLine(x(cursor), HEADER, x(cursor), getHeight());
                g.setColor(LIME);
                int play = x(studio.audioPosition());
                g.drawLine(play, 0, play, getHeight());
            } finally {
                g.dispose();
            }
        }
    }
}
