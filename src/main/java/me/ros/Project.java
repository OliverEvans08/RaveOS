package me.ros;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.sound.midi.*;

final class Project {

    static final int PPQ = 480;
    static final int STEP = PPQ / 4;
    static final int BAR = PPQ * 4;
    static final int MAX = BAR * 256;
    static final int MAX_EVENTS = 262144; // 64 full legacy lanes

    static double swingOffset(int at, double swing) {
        return at % (2 * STEP) == STEP ? swing * STEP / 2 : 0;
    }

    static final String[] TYPES = {
            "Kick",
            "Clap / Snare",
            "Closed Hat",
            "Open Hat",
            "Bass",
            "303 Acid",
            "Rave Stab",
            "Hoover Lead",
            "Riser",
            "Impact",
            "Downlifter"
    };

    static final String[] MODES = {
            "Chromatic",
            "Major",
            "Natural minor",
            "Dorian",
            "Phrygian",
            "Lydian",
            "Mixolydian",
            "Locrian",
            "Harmonic minor",
            "Major pentatonic",
            "Minor pentatonic"
    };

    static final int[][] SCALES = {
            {0,1,2,3,4,5,6,7,8,9,10,11},
            {0,2,4,5,7,9,11},
            {0,2,3,5,7,8,10},
            {0,2,3,5,7,9,10},
            {0,1,3,5,7,8,10},
            {0,2,4,6,7,9,11},
            {0,2,4,5,7,9,10},
            {0,1,3,5,6,8,10},
            {0,2,3,5,7,8,11},
            {0,2,4,7,9},
            {0,3,5,7,10}
    };

    // =====================================================
    // INSTRUMENT AND MIXER PARAMETERS
    // =====================================================

    enum P {

        GAIN(0,2,.65),
        PAN(-1,1,0),
        CUTOFF(30,20000,12000),
        RESONANCE(.5,12,.707),
        DRIVE(0,8,0),

        ATTACK(.001,2,.005),
        DECAY(.01,3,.18),
        SUSTAIN(0,1,.65),
        RELEASE(.005,4,.15),

        SUB(0,1,0),
        DETUNE(0,50,8),
        MOD(0,1,.25),

        DELAY(0,1,.12),
        REVERB(0,1,.12),

        SIDE_DEPTH(0,1,.6),
        SIDE_ATTACK(1,200,10),
        SIDE_RELEASE(10,1000,120),
        SIDE_THRESHOLD(-60,0,-24),
        SIDE_RATIO(1,20,4),

        EQ1_HZ(20,20000,100),
        EQ1_DB(-24,24,0),
        EQ1_Q(.1,12,.8),

        EQ2_HZ(20,20000,1000),
        EQ2_DB(-24,24,0),
        EQ2_Q(.1,12,.8),

        EQ3_HZ(20,20000,8000),
        EQ3_DB(-24,24,0),
        EQ3_Q(.1,12,.8);

        final double lo, hi, def;

        P(double lo, double hi, double def) {
            this.lo = lo;
            this.hi = hi;
            this.def = def;
        }

        double check(double x) {
            if (!Double.isFinite(x) || x < lo || x > hi) {
                throw new IllegalArgumentException(
                        name() + " out of range"
                );
            }

            return x;
        }
    }

    // =====================================================
    // SHARED POLYPHONIC NOTE MODEL
    // =====================================================

    record Note(
            int at,
            int length,
            int pitch,
            int velocity,
            boolean accent,
            boolean slide,
            int slice,
            int degree
    ) {
        Note(int at, int length, int pitch, int velocity, boolean accent, boolean slide, int slice) {
            this(at, length, pitch, velocity, accent, slide, slice, 0);
        }

        // The optional final field keeps portable seven-field projects readable.
        String encode() {
            return at + "," + length + "," + pitch + "," + velocity + ","
                    + accent + "," + slide + "," + slice + (degree == 0 ? "" : "," + degree);
        }

        static Note decode(String row) {
            String[] f = row.split(",", -1);
            if ((f.length != 7 && f.length != 8)
                    || !(f[4].equals("true") || f[4].equals("false"))
                    || !(f[5].equals("true") || f[5].equals("false")))
                throw new IllegalArgumentException("Invalid note fields");
            return new Note(n(f, 0), n(f, 1), n(f, 2), n(f, 3),
                    Boolean.parseBoolean(f[4]), Boolean.parseBoolean(f[5]),
                    n(f, 6), f.length == 8 ? n(f, 7) : 0);
        }

        Note move(int start) {
            return new Note(start, length, pitch, velocity, accent, slide, slice, degree);
        }

        Note {
            if (degree < 0 || degree > 8 || (degree != 0 && at % STEP != 0))
                throw new IllegalArgumentException("Invalid grid degree");
            if (at < 0 || at >= MAX
                    || length < 1 || length > MAX
                    || pitch < 0 || pitch > 127
                    || velocity < 1 || velocity > 127
                    || slice < 0 || slice > 127) {

                throw new IllegalArgumentException(
                        "Invalid note"
                );
            }
        }
    }

