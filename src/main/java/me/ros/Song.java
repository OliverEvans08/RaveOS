package me.ros;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

final class Song {

    static final String[] TRACKS = {
            "Kick",
            "Clap / Snare",
            "Closed Hat",
            "Open Hat",
            "Bass",
            "303 Acid",
            "Rave Stab",
            "Hoover Lead"
    };

    static final String[] STYLES = {
            "Euro rave",
            "Acid techno",
            "Hard trance",
            "Breakbeat",
            "Happy hardcore",
            "Classic trance"
    };

    static final String[] KEYS = {
            "C", "C#", "D", "D#", "E", "F",
            "F#", "G", "G#", "A", "A#", "B"
    };

    static final String[] RULES = {
            "Rave pattern",
            "Straight pulse",
            "Euclidean",
            "Random variation"
    };

    static final String[] SOUND_ENGINES = {
            "Analog",
            "FM",
            "Pluck",
            "Supersaw",
            "Drum synth",
            "Acid ladder",
            "PWM Hoover",
            "JP-style unison",
            "M1-style organ",
            "Trance pluck",
            "Analog pad",
            "Reese bass",
            "Rave chord stab",
            "Noise sweep"
    };

    static final String[] WAVEFORMS = {
            "Sine", "Triangle", "Saw", "Pulse"
    };

    static final int ENGINE_ANALOG = 0;
    static final int ENGINE_FM = 1;
    static final int ENGINE_PLUCK = 2;
    static final int ENGINE_SUPERSAW = 3;
    static final int ENGINE_DRUM = 4;

    static final int ENGINE_ACID = 5;
    static final int ENGINE_HOOVER = 6;
    static final int ENGINE_JP = 7;
    static final int ENGINE_ORGAN = 8;
    static final int ENGINE_TRANCE = 9;
    static final int ENGINE_PAD = 10;
    static final int ENGINE_REESE = 11;
    static final int ENGINE_STAB = 12;
    static final int ENGINE_SWEEP = 13;

    static final int[] SCALE = {
            0, 2, 3, 5, 7, 8, 10, 12
    };

    static final int PPQ = Project.PPQ;
    static final int TICKS_PER_BAR = Project.BAR / Project.STEP;
    static final int MIN_TICKS = 1;
    static final int MAX_TICKS = Project.MAX / Project.STEP;
    static final int DEFAULT_TICKS = 256;
    static final int MAX_TRACKS = 64;

    private static final int[] TEMPOS = {
            148, 150, 152, 138, 170, 138
    };

    private static final int[][] CHORDS = {
            {1, 6, 3, 7},
            {1, 1, 1, 7},
            {1, 7, 6, 7},
            {1, 3, 7, 6},
            {1, 6, 7, 3},
            {1, 6, 3, 7}
    };

    private static final int[][] ACID = {
            {1,0,3,0,5,0,3,0,1,0,3,5,0,3,0,7},
            {1,0,1,5,0,3,0,7,1,0,5,0,3,5,0,8},
            {1,0,0,5,0,3,0,7,1,0,3,0,5,0,7,0},
            {1,0,3,0,0,5,0,3,1,0,5,0,3,0,7,0},
            {1,0,3,5,0,3,5,0,1,0,3,5,0,7,5,0},
            {1,0,3,0,5,0,7,0,1,0,3,0,5,7,0,5}
    };

    private static final int[][] HOOK = {
            {5,0,0,3,0,0,1,0,3,0,5,0,7,0,0,0},
            {1,0,0,0,0,0,5,0,0,0,3,0,0,0,0,0},
            {1,0,5,0,3,0,5,0,0,0,3,0,5,0,0,0},
            {0,0,1,0,0,3,0,0,5,0,0,0,3,0,0,0},
            {5,0,3,0,5,0,7,0,8,0,5,0,3,0,0,0},
            {1,0,0,0,3,0,0,5,0,0,3,0,5,0,0,0}
    };

    String name;

    int lengthPPQ = DEFAULT_TICKS * Project.STEP;

    int steps() {
        return (lengthPPQ + Project.STEP - 1) / Project.STEP;
    }
    int style;
    int key = 5;
    int bpm = 144;
    int seed;