    // =====================================================
    // REUSABLE PATTERNS AND ARRANGEMENT CLIPS
    // =====================================================

    static final class Pattern {

        String name;
        int length;

        final List<Note> notes = new ArrayList<>();

        Pattern(String name, int length) {
            this.name = name;
            this.length = length;
        }
    }

    record Clip(
            int pattern,
            int at,
            int repeats
    ) {}

    // =====================================================
    // UNIFIED TRACK MODEL
    // =====================================================

    static final class Track {

        String name;
        String sample = "";

        int type;
        int wave = 2;
        int engine = 0;
        int root = 60;

        boolean mute;
        boolean solo;

        double stretch = 1;

        double[] slices = {0, 1};

        final EnumMap<P, Double> values =
                new EnumMap<>(P.class);

        final EnumMap<P, TreeMap<Integer, Double>> automation =
                new EnumMap<>(P.class);

        final List<Pattern> patterns = new ArrayList<>();
        final List<Clip> clips = new ArrayList<>();

        Track(int type) {

            if (type < 0 || type >= TYPES.length) {
                throw new IllegalArgumentException(
                        "Invalid track type"
                );
            }

            this.type = type;
            name = TYPES[type];

            for (P p : P.values()) {
                values.put(p, p.def);
                automation.put(p, new TreeMap<>());
            }

            if (type <= 3) {
                engine = 4;

                set(P.SIDE_DEPTH, 0);
                set(P.DELAY, 0);
            }

            if (type == 4) {
                set(P.CUTOFF, 1800);
                set(P.SUB, .35);
                set(P.DELAY, 0);
                set(P.REVERB, 0);
            }

            if (type == 5) {
                set(P.CUTOFF, 2600);
                set(P.RESONANCE, 5);
                set(P.DRIVE, 2);
                set(P.MOD, .7);
            }

            if (type == 6) {
                engine = 2;
            }

            if (type == 7) {
                engine = 3;
            }
        }

        void set(P p, double v) {
            values.put(p, p.check(v));
        }

        double value(P p, double tick) {

            var m = automation.get(p);

            var a = m.floorEntry(
                    (int) Math.floor(tick)
            );

            var b = m.higherEntry(
                    (int) Math.floor(tick)
            );

            if (a == null) {

                return b == null

                        ? values.get(p)

                        : lerp(
                        values.get(p),
                        b.getValue(),

                        b.getKey() == 0

                                ? 1

                                : Math.max(
                                0,
                                tick / b.getKey()
                        )
                );
            }

            return b == null

                    ? a.getValue()

                    : lerp(
                    a.getValue(),
                    b.getValue(),

                    (tick - a.getKey())
                            / (b.getKey() - a.getKey())
            );
        }
    }

    // =====================================================
    // PROJECT SETTINGS
    // =====================================================

    String name = "Untitled";

    int bpm = 144;
    int length = PPQ * 16;
    int key = 5;
    int mode = 2;

    double swing = .1;
    boolean swingGridOnly;
    double master = .8;
    double clipDrive = 0;

    boolean multiband = true;

    double lowCross = 140;
    double highCross = 3000;

    final double[] threshold = {-18,-16,-14};
    final double[] ratio = {2,2,2};
    final double[] attack = {25,15,5};
    final double[] release = {140,100,70};
    final double[] makeup = {0,0,0};

    final List<Track> tracks = new ArrayList<>();

    static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    // =====================================================
    // SCALE SUPPORT
    // =====================================================

    static boolean inScale(
            int pitch,
            int key,
            int mode
    ) {

        int pc = Math.floorMod(pitch - key, 12);

        for (int x : SCALES[mode]) {
            if (x == pc) {
                return true;
            }
        }

        return false;
    }

    static int snap(
            int pitch,
            int key,
            int mode
    ) {

        for (int d = 0; d < 12; d++) {

            if (pitch - d >= 0
                    && inScale(pitch - d, key, mode)) {

                return pitch - d;
            }

            if (pitch + d <= 127
                    && inScale(pitch + d, key, mode)) {

                return pitch + d;
            }
        }

        return pitch;
    }

    // =====================================================
    // PROJECT AND TRACK CREATION
    // =====================================================

    Track add(int type) {

        if (tracks.size() >= 64) {
            throw new IllegalArgumentException(
                    "64 tracks maximum"
            );
        }

        Track t = new Track(type);

        t.patterns.add(
                new Pattern("Pattern 1", PPQ * 4)
        );

        t.clips.add(
                new Clip(0, 0, 1)
        );

        tracks.add(t);

        return t;
    }

    // Share immutable notes with the Studio snapshot. No resampling or grid scan.
    static Project arrangement(Song song) {
        Project p = new Project();
        p.length = song.lengthPPQ;
        p.bpm = song.bpm;
        p.key = song.key;
        p.swing = song.swing / 100.0;
        p.swingGridOnly = true;
        p.name = song.name;
        p.master = song.masterGain / 100.0;
        for (Song.Lane lane : song.lanes) {
            Track t = p.add(lane.type);
            t.patterns.set(0, lane.pattern);
        }
        return p;
    }

    static Project blank() {

        Project p = new Project();

        p.add(4);

        return p;
    }

    // =====================================================
    // LEGACY PROJECT COMPATIBILITY
    // =====================================================

    static Project legacy(Path dir) throws IOException {

        return fromSong(
                Workspace.load(dir),
                dir
        );
    }

    // Materialise portable patches and absolute pitches for project and MIDI export.

    static Project fromSong(
            Song s,
            Path dir
    ) throws IOException {

        Workspace.validate(s);

        Project p = arrangement(s);

        for (int i = 0; i < s.lanes.length; i++) {

            Song.Lane l = s.lanes[i];

            Track t = p.tracks.get(i);

            t.name = l.name;
            t.wave = l.waveform;
            t.engine = l.soundEngine;
            t.root = l.sampleRootMidi;
            t.mute = l.mute;

            if (!l.sample.isEmpty() && dir == null) {

                throw new IOException(
                        "Sample requires a project folder"
                );
            }

            if (!l.sample.isEmpty()) {

                t.sample = Workspace.sample(
                        dir,
                        l.sample
                ).toAbsolutePath().toString();
            }

            t.set(P.GAIN, l.gain / 100.0 * .82);
            t.set(P.PAN, l.pan / 100.0);
            t.set(P.CUTOFF, l.cutoff);

            t.set(
                    P.RESONANCE,
                    Math.min(
                            12,
                            .707 + 11 * Math.pow(
                                    l.resonance / 100.0,
                                    2
                            )
                    )
            );

            t.set(P.DRIVE, l.drive * .045);

            t.set(
                    P.ATTACK,
                    .001 + .8 * Math.pow(
                            l.attack / 100.0,
                            2
                    )
            );

            t.set(
                    P.DECAY,
                    .02 + 1.6 * Math.pow(
                            l.decay / 100.0,
                            2
                    )
            );

            t.set(P.SUSTAIN, l.sustain / 100.0);

            t.set(
                    P.RELEASE,
                    .02 + 2.4 * Math.pow(
                            l.release / 100.0,
                            2
                    )
            );

            t.set(P.SUB, l.sub / 100.0);
            t.set(P.DETUNE, l.detune * .18);
            t.set(P.MOD, l.modulation / 100.0);

            double d = l.type == 5

                    ? .9

                    : l.type >= 6 ? .75 : 0;

            double r = l.type == 1

                    ? .45

                    : l.type == 2 || l.type == 3

                    ? .12

                    : l.type == 5

                    ? .22

                    : l.type >= 6 ? .9 : 0;

            t.set(P.DELAY, d * s.delay / 100.0);
            t.set(P.REVERB, r * s.reverb / 100.0);

            Pattern a = new Pattern(
                    "Arrangement",
                    p.length
            );

            for (Note n : l.pattern.notes) {
                int pitch = n.degree == 0 ? n.pitch : l.type < 4
                        ? new int[]{36,39,42,46}[l.type] : Song.midiFor(s, i, n.degree);
                a.notes.add(new Note(n.at, n.length, pitch, n.velocity, n.accent, n.slide, n.slice, n.degree));
            }

            t.patterns.set(0, a);
        }

        p.validate();

        return p;
    }