    int masterGain = 88;
    int reverb = 22;
    int delay = 18;
    int swing = 10;
    int width = 100;

    Lane[] lanes;

    // =====================================================
    // TRACK MODEL
    // =====================================================

    static final class Lane {

        int type;

        String name;
        String presetId = "";
        String sample = "";

        int gain;
        int pan;
        int cutoff;
        int resonance;
        int drive;

        int soundEngine;
        int waveform;
        int sub;
        int detune;
        int modulation;

        int attack;
        int decay;
        int sustain;
        int release;

        int sampleRootMidi = 60;
        int rule;
        int density = 6;

        boolean mute;

        // The pattern owns all sounding notes. Indices are only for fast grid access.
        final Project.Pattern pattern;
        private int[] grid;
        final BitSet detailed = new BitSet();
        record Rest(int velocity, int gate) {}
        final Map<Integer, Rest> rests = new HashMap<>();

        Project.Note gridNote(int i) {
            return grid[i] == 0 ? null : pattern.notes.get(grid[i] - 1);
        }

        int degree(int i) {
            var n = gridNote(i);
            return n == null ? 0 : n.degree();
        }

        int velocity(int i) {
            var n = gridNote(i);
            if (n != null) return n.velocity();
            Rest rest = rests.get(i);
            return rest == null ? 100 : rest.velocity;
        }

        int gate(int i) {
            var n = gridNote(i);
            if (n != null) return n.length() / Project.STEP;
            Rest rest = rests.get(i);
            return rest == null ? 4 : rest.gate;
        }

        void add(Project.Note n) {
            if (n.at() >= pattern.length || pattern.notes.size() >= Project.MAX_EVENTS)
                throw new IllegalArgumentException("Note outside arrangement or note limit exceeded");
            int i = n.at() / Project.STEP;
            if (n.degree() == 0) detailed.set(i);
            else {
                if (grid[i] != 0 || n.length() % Project.STEP != 0 || n.length() > 32 * Project.STEP)
                    throw new IllegalArgumentException("Invalid grid note");
                grid[i] = pattern.notes.size() + 1;
                rests.remove(i);
            }
            pattern.notes.add(n);
        }

        void setStep(int i, int d, int velocity, int gate) {
            if (velocity < 1 || velocity > 127 || gate < 1 || gate > 32)
                throw new IllegalArgumentException("Invalid step");
            int index = grid[i] - 1;
            if (d != 0) {
                // Grid pitches follow key and instrument changes until event expansion.
                var n = new Project.Note(i * Project.STEP, gate * Project.STEP, 0,
                        velocity, type == 5 && velocity > 100, false, 0, d);
                if (index < 0) add(n);
                else pattern.notes.set(index, n);
                return;
            }
            if (index >= 0) {
                grid[i] = 0;
                var last = pattern.notes.removeLast();
                if (index < pattern.notes.size()) {
                    pattern.notes.set(index, last);
                    if (last.degree() != 0) grid[last.at() / Project.STEP] = index + 1;
                }
            }
            if (velocity == 100 && gate == 4) rests.remove(i);
            else rests.put(i, new Rest(velocity, gate));
        }

        void degree(int i, int d) { setStep(i, d, velocity(i), gate(i)); }
        void velocity(int i, int v) { setStep(i, degree(i), v, gate(i)); }
        void gate(int i, int g) { setStep(i, degree(i), velocity(i), g); }

        List<Project.Note> range(int first, int end) {
            int base = first * Project.STEP;
            return pattern.notes.stream().filter(n -> n.at() >= base && n.at() < end * Project.STEP)
                    .map(n -> n.move(n.at() - base)).toList();
        }

        void erase(int first, int end) {
            pattern.notes.removeIf(n -> n.at() >= first * Project.STEP && n.at() < end * Project.STEP);
            rests.keySet().removeIf(i -> i >= first && i < end);
            reindex();
        }

        private void reindex() {
            Arrays.fill(grid, 0);
            detailed.clear();
            int index = 0;
            for (var n : pattern.notes) {
                int i = n.at() / Project.STEP;
                index++;
                if (n.degree() == 0) detailed.set(i);
                else grid[i] = index;
            }
        }