    // =====================================================
    // ARRANGEMENT EXPANSION
    // =====================================================

    record Event(
            int track,
            int at,
            int length,
            Note note
    ) {}

    List<Event> events() {

        List<Event> out = new ArrayList<>();

        for (int i = 0; i < tracks.size(); i++) {

            Track t = tracks.get(i);

            for (Clip c : t.clips) {

                Pattern p = t.patterns.get(c.pattern);

                for (int r = 0; r < c.repeats; r++) {

                    long start = (long) c.at
                            + (long) r * p.length;

                    if (start >= length) {
                        break;
                    }

                    for (Note n : p.notes) {

                        long at = start + n.at;

                        if (at >= length
                                || n.at >= p.length) {
                            continue;
                        }

                        // A gate may ring across a clip repeat or into the render tail.
                        out.add(new Event(i, (int) at, n.length, n));

                        if (out.size() > MAX_EVENTS) {

                            throw new IllegalArgumentException(
                                    "Arrangement note limit exceeded"
                            );
                        }
                    }
                }
            }
        }

        out.sort(
                Comparator.comparingInt(Event::at)
                        .thenComparingInt(Event::track)
                        .thenComparingInt(e -> e.note.pitch)
        );

        return out;
    }

    // =====================================================
    // PROJECT VALIDATION
    // =====================================================

    void validate() {

        if (name == null
                || bpm < 20 || bpm > 300
                || length < 1 || length > MAX
                || key < 0 || key > 11
                || mode < 0 || mode >= MODES.length
                || tracks.size() > 64) {

            throw new IllegalArgumentException(
                    "Invalid project settings"
            );
        }

        range(swing, 0, .6);
        range(master, 0, 2);
        range(clipDrive, 0, 8);

        range(lowCross, 30, 1000);
        range(highCross, 1000, 12000);

        if (lowCross >= highCross) {

            throw new IllegalArgumentException(
                    "Crossovers overlap"
            );
        }

        for (int i = 0; i < 3; i++) {

            range(threshold[i], -60, 0);
            range(ratio[i], 1, 20);
            range(attack[i], 1, 200);
            range(release[i], 10, 1000);
            range(makeup[i], -12, 12);
        }

        for (Track t : tracks) {

            if (t.name == null
                    || t.sample == null
                    || t.type < 0 || t.type >= TYPES.length
                    || t.wave < 0 || t.wave > 3
                    || t.engine < 0 || t.engine >= Song.SOUND_ENGINES.length
                    || t.root < 0 || t.root > 127
                    || t.patterns.size() > 1024
                    || t.clips.size() > 10000) {

                throw new IllegalArgumentException(
                        "Invalid track"
                );
            }

            range(t.stretch, .25, 4);

            if (t.slices.length < 2
                    || t.slices.length > 129
                    || t.slices[0] != 0
                    || t.slices[t.slices.length - 1] != 1) {

                throw new IllegalArgumentException(
                        "Slices must start at 0 and end at 1"
                );
            }

            for (int j = 1; j < t.slices.length; j++) {

                if (!(t.slices[j] > t.slices[j - 1])) {

                    throw new IllegalArgumentException(
                            "Slices must increase"
                    );
                }
            }

            for (P p : P.values()) {

                p.check(t.values.get(p));

                for (var a : t.automation.get(p).entrySet()) {

                    if (a.getKey() < 0
                            || a.getKey() > MAX) {

                        throw new IllegalArgumentException(
                                "Invalid automation time"
                        );
                    }

                    p.check(a.getValue());
                }
            }

            for (Pattern a : t.patterns) {

                if (a.name == null
                        || a.length < 1
                        || a.length > MAX
                        || a.notes.size() > MAX_EVENTS) {

                    throw new IllegalArgumentException(
                            "Invalid pattern"
                    );
                }

                for (Note n : a.notes) {

                    if (n.at >= a.length
                            || n.slice >= t.slices.length - 1) {

                        throw new IllegalArgumentException(
                                "Note outside pattern or slice range"
                        );
                    }
                }
            }

            for (Clip c : t.clips) {

                if (c.pattern < 0
                        || c.pattern >= t.patterns.size()
                        || c.at < 0
                        || c.at >= MAX
                        || c.repeats < 1
                        || c.repeats > 1024) {

                    throw new IllegalArgumentException(
                            "Invalid clip"
                    );
                }
            }
        }

        events();
    }

    static void range(
            double x,
            double a,
            double b
    ) {

        if (!Double.isFinite(x)
                || x < a
                || x > b) {

            throw new IllegalArgumentException(
                    "Value outside " + a + "–" + b
            );
        }
    }

    Project copy() {

        return decode(
                encode()
        );
    }

    // =====================================================
    // SERIALIZATION UTILITIES
    // =====================================================

    private static void put(
            Properties p,
            String k,
            Object v
    ) {

        p.setProperty(
                k,
                String.valueOf(v)
        );
    }

    private static String get(
            Properties p,
            String k
    ) {

        return Objects.requireNonNull(
                p.getProperty(k),
                "Missing " + k
        );
    }

    private static int num(
            Properties p,
            String k
    ) {

        return Integer.parseInt(
                get(p, k)
        );
    }

    private static double dbl(
            Properties p,
            String k
    ) {

        return Double.parseDouble(
                get(p, k)
        );
    }

    private static boolean bool(
            Properties p,
            String k
    ) {

        String v = get(p, k);

        if (!v.equals("true")
                && !v.equals("false")) {

            throw new IllegalArgumentException(k);
        }

        return Boolean.parseBoolean(v);
    }

    private static int count(
            Properties p,
            String k,
            int max
    ) {

        int n = num(p, k);

        if (n < 0 || n > max) {

            throw new IllegalArgumentException(k);
        }

        return n;
    }

    private static String array(double[] a) {

        return String.join(
                ",",

                Arrays.stream(a)
                        .mapToObj(Double::toString)
                        .toList()
        );
    }

    private static double[] array(String a) {

        return Arrays.stream(
                        a.split(",", -1)
                )
                .mapToDouble(Double::parseDouble)
                .toArray();
    }

    // =====================================================
    // UNIFIED PROJECT SERIALIZATION
    // =====================================================

    private Properties encode() {

        Properties p = new Properties();

        put(p, "version", 1);

        put(p, "name", name);
        put(p, "bpm", bpm);
        put(p, "length", length);
        put(p, "key", key);
        put(p, "mode", mode);

        put(p, "swing", swing);
        put(p, "swingGridOnly", swingGridOnly);
        put(p, "master", master);
        put(p, "clipDrive", clipDrive);

        put(p, "multiband", multiband);
        put(p, "lowCross", lowCross);
        put(p, "highCross", highCross);

        put(p, "threshold", array(threshold));
        put(p, "ratio", array(ratio));
        put(p, "attack", array(attack));
        put(p, "release", array(release));
        put(p, "makeup", array(makeup));

        put(p, "tracks", tracks.size());

        for (int i = 0; i < tracks.size(); i++) {

            Track t = tracks.get(i);

            String k = "t." + i + ".";

            put(p, k + "name", t.name);
            put(p, k + "type", t.type);
            put(p, k + "wave", t.wave);
            put(p, k + "engine", t.engine);
            put(p, k + "root", t.root);

            put(p, k + "mute", t.mute);
            put(p, k + "solo", t.solo);

            put(p, k + "sample", t.sample);
            put(p, k + "stretch", t.stretch);
            put(p, k + "slices", array(t.slices));

            for (P a : P.values()) {

                put(
                        p,
                        k + a,
                        t.values.get(a)
                );

                put(
                        p,
                        k + a + ".auto",

                        String.join(
                                ";",

                                t.automation.get(a)
                                        .entrySet()
                                        .stream()
                                        .map(e ->
                                                e.getKey()
                                                        + ","
                                                        + e.getValue()
                                        )
                                        .toList()
                        )
                );
            }

            put(
                    p,
                    k + "patterns",
                    t.patterns.size()
            );

            for (int j = 0; j < t.patterns.size(); j++) {

                Pattern a = t.patterns.get(j);

                String q = k + "p." + j + ".";

                put(p, q + "name", a.name);
                put(p, q + "length", a.length);
                put(p, q + "notes", a.notes.size());

                for (int h = 0; h < a.notes.size(); h++) {

                    Note n = a.notes.get(h);

                    put(p, q + h, n.encode());
                }
            }

            put(
                    p,
                    k + "clips",
                    t.clips.size()
            );

            for (int j = 0; j < t.clips.size(); j++) {

                Clip c = t.clips.get(j);

                put(
                        p,
                        k + "c." + j,

                        c.pattern + ","
                                + c.at + ","
                                + c.repeats
                );
            }
        }

        return p;
    }