        Lane(int length, int type) {

            checkLength(length);
            checkType(type);

            this.type = type;
            name = TRACKS[type];

            gain = new int[]{
                    88, 76, 48, 38, 72, 65, 55, 58
            }[type];

            pan = new int[]{
                    0, 0, 24, -24, 0, 0, 0, 0
            }[type];

            cutoff = new int[]{
                    15000, 11000, 15000, 14000,
                    1800, 4200, 6500, 9500
            }[type];

            resonance = new int[]{
                    5, 8, 8, 10, 18, 78, 18, 30
            }[type];

            drive = new int[]{
                    20, 15, 8, 8, 24, 52, 32, 20
            }[type];

            soundEngine = type < 4
                    ? ENGINE_DRUM
                    : type < 6
                    ? ENGINE_ANALOG
                    : type == 6
                    ? ENGINE_PLUCK
                    : ENGINE_SUPERSAW;

            waveform = new int[]{
                    0, 0, 0, 0, 2, 2, 1, 2
            }[type];

            sub = new int[]{
                    0, 0, 0, 0, 42, 18, 0, 24
            }[type];

            detune = type == 6 ? 10 : type == 7 ? 42 : 8;

            modulation = type == 5
                    ? 58
                    : type == 6
                    ? 18
                    : type == 7 ? 30 : 24;

            attack = type >= 6 ? 4 : 0;

            decay = new int[]{
                    42, 34, 20, 48, 28, 24, 46, 38
            }[type];

            sustain = new int[]{
                    0, 0, 0, 0, 72, 48, 34, 76
            }[type];

            release = new int[]{
                    8, 8, 8, 8, 20, 24, 30, 38
            }[type];

            pattern = new Project.Pattern("Arrangement", length * Project.STEP);
            grid = new int[length];
        }

        private Lane(Lane l) {

            type = l.type;
            name = l.name;
            presetId = l.presetId;
            sample = l.sample;

            gain = l.gain;
            pan = l.pan;
            cutoff = l.cutoff;
            resonance = l.resonance;
            drive = l.drive;

            soundEngine = l.soundEngine;
            waveform = l.waveform;
            sub = l.sub;
            detune = l.detune;
            modulation = l.modulation;

            attack = l.attack;
            decay = l.decay;
            sustain = l.sustain;
            release = l.release;

            sampleRootMidi = l.sampleRootMidi;
            rule = l.rule;
            density = l.density;
            mute = l.mute;

            pattern = new Project.Pattern(l.pattern.name, l.pattern.length);
            pattern.notes.addAll(l.pattern.notes);
            grid = l.grid.clone();
            detailed.or(l.detailed);
            rests.putAll(l.rests);
        }

        void resize(int length) {
            checkLength(length);
            if (length < grid.length) erase(length, grid.length);
            grid = Arrays.copyOf(grid, length);
            pattern.length = length * Project.STEP;
        }

        void clear() {
            pattern.notes.clear();
            rests.clear();
            detailed.clear();
            Arrays.fill(grid, 0);
        }
    }

    // =====================================================
    // SONG MANAGEMENT
    // =====================================================

    private Song() {}

    Song(String title) {

        copyFrom(empty(title, DEFAULT_TICKS, true));

        seed = ThreadLocalRandom.current()
                .nextInt(1_000_000);

        generate();
    }

    static Song empty(
            String title,
            int ticks,
            boolean defaultTracks
    ) {

        checkLength(ticks);

        Song s = new Song();

        s.name = Objects.requireNonNull(title);
        s.lengthPPQ = ticks * Project.STEP;

        s.lanes = new Lane[
                defaultTracks ? TRACKS.length : 0
                ];

        for (int i = 0; i < s.lanes.length; i++) {
            s.lanes[i] = new Lane(ticks, i);
        }

        return s;
    }

    Song copy() {
        Song s = new Song();
        s.copyFrom(this);
        return s;
    }

    void copyFrom(Song s) {

        Objects.requireNonNull(s);

        if (s == this) {
            return;
        }

        Lane[] a = new Lane[s.lanes.length];

        for (int i = 0; i < a.length; i++) {
            a[i] = new Lane(s.lanes[i]);
        }

        name = s.name;
        lengthPPQ = s.lengthPPQ;
        style = s.style;
        key = s.key;
        bpm = s.bpm;
        seed = s.seed;

        masterGain = s.masterGain;
        reverb = s.reverb;
        delay = s.delay;
        swing = s.swing;
        width = s.width;

        lanes = a;
    }

    static String libraryIdFor(String id) {
        return id == null ? "" : id;
    }

    private static void checkType(int t) {

        if (t < 0 || t >= TRACKS.length) {
            throw new IllegalArgumentException(
                    "Unknown track type."
            );
        }
    }

    private static void checkLength(int n) {

        if (n < MIN_TICKS || n > MAX_TICKS) {
            throw new IllegalArgumentException(
                    "Song length must be between 1 and 4096 ticks."
            );
        }
    }

    int addTrack(int type) {

        int i = append(type);

        generate(i);

        return i;
    }

    private int append(int type) {

        if (lanes.length >= MAX_TRACKS) {
            throw new IllegalStateException(
                    "Maximum track count reached."
            );
        }

        Lane l = new Lane(steps(), type);
        l.pattern.length = lengthPPQ;

        int i = lanes.length;

        lanes = Arrays.copyOf(lanes, i + 1);

        lanes[i] = l;

        return i;
    }

    private Lane newLane(int type) {

        int i = append(type);

        return lanes[i];
    }

    void removeTrack(int i) {

        if (i < 0 || i >= lanes.length) {
            throw new IllegalArgumentException(
                    "Unknown track."
            );
        }

        Lane[] a = new Lane[lanes.length - 1];

        System.arraycopy(lanes, 0, a, 0, i);

        System.arraycopy(
                lanes,
                i + 1,
                a,
                i,
                a.length - i
        );

        lanes = a;
    }

    void resize(int n) {

        checkLength(n);

        resizePPQ(n * Project.STEP);
    }

    void resizePPQ(int pulses) {
        if (pulses < 1 || pulses > Project.MAX) throw new IllegalArgumentException("Invalid PPQ length");
        lengthPPQ = pulses;
        for (Lane l : lanes) {
            l.resize(steps());
            if (pulses % Project.STEP != 0) {
                l.pattern.notes.removeIf(n -> n.at() >= pulses);
                l.reindex();
            }
            l.pattern.length = pulses;
        }
    }

    void note(int track, int at, int duration, int midi, int velocity, boolean slide) {
        lanes[track].add(new Project.Note(at, duration, midi, velocity, false, slide, 0));
    }

    void clearNotes() {

        for (Lane l : lanes) {
            l.clear();
        }
    }

    void generate() {

        for (int i = 0; i < lanes.length; i++) {
            generate(i);
        }
    }

    // =====================================================
    // INSTRUMENT PATCHES
    // =====================================================

    private static void patch(
            Lane l,
            String name,
            int engine,
            int wave,
            int gain,
            int cutoff,
            int res,
            int drive,
            int sub,
            int detune,
            int mod,
            int a,
            int d,
            int s,
            int r,
            int pan
    ) {

        l.name = name;
        l.soundEngine = engine;
        l.waveform = wave;

        l.gain = gain;
        l.cutoff = cutoff;
        l.resonance = res;
        l.drive = drive;

        l.sub = sub;
        l.detune = detune;
        l.modulation = mod;

        l.attack = a;
        l.decay = d;
        l.sustain = s;
        l.release = r;

        l.pan = pan;
    }

    // =====================================================
    // FULL PRODUCTION TEMPLATES
    // =====================================================