    private static int n(
            String[] a,
            int i
    ) {

        return Integer.parseInt(a[i]);
    }

    private static void fill(
            double[] a,
            String v
    ) {

        double[] b = array(v);

        if (b.length != a.length) {

            throw new IllegalArgumentException(
                    "Invalid band array"
            );
        }

        System.arraycopy(
                b,
                0,
                a,
                0,
                a.length
        );
    }

    // =====================================================
    // PROJECT DESERIALIZATION
    // =====================================================

    private static Project decode(Properties p) {

        if (num(p, "version") != 1) {

            throw new IllegalArgumentException(
                    "Unsupported project version"
            );
        }

        Project s = new Project();

        s.name = get(p, "name");
        s.bpm = num(p, "bpm");
        s.length = num(p, "length");
        s.key = num(p, "key");
        s.mode = num(p, "mode");

        s.swing = dbl(p, "swing");
        s.swingGridOnly = p.containsKey("swingGridOnly") && bool(p, "swingGridOnly");
        s.master = dbl(p, "master");
        s.clipDrive = dbl(p, "clipDrive");

        s.multiband = bool(p, "multiband");
        s.lowCross = dbl(p, "lowCross");
        s.highCross = dbl(p, "highCross");

        fill(s.threshold, get(p, "threshold"));
        fill(s.ratio, get(p, "ratio"));
        fill(s.attack, get(p, "attack"));
        fill(s.release, get(p, "release"));
        fill(s.makeup, get(p, "makeup"));

        for (int i = 0, z = count(p, "tracks", 64);
             i < z;
             i++) {

            String k = "t." + i + ".";

            Track t = new Track(
                    num(p, k + "type")
            );

            s.tracks.add(t);

            t.name = get(p, k + "name");
            t.wave = num(p, k + "wave");
            t.engine = num(p, k + "engine");
            t.root = num(p, k + "root");

            t.mute = bool(p, k + "mute");
            t.solo = bool(p, k + "solo");

            t.sample = get(p, k + "sample");
            t.stretch = dbl(p, k + "stretch");
            t.slices = array(get(p, k + "slices"));

            for (P a : P.values()) {

                t.set(
                        a,
                        dbl(p, k + a)
                );

                String v = get(
                        p,
                        k + a + ".auto"
                );

                if (!v.isEmpty()) {

                    for (String point : v.split(";")) {

                        String[] f = point.split(",");

                        t.automation.get(a).put(
                                n(f, 0),
                                Double.parseDouble(f[1])
                        );
                    }
                }
            }

            for (int j = 0, y = count(
                    p,
                    k + "patterns",
                    1024
            ); j < y; j++) {

                String q = k + "p." + j + ".";

                Pattern a = new Pattern(
                        get(p, q + "name"),
                        num(p, q + "length")
                );

                t.patterns.add(a);

                for (int h = 0, x = count(
                        p,
                        q + "notes",
                        MAX_EVENTS
                ); h < x; h++) {

                    a.notes.add(Note.decode(get(p, q + h)));
                }
            }

            for (int j = 0, y = count(
                    p,
                    k + "clips",
                    10000
            ); j < y; j++) {

                String[] f = get(
                        p,
                        k + "c." + j
                ).split(",");

                t.clips.add(
                        new Clip(
                                n(f, 0),
                                n(f, 1),
                                n(f, 2)
                        )
                );
            }
        }

        s.validate();

        return s;
    }

    // =====================================================
    // ATOMIC PROJECT SAVE
    // =====================================================