    static Song production(String name, int style) {

        if (style < 0 || style >= STYLES.length) {
            throw new IllegalArgumentException(
                    "Unknown style."
            );
        }

        Song s = empty(name, 128 * 16, true);

        s.style = style;
        s.bpm = TEMPOS[style];

        s.key = new int[]{
                5, 5, 2, 7, 9, 9
        }[style];

        s.seed = ThreadLocalRandom.current()
                .nextInt(1_000_000);

        s.masterGain = 92;
        s.width = 105;

        s.reverb = new int[]{
                24, 15, 30, 19, 24, 35
        }[style];

        s.delay = new int[]{
                22, 28, 26, 16, 22, 32
        }[style];

        s.swing = new int[]{
                6, 9, 0, 24, 3, 0
        }[style];

        // Main drum machines.

        patch(
                s.lanes[0],
                "909-style kick",
                4, 0, 96, 15000, 5,
                style == 4 ? 75 : 42,
                0, 0, 65,
                0, style == 4 ? 22 : 35, 0, 8, 0
        );

        patch(
                s.lanes[1],
                "909 clap / snare",
                4, 0, 76, 12500, 12, 28,
                0, 0, 55,
                0, 30, 0, 8, 0
        );

        patch(
                s.lanes[2],
                "Closed hat",
                4, 0, 47, 16500, 5, 10,
                0, 0, 64,
                0, 20, 0, 5, -18
        );

        patch(
                s.lanes[3],
                "Open hat",
                4, 0, 41, 16000, 7, 12,
                0, 0, 60,
                0, 44, 0, 8, 18
        );

        // Bass foundation.

        patch(
                s.lanes[4],
                style == 3 ? "Reese bass" : "Rolling bass",
                style == 3 ? ENGINE_REESE : ENGINE_ANALOG,
                2,
                78,
                style == 3 ? 2300 : 1350,
                22, 28, 32,
                style == 3 ? 70 : 9,
                32,
                0, 25, 64, 12, 0
        );

        // Acid synthesizer.

        patch(
                s.lanes[5],
                "Resonant acid",
                ENGINE_ACID,
                2,
                style == 1 ? 86 : 47,
                style == 1 ? 800 : 1250,
                78, 52, 0, 0, 82,
                0, 25, 42, 11, 0
        );

        // Chord instrument.

        patch(
                s.lanes[6],
                style == 0 ? "Rave organ" : "Chord root",
                style == 0
                        ? ENGINE_ORGAN
                        : style == 1
                        ? ENGINE_TRANCE
                        : ENGINE_JP,
                2,
                style == 1 ? 44 : 49,
                4200, 24, 18,
                0, 52, 46,
                2, 36, 34, 29, 0
        );

        // Main lead.

        patch(
                s.lanes[7],
                style == 0 || style == 4
                        ? "PWM hoover"
                        : "Trance lead",
                style == 0 || style == 4
                        ? ENGINE_HOOVER
                        : ENGINE_JP,
                2,
                style == 1 ? 34 : 60,
                6800, 22, 22,
                0, 69, 54,
                4, 38, 74, 29, 0
        );

        // Additional independent chord voices.
        // Acid techno remains a more minimal arrangement.

        if (style != 1) {

            for (int j = 1; j <= 2; j++) {

                Lane l = s.newLane(6);
                Lane root = s.lanes[6];

                patch(
                        l,
                        j == 1 ? "Chord third" : "Chord fifth",
                        root.soundEngine,
                        2,
                        37,
                        root.cutoff,
                        19, 14,
                        0, 50, 46,
                        2, 36, 34, 29,
                        j == 1 ? -24 : 24
                );
            }

            // Three separately editable pad voices.

            for (int j = 0; j < 3; j++) {

                Lane l = s.newLane(6);

                patch(
                        l,
                        "Break pad " + (j + 1),
                        ENGINE_PAD,
                        2,
                        31,
                        3400, 12, 8,
                        0, 63, 42,
                        44, 57, 86, 65,
                        (j - 1) * 30
                );
            }

            Lane arp = s.newLane(7);

            patch(
                    arp,
                    "Trance arpeggio",
                    ENGINE_TRANCE,
                    2,
                    42,
                    7600, 24, 15,
                    0, 26, 62,
                    0, 24, 8, 24, -12
            );

            if (style == 0 || style == 4) {

                Lane hit = s.newLane(6);

                patch(
                        hit,
                        "Minor rave stab",
                        ENGINE_STAB,
                        2,
                        38,
                        6300, 18, 24,
                        0, 10, 50,
                        0, 30, 12, 20, 12
                );
            }
        }

        // Secondary percussion.

        Lane perc = s.newLane(1);

        patch(
                perc,
                "Ghost snare",
                ENGINE_DRUM,
                0,
                30,
                9800, 10, 20,
                0, 0, 80,
                0, 16, 0, 5, 13
        );

        // Build-up noise effect.

        Lane fx = s.newLane(7);

        patch(
                fx,
                "Filtered noise riser",
                ENGINE_SWEEP,
                2,
                34,
                13000, 15, 10,
                0, 0, 80,
                1, 70, 100, 38, 0
        );

        s.generate();

        return s;
    }

    // =====================================================
    // MUSIC THEORY HELPERS
    // =====================================================

    private static boolean at(
            int step,
            int... positions
    ) {

        for (int p : positions) {

            if (step == p) {
                return true;
            }
        }

        return false;
    }

    private static int degree(int root, int offset) {

        int n = root + offset;

        return n == 8
                ? 8
                : 1 + Math.floorMod(n - 1, 7);
    }

    private int root(int bar) {

        int slot = (bar / 2) % 4;

        // Seed-dependent harmonic variation while
        // retaining a consistent tonic and phrase length.

        if (
                style != 1
                        && (seed & 1) != 0
                        && slot >= 2
        ) {
            slot = 5 - slot;
        }

        return CHORDS[style][slot];
    }

    // =====================================================
    // COORDINATED ARRANGEMENT GENERATOR
    // =====================================================

    void generate(int laneIndex) {

        if (laneIndex < 0 || laneIndex >= lanes.length) {
            throw new IllegalArgumentException(
                    "Unknown track."
            );
        }

        if (style < 0 || style >= STYLES.length) {
            throw new IllegalArgumentException(
                    "Unknown style."
            );
        }

        Lane l = lanes[laneIndex];

        checkType(l.type);
        l.clear();

        int ordinal = 0;

        for (int i = 0; i < laneIndex; i++) {

            if (lanes[i].type == l.type) {
                ordinal++;
            }
        }

        int bars = (steps() + 15) / 16;

        for (int bar = 0; bar < bars; bar++) {

            int n = bars <= 8
                    ? (bar * 2 < bars ? 48 : 96)
                    : bar * 128 / bars;

            boolean intro = n < 16;
            boolean groove = n >= 16 && n < 32;

            boolean build =
                    n >= 32 && n < 40
                            || n >= 80 && n < 88;

            boolean full =
                    n >= 40 && n < 64
                            || n >= 88 && n < 112;

            boolean br = n >= 64 && n < 80;
            boolean outro = n >= 112;

            int progress = n < 40
                    ? n - 32
                    : n - 80;

            boolean late = build && progress >= 4;

            boolean fill =
                    bar % 8 == 7
                            || bar == bars - 1;

            boolean turn = bar % 4 == 3;

            int chord = root(bar);

            Random rng = new Random(
                    seed * 7919L
                            + bar * 131L
                            + l.type * 977L
                            + style * 37L
                            + ordinal * 101L
            );

            for (
                    int step = 0;
                    step < 16
                            && bar * 16 + step < steps();
                    step++
            ) {

                int tick = bar * 16 + step;

                int note = 0;
                int vel = 95;
                int gate = 1;

                boolean off = step % 4 == 2;

                switch (l.type) {

                    // =============================
                    // KICK
                    // =============================

                    case 0 -> {

                        boolean hit = style == 3
                                ? at(step, 0, 6, 8, 11, 14)
                                : step % 4 == 0;

                        if (
                                !br
                                        && hit
                                        && !(late && step >= 8)
                                        && !(fill && full && step >= 12)
                        ) {
                            note = 1;
                        }

                        if (
                                style == 4
                                        && full
                                        && !fill
                                        && step == 14
                        ) {
                            note = 1;
                        }

                        if (
                                ordinal > 0
                                        && step % 4 != 0
                        ) {
                            note = 0;
                        }

                        vel = step == 0 ? 122 : 115;
                    }

                    // =============================
                    // CLAPS AND SNARE BUILDS
                    // =============================

                    case 1 -> {

                        if (ordinal == 0) {

                            if (
                                    !br
                                            && (!intro || n >= 8)
                                            && at(step, 4, 12)
                            ) {
                                note = 1;
                            }

                            if (
                                    build
                                            && step % (late ? 1 : 2) == 0
                            ) {
                                note = 1;
                            }

                            if (
                                    fill
                                            && full
                                            && step >= 13
                            ) {
                                note = 1;
                            }

                            vel = build
                                    ? Math.min(
                                    121,
                                    68 + progress * 6 + step / 2
                            )
                                    : at(step, 4, 12)
                                    ? 112
                                    : 77;

                        } else {

                            if (
                                    (full || groove)
                                            && at(step, 3, 10, 15)
                                            && (
                                            style == 3
                                                    || turn
                                                    || step == 15
                                    )
                            ) {
                                note = 1;
                            }

                            vel = 58 + step;
                        }
                    }

                    // =============================
                    // CLOSED HI-HATS
                    // =============================

                    case 2 -> {

                        if (
                                !br
                                        && (
                                        intro || outro
                                                ? off
                                                : step % 4 == 0
                                                || full && step % 2 == 1
                                                || style == 3 && step % 2 == 0
                                )
                        ) {
                            note = 1;
                        }

                        if (
                                ordinal > 0
                                        && !at(step, 3, 7, 11, 15)
                        ) {
                            note = 0;
                        }

                        vel = step % 4 == 0 ? 87 : 62;
                    }

                    // =============================
                    // OPEN HI-HATS
                    // =============================

                    case 3 -> {

                        if (
                                !br
                                        && !late
                                        && (!intro || n >= 8)
                                        && off
                                        && (!outro || bar % 2 == 0)
                                        && (
                                        style != 3
                                                || at(step, 6, 14)
                                )
                        ) {
                            note = 1;
                        }

                        if (ordinal > 0 && step != 14) {
                            note = 0;
                        }

                        vel = 90;
                    }

                    // =============================
                    // BASS GROOVES
                    // =============================

                    case 4 -> {

                        boolean hit = switch (style) {

                            case 0 ->
                                    at(step, 2, 6, 10, 13, 14);

                            case 2 ->
                                    step % 4 != 0;

                            case 3 ->
                                    at(step, 0, 3, 7, 10, 13);

                            case 5 ->
                                    at(step, 2, 6, 10, 14, 15);

                            default ->
                                    off;
                        };

                        if (
                                (
                                        full
                                                || groove
                                                || build && !late
                                                || outro && n < 120
                                )
                                        && hit
                        ) {

                            note = degree(
                                    chord,
                                    ordinal == 0 ? 0 : 4
                            );

                            if (turn && step >= 13) {
                                note = degree(chord, 4);
                            }
                        }

                        gate = style == 3 ? 2 : 1;

                        vel = step % 4 == 2 ? 112 : 89;
                    }

                    // =============================
                    // ACID SEQUENCES
                    // =============================

                    case 5 -> {

                        int a = ACID[style][step];

                        boolean active = style == 1
                                ? full
                                || groove
                                || build && !late
                                : full && n >= 88
                                || groove && bar % 4 >= 2;

                        if (
                                active
                                        && a > 0
                                        && (
                                        ordinal == 0
                                                || step % 4 == 3
                                )
                        ) {

                            note = degree(chord, a - 1);

                            // Overlapping gates request
                            // a portamento transition.

                            gate =
                                    style == 1
                                            && at(step, 2, 12)
                                            ? 2
                                            : 1;
                        }

                        vel =
                                step % 4 == 0
                                        || turn && step >= 12
                                        ? 124
                                        : 84;

                        if (build) {

                            vel = Math.min(
                                    125,
                                    vel + progress * 5
                            );
                        }
                    }

                    // =============================
                    // CHORDS, STABS AND PADS
                    // =============================

                    case 6 -> {

                        boolean pad =
                                l.soundEngine == ENGINE_PAD;

                        if (pad) {

                            if (
                                    (br || n >= 84 && n < 104)
                                            && step == 0
                                            && bar % 2 == 0
                            ) {

                                note = degree(
                                        chord,
                                        (ordinal % 3) * 2
                                );

                                gate = 32;
                                vel = 83;
                            }

                        } else if (
                                l.soundEngine == ENGINE_STAB
                        ) {

                            if (
                                    full
                                            && turn
                                            && step == 12
                            ) {

                                note = chord;
                                gate = 2;
                                vel = 111;
                            }

                        } else if (
                                (
                                        full
                                                || br
                                                || build
                                                || groove && style != 1
                                )
                                        && (
                                        br
                                                ? step == 0
                                                : style == 1
                                                ? at(step, 6, 14)
                                                : at(step, 0, 6, 12)
                                )
                        ) {

                            note = degree(
                                    chord,
                                    (ordinal % 3) * 2
                            );

                            gate = br
                                    ? 12
                                    : step == 0 ? 3 : 2;

                            vel = br ? 85 : 105;
                        }
                    }

                    // =============================
                    // LEADS, ARPS AND FX
                    // =============================

                    case 7 -> {

                        if (
                                l.soundEngine == ENGINE_SWEEP
                        ) {

                            if (
                                    build
                                            && bar % 2 == 0
                                            && step == 0
                            ) {

                                note = 1;
                                gate = 32;
                                vel = 105;
                            }

                        } else if (
                                ordinal > 0
                                        && l.soundEngine == ENGINE_TRANCE
                        ) {

                            if (
                                    (br || full || groove)
                                            && step % 2 == 0
                            ) {

                                note = degree(
                                        chord,
                                        new int[]{
                                                0, 2, 4, 2,
                                                0, 4, 2, 4
                                        }[step / 2]
                                );

                                gate = 1;
                                vel = step % 4 == 0 ? 100 : 78;
                            }

                        } else {

                            int h = HOOK[style][step];

                            if (
                                    h > 0
                                            && bar % 4 == 2
                                            && step >= 8
                            ) {

                                h = degree(
                                        h,
                                        1 + Math.floorMod(seed, 2)
                                );
                            }

                            if (
                                    (
                                            full
                                                    || br && bar % 4 >= 2
                                                    || n >= 80 && n < 84
                                    )
                                            && h > 0
                                            && (!br || step % 4 == 0)
                            ) {

                                note = degree(
                                        chord,
                                        h - 1 + ordinal * 2
                                );

                                if (turn && step >= 12) {

                                    note = degree(chord, 4);
                                }

                                gate = br
                                        ? 4
                                        : step % 4 == 0 ? 2 : 1;

                                vel = step % 4 == 0
                                        ? 112
                                        : 95;
                            }
                        }
                    }
                }

                // Preserve the existing alternate
                // generation rules.

                if (l.rule != 0) {

                    boolean hit = switch (l.rule) {

                        case 1 ->
                                step % 4 == 0;

                        case 2 ->
                                (step * l.density) % 16
                                        < l.density;

                        default ->
                                rng.nextInt(16) < l.density;
                    };

                    note = hit
                            ? (
                            l.type < 4
                                    ? 1
                                    : degree(
                                    chord,
                                    l.type == 4
                                            ? 0
                                            : (step / 4 + ordinal) * 2
                            )
                    )
                            : 0;

                    gate = l.type < 4 ? 1 : 2;
                }

                if (note > 0) {

                    l.setStep(tick, note, Math.clamp(
                            vel + (
                                    l.soundEngine == ENGINE_PAD
                                            ? 0
                                            : rng.nextInt(9) - 4
                            ),
                            1,
                            127
                    ), Math.min(
                            gate,
                            steps() - tick
                    ));
                }
            }
        }
    }

    // =====================================================
    // NOTE CONVERSION
    // =====================================================

    static int midiFor(
            Song s,
            int laneIndex,
            int degree
    ) {

        int base = switch (s.lanes[laneIndex].type) {

            case 4 -> 36;
            case 5 -> 48;
            case 6 -> 60;
            case 7 -> 72;

            default -> 60;
        };

        return base
                + s.key
                + SCALE[Math.clamp(degree, 1, 8) - 1];
    }

    static String noteName(int midi) {

        return KEYS[Math.floorMod(midi, 12)]
                + (Math.floorDiv(midi, 12) - 1);
    }
}