    void save(Path path) throws IOException {

        validate();

        Path target = path.toAbsolutePath();

        Path tmp = Files.createTempFile(
                target.getParent(),
                ".project-",
                ".tmp"
        );

        try {

            try (OutputStream out = Files.newOutputStream(tmp)) {

                encode().store(
                        out,
                        "RaveOS"
                );
            }

            try {

                Files.move(
                        tmp,
                        target,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                );

            } catch (AtomicMoveNotSupportedException e) {

                Files.move(
                        tmp,
                        target,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }

        } finally {

            Files.deleteIfExists(tmp);
        }
    }

    // =====================================================
    // PROJECT LOAD
    // =====================================================

    static Project load(Path path) throws IOException {

        if (Files.size(path) > 64L * 1024 * 1024) {

            throw new IOException(
                    "Project exceeds 64 MiB"
            );
        }

        Properties p = new Properties();

        try (InputStream in = Files.newInputStream(path)) {

            p.load(in);
        }

        try {

            return decode(p);

        } catch (RuntimeException e) {

            throw new IOException(
                    "Invalid RaveOS project",
                    e
            );
        }
    }

    // =====================================================
    // MIDI IMPORT
    // =====================================================

    static Project midiIn(Path file) throws Exception {

        Sequence seq = MidiSystem.getSequence(
                file.toFile()
        );

        if (seq.getDivisionType() != Sequence.PPQ) {

            throw new IOException(
                    "SMPTE MIDI is not supported"
            );
        }

        Project p = new Project();

        p.name = file.getFileName().toString();
        p.bpm = 120;

        p.length = (int) Math.max(
                1,

                Math.min(
                        MAX,

                        Math.ceil(
                                seq.getTickLength() * (double) PPQ
                                        / seq.getResolution()
                        )
                )
        );

        if (seq.getTickLength() * (double) PPQ
                / seq.getResolution() > MAX) {

            throw new IOException(
                    "MIDI exceeds 256 bars"
            );
        }

        TreeMap<Long, Integer> tempos =
                new TreeMap<>();

        for (javax.sound.midi.Track mt : seq.getTracks()) {

            for (int i = 0; i < mt.size(); i++) {

                MidiEvent e = mt.get(i);

                if (e.getMessage() instanceof MetaMessage m
                        && m.getType() == 0x51
                        && m.getData().length == 3) {

                    byte[] b = m.getData();

                    int us = (b[0] & 255) << 16
                            | (b[1] & 255) << 8
                            | (b[2] & 255);

                    if (us > 0) {

                        tempos.put(
                                e.getTick(),
                                us
                        );
                    }
                }
            }
        }

        if (!tempos.isEmpty()) {

            p.bpm = (int) Math.round(
                    60000000.0
                            / tempos.firstEntry().getValue()
            );

            if (p.bpm < 20 || p.bpm > 300) {

                throw new IOException(
                        "MIDI tempo outside 20–300 BPM"
                );
            }

            if (new HashSet<>(tempos.values()).size() > 1

                    || (tempos.firstKey() > 0
                    && tempos.firstEntry().getValue() != 500000)) {

                throw new IOException(
                        "Tempo-changing MIDI requires "
                                + "a constant-tempo conversion first"
                );
            }
        }

        record On(
                int at,
                int velocity
        ) {}

        for (javax.sound.midi.Track mt : seq.getTracks()) {

            Map<Integer, ArrayDeque<On>> active =
                    new HashMap<>();

            Map<Integer, Pattern> channels =
                    new TreeMap<>();

            for (int i = 0; i < mt.size(); i++) {

                MidiEvent e = mt.get(i);

                if (!(e.getMessage() instanceof ShortMessage m)) {
                    continue;
                }

                int cmd = m.getCommand();
                int ch = m.getChannel();
                int pitch = m.getData1();
                int id = ch * 128 + pitch;

                int at = (int) Math.round(
                        e.getTick() * (double) PPQ
                                / seq.getResolution()
                );

                if (cmd == ShortMessage.NOTE_ON
                        && m.getData2() > 0) {

                    active.computeIfAbsent(
                            id,
                            k -> new ArrayDeque<>()
                    ).add(
                            new On(
                                    at,
                                    m.getData2()
                            )
                    );

                } else if (
                        cmd == ShortMessage.NOTE_OFF
                                || cmd == ShortMessage.NOTE_ON
                ) {

                    var q = active.get(id);

                    if (q == null || q.isEmpty()) {
                        continue;
                    }

                    On on = q.remove();

                    if (on.at < p.length) {

                        channels.computeIfAbsent(
                                ch,

                                k -> new Pattern(
                                        "MIDI phrase",
                                        p.length
                                )

                        ).notes.add(
                                new Note(
                                        on.at,

                                        Math.min(
                                                p.length - on.at,

                                                Math.max(
                                                        1,
                                                        at - on.at
                                                )
                                        ),

                                        pitch,
                                        on.velocity,

                                        false,
                                        false,
                                        0
                                )
                        );
                    }
                }
            }

            // Close unmatched note-on events.

            for (var e : active.entrySet()) {

                for (On on : e.getValue()) {

                    if (on.at < p.length) {

                        channels.computeIfAbsent(
                                e.getKey() / 128,

                                k -> new Pattern(
                                        "MIDI phrase",
                                        p.length
                                )

                        ).notes.add(
                                new Note(
                                        on.at,
                                        p.length - on.at,
                                        e.getKey() % 128,
                                        on.velocity,
                                        false,
                                        false,
                                        0
                                )
                        );
                    }
                }
            }

            for (var e : channels.entrySet()) {

                if (e.getKey() == 9) {

                    Map<Integer, Pattern> drums =
                            new TreeMap<>();

                    for (Note n : e.getValue().notes) {

                        int type = switch (n.pitch) {

                            case 35, 36 -> 0;

                            case 42, 44 -> 2;

                            case 46 -> 3;

                            default -> 1;
                        };

                        drums.computeIfAbsent(
                                type,

                                k -> new Pattern(
                                        "MIDI drums",
                                        p.length
                                )

                        ).notes.add(n);
                    }

                    for (var d : drums.entrySet()) {

                        Track t = p.add(
                                d.getKey()
                        );

                        t.patterns.set(
                                0,
                                d.getValue()
                        );
                    }

                } else {

                    Track t = p.add(6);

                    t.name = "MIDI channel "
                            + (e.getKey() + 1);

                    t.patterns.set(
                            0,
                            e.getValue()
                    );
                }
            }
        }

        p.validate();

        return p;
    }

    // =====================================================
    // MIDI EXPORT
    // =====================================================

    private static void midiNote(
            javax.sound.midi.Track t,
            int cmd,
            int ch,
            int pitch,
            int vel,
            long at
    ) throws Exception {

        ShortMessage m = new ShortMessage();

        m.setMessage(
                cmd,
                ch,
                pitch,
                vel
        );

        t.add(
                new MidiEvent(
                        m,
                        at
                )
        );
    }

    void midiOut(Path path) throws Exception {

        validate();

        Sequence seq = new Sequence(
                Sequence.PPQ,
                PPQ
        );

        var tempo = seq.createTrack();

        int us = (int) Math.round(
                60000000.0 / bpm
        );

        MetaMessage m = new MetaMessage();

        m.setMessage(
                0x51,

                new byte[]{
                        (byte) (us >> 16),
                        (byte) (us >> 8),
                        (byte) us
                },

                3
        );

        tempo.add(
                new MidiEvent(m, 0)
        );

        var ev = events();

        int melodic = 0;

        for (int i = 0; i < tracks.size(); i++) {

            Track t = tracks.get(i);

            var mt = seq.createTrack();

            int ch = t.type < 4

                    ? 9

                    : melodic++ % 15;

            if (t.type >= 4 && ch >= 9) {
                ch++;
            }

            byte[] name = t.name.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8
            );

            MetaMessage nm = new MetaMessage();

            nm.setMessage(
                    3,
                    name,
                    name.length
            );

            mt.add(
                    new MidiEvent(nm, 0)
            );

            for (Event e : ev) {

                if (e.track != i) {
                    continue;
                }

                int pitch = e.note.pitch;

                int start = e.at;
                if (!swingGridOnly || e.note.degree != 0) start += (int) Math.round(swingOffset(e.at, swing));
                if (start >= length) start = e.at;

                midiNote(
                        mt,
                        ShortMessage.NOTE_ON,
                        ch,
                        pitch,
                        e.note.velocity,
                        start
                );

                midiNote(
                        mt,
                        ShortMessage.NOTE_OFF,
                        ch,
                        pitch,
                        0,
                        start + e.length
                );
            }
        }

        if (MidiSystem.write(
                seq,
                1,
                path.toFile()
        ) == 0) {

            throw new IOException(
                    "MIDI writer unavailable"
            );
        }
    }
}
