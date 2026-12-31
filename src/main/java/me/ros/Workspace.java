package me.ros;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.prefs.Preferences;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

final class Workspace {
    private static final int MAX_PROJECT_BYTES =
            16 * 1024 * 1024;

    private static final String SONG_FILE = "song.ros";
    private static final String SAMPLE_DIR = "Samples";

    final Path root;
    final Path projects;
    final Path exports;
    final Path archive;
    final Path trackLibrary;

    final List<String> warnings = new ArrayList<>();

    record Entry(
            Path dir,
            Song song,
            long modified
    ) {}

    Workspace(Path folder) throws IOException {
        root = Files.createDirectories(
                folder.toAbsolutePath().normalize()
        ).toRealPath();

        projects = subdirectory(root, "Projects");
        exports = subdirectory(root, "Exports");
        archive = subdirectory(root, "Archive");
        trackLibrary = subdirectory(root, "TrackLibrary");
    }

    private static Path subdirectory(
            Path root,
            String name
    ) throws IOException {
        Path path = root.resolve(name);

        if (Files.isSymbolicLink(path)) {
            throw new IOException(
                    "Unexpected symbolic link: " + path
            );
        }

        Files.createDirectories(path);

        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) {
            throw new IOException(
                    "Not a directory: " + path
            );
        }

        return path;
    }

    static Preferences settings() {
        return Preferences.userNodeForPackage(Main.class);
    }

    static Path location() {
        return Path.of(
                settings().get(
                        "folder",
                        Path.of(
                                System.getProperty("user.home"),
                                "RaveOS"
                        ).toString()
                )
        );
    }

    List<Entry> list() throws IOException {
        warnings.clear();

        List<Entry> result = new ArrayList<>();

        try (var dirs = Files.list(projects)) {
            for (Path dir : dirs.toList()) {
                if (!Files.isDirectory(
                        dir, NOFOLLOW_LINKS
                )) {
                    continue;
                }

                Path file = dir.resolve(SONG_FILE);

                if (!Files.exists(
                        file, NOFOLLOW_LINKS
                )) {
                    continue;
                }

                try {
                    result.add(
                            new Entry(
                                    dir,
                                    load(dir),
                                    Files.getLastModifiedTime(
                                            file,
                                            NOFOLLOW_LINKS
                                    ).toMillis()
                            )
                    );

                } catch (IOException | RuntimeException ex) {
                    warnings.add(
                            dir + " — "
                                    + Objects.toString(
                                    ex.getMessage(),
                                    ex.toString()
                            )
                    );
                }
            }
        }

        result.sort(
                Comparator.comparingLong(Entry::modified)
                        .reversed()
                        .thenComparing(
                                e -> e.dir().toString()
                        )
        );

        return result;
    }

    Path create(
            Song song,
            Path original
    ) throws IOException {
        validate(song);

        Path dir = Files.createDirectory(
                projects.resolve(
                        UUID.randomUUID().toString()
                )
        );

        try {
            Files.createDirectory(
                    dir.resolve(SAMPLE_DIR)
            );

            if (original != null) {
                Set<String> copied = new HashSet<>();

                for (Song.Lane lane : song.lanes) {
                    if (!lane.sample.isEmpty()
                            && copied.add(lane.sample)) {

                        Path source = sample(
                                original,
                                lane.sample
                        );

                        if (!Files.isRegularFile(
                                source,
                                NOFOLLOW_LINKS
                        )) {
                            throw new IOException(
                                    "Missing WAV sample: "
                                            + lane.sample
                            );
                        }

                        Files.copy(
                                source,
                                sample(dir, lane.sample),
                                NOFOLLOW_LINKS
                        );
                    }
                }
            }

            save(dir, song);

            return dir;

        } catch (IOException | RuntimeException ex) {
            try {
                deleteTree(dir);

            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }

            throw ex;
        }
    }

    static Path sample(
            Path dir,
            String name
    ) throws IOException {
        if (name == null
                || name.length() > 200
                || !name.matches(
                "[a-zA-Z0-9_-]+[.]wav"
        )) {
            throw new IOException(
                    "Invalid sample filename."
            );
        }

        Path samples = dir.resolve(SAMPLE_DIR);

        Path file = samples.resolve(name);

        if (Files.isSymbolicLink(dir)
                || Files.isSymbolicLink(samples)
                || Files.isSymbolicLink(file)) {

            throw new IOException(
                    "Unexpected symbolic link in sample path: "
                            + file
            );
        }

        return file;
    }

    static void replace(
            Path temp,
            Path file
    ) throws IOException {
        try {
            Files.move(
                    temp,
                    file,
                    ATOMIC_MOVE,
                    REPLACE_EXISTING
            );

        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(
                    temp,
                    file,
                    REPLACE_EXISTING
            );
        }
    }

    private static void name(
            String text,
            int limit,
            String label
    ) throws IOException {
        if (text == null
                || text.isBlank()
                || text.length() > limit
                || text.codePoints().anyMatch(
                Character::isISOControl
        )) {
            throw new IOException(
                    label
                            + " must contain 1–"
                            + limit
                            + " printable characters."
            );
        }
    }

    private static int range(
            int value,
            int min,
            int max,
            String label
    ) throws IOException {
        if (value < min || value > max) {
            throw new IOException(
                    label
                            + " is outside "
                            + min
                            + "–"
                            + max
                            + "."
            );
        }

        return value;
    }

    private static void percent(
            int value,
            String label
    ) throws IOException {
        range(value, 0, 100, label);
    }

    /**
     * Shared model validation.
     *
     * Used by persistence and audio rendering.
     * Does not require referenced sample files to exist.
     */
    static void validate(Song song) throws IOException {
        if (song == null) {
            throw new IOException("Missing song.");
        }

        name(song.name, 80, "Project name");

        range(
                song.steps(),
                Song.MIN_TICKS,
                Song.MAX_TICKS,
                "Song length"
        );

        range(
                song.style,
                0,
                Song.STYLES.length - 1,
                "Style"
        );

        range(song.bpm, 60, 220, "Tempo");
        range(song.key, 0, 11, "Key");

        percent(song.masterGain, "Master gain");
        percent(song.reverb, "Reverb");
        percent(song.delay, "Delay");

        range(song.swing, 0, 60, "Swing");
        range(song.width, 0, 150, "Stereo width");

        if (song.lanes == null
                || song.lanes.length > Song.MAX_TRACKS) {
            throw new IOException("Invalid track count.");
        }

        int events = 0;
        for (int i = 0; i < song.lanes.length; i++) {
            Song.Lane lane = song.lanes[i];

            if (lane == null) {
                throw new IOException(
                        "Missing track " + (i + 1) + "."
                );
            }

            name(lane.name, 64, "Track name");

            range(
                    lane.type,
                    0,
                    Song.TRACKS.length - 1,
                    "Track type"
            );

            range(
                    lane.soundEngine,
                    0,
                    Song.SOUND_ENGINES.length - 1,
                    "Sound engine"
            );

            range(
                    lane.waveform,
                    0,
                    Song.WAVEFORMS.length - 1,
                    "Waveform"
            );

            percent(lane.sub, "Sub");
            percent(lane.detune, "Detune");
            percent(lane.modulation, "Modulation");

            percent(lane.attack, "Attack");
            percent(lane.decay, "Decay");
            percent(lane.sustain, "Sustain");
            percent(lane.release, "Release");

            percent(lane.gain, "Track gain");

            range(lane.pan, -100, 100, "Pan");
            range(lane.cutoff, 80, 18000, "Cutoff");

            percent(lane.resonance, "Resonance");
            percent(lane.drive, "Drive");

            range(
                    lane.sampleRootMidi,
                    24,
                    96,
                    "Sample root"
            );

            range(
                    lane.rule,
                    0,
                    Song.RULES.length - 1,
                    "Pattern rule"
            );

            range(lane.density, 1, 16, "Density");

            if (lane.presetId == null
                    || lane.presetId.length() > 80
                    || !lane.presetId.matches(
                    "[a-zA-Z0-9_-]*"
            )) {
                throw new IOException(
                        "Invalid track library reference."
                );
            }

            if (lane.sample == null
                    || lane.sample.length() > 200
                    || (!lane.sample.isEmpty()
                    && !lane.sample.matches(
                    "[a-zA-Z0-9_-]+[.]wav"
            ))) {
                throw new IOException(
                        "Invalid sample reference."
                );
            }

            events += lane.pattern.notes.size();
            if (lane.pattern.length != song.lengthPPQ || events > Project.MAX_EVENTS)
                throw new IOException("Invalid pattern length or too many notes");
        }
    }

    private static void verifySamples(
            Path dir,
            Song song
    ) throws IOException {
        Set<String> seen = new HashSet<>();

        for (Song.Lane lane : song.lanes) {
            if (!lane.sample.isEmpty()
                    && seen.add(lane.sample)
                    && !Files.isRegularFile(
                    sample(dir, lane.sample),
                    NOFOLLOW_LINKS
            )) {
                throw new IOException(
                        "Missing WAV sample for "
                                + lane.name
                                + ": "
                                + lane.sample
                );
            }
        }
    }

    static void save(
            Path dir,
            Song song
    ) throws IOException {
        validate(song);
        verifySamples(dir, song);

        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) {
            throw new IOException(
                    "Invalid project directory: " + dir
            );
        }

        Path target = dir.resolve(SONG_FILE);

        if (Files.isSymbolicLink(target)) {
            throw new IOException(
                    "Project file is a symbolic link."
            );
        }

        Properties p = new Properties();

        p.setProperty("format", "7");

        p.setProperty(
                "trackCount",
                Integer.toString(song.lanes.length)
        );

        p.setProperty("name", song.name);

        p.setProperty(
                "lengthPPQ",
                Integer.toString(song.lengthPPQ)
        );

        p.setProperty(
                "controls",
                join(
                        " ",
                        song.style,
                        song.bpm,
                        song.key,
                        song.seed,
                        song.masterGain,
                        song.reverb,
                        song.delay,
                        song.swing,
                        song.width
                )
        );

        for (int i = 0; i < song.lanes.length; i++) {
            Song.Lane l = song.lanes[i];

            p.setProperty(
                    "trackType." + i,
                    Integer.toString(l.type)
            );

            p.setProperty(
                    "trackName." + i,
                    l.name
            );

            p.setProperty(
                    "presetId." + i,
                    l.presetId
            );

            p.setProperty(
                    "lane." + i,
                    join(
                            " ",
                            l.gain,
                            l.pan,
                            l.cutoff,
                            l.resonance,
                            l.drive,
                            l.sampleRootMidi,
                            l.rule,
                            l.density
                    ) + " " + l.mute
            );

            p.setProperty(
                    "sound." + i,
                    join(
                            " ",
                            l.soundEngine,
                            l.waveform,
                            l.sub,
                            l.detune,
                            l.modulation,
                            l.attack,
                            l.decay,
                            l.sustain,
                            l.release
                    )
            );

            p.setProperty(
                    "sample." + i,
                    l.sample
            );

            StringBuilder data = new StringBuilder();
            for (var n : l.pattern.notes) {
                data.append(n.encode()).append(';');
            }
            p.setProperty("events." + i, data.toString());
            StringBuilder defaults = new StringBuilder();
            l.rests.forEach((step, r) -> defaults.append(step).append(',')
                    .append(r.velocity()).append(',').append(r.gate()).append(';'));
            p.setProperty("rests." + i, defaults.toString());
        }

        Path temp = Files.createTempFile(
                dir,
                "save-",
                ".tmp"
        );

        try {
            try (FileOutputStream out =
                         new FileOutputStream(
                                 temp.toFile()
                         )) {

                p.store(out, "RaveOS format 7");

                out.getFD().sync();
            }

            if (Files.size(temp) > MAX_PROJECT_BYTES) throw new IOException("Project too large");
            replace(temp, target);

        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String join(
            String separator,
            int... values
    ) {
        StringBuilder text = new StringBuilder();

        for (int value : values) {
            if (!text.isEmpty()) {
                text.append(separator);
            }

            text.append(value);
        }

        return text.toString();
    }

    private static String required(
            Properties p,
            String key
    ) throws IOException {
        String value = p.getProperty(key);

        if (value == null) {
            throw new IOException(
                    "Project is missing setting: " + key
            );
        }

        return value;
    }

    private static int number(
            String value,
            int min,
            int max,
            String label
    ) throws IOException {
        try {
            return range(
                    Integer.parseInt(value.trim()),
                    min,
                    max,
                    label
            );

        } catch (NumberFormatException ex) {
            throw new IOException(
                    "Invalid numeric setting: " + label,
                    ex
            );
        }
    }

    private static String[] fields(
            Properties p,
            String key,
            int count
    ) throws IOException {
        String[] parts = required(p, key)
                .trim()
                .split("\\s+");

        if (parts.length != count) {
            throw new IOException(
                    "Invalid field count: " + key
            );
        }

        return parts;
    }

    private static int[] decodeSeries(
            Properties p,
            String key,
            int length,
            int min,
            int max
    ) throws IOException {
        String[] parts = required(p, key)
                .split(",", -1);

        if (parts.length != length) {
            throw new IOException(
                    "Invalid series length: " + key
            );
        }

        int[] result = new int[length];

        for (int i = 0; i < length; i++) {
            result[i] = number(
                    parts[i],
                    min,
                    max,
                    key
            );
        }

        return result;
    }

    private static boolean parseBoolean(
            String value
    ) throws IOException {
        if (!value.equalsIgnoreCase("true")
                && !value.equalsIgnoreCase("false")) {
            throw new IOException(
                    "Invalid mute setting."
            );
        }

        return Boolean.parseBoolean(value);
    }

    static Song load(Path dir) throws IOException {
        Path file = dir.resolve(SONG_FILE);

        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)
                || !Files.isRegularFile(
                file, NOFOLLOW_LINKS
        )) {
            throw new IOException(
                    "Invalid project file: " + file
            );
        }

        Properties p = new Properties();

        try (InputStream in =
                     Files.newInputStream(
                             file,
                             NOFOLLOW_LINKS
                     )) {

            byte[] bytes = in.readNBytes(
                    MAX_PROJECT_BYTES + 1
            );

            if (bytes.length > MAX_PROJECT_BYTES) {
                throw new IOException(
                        "Project file exceeds 16 MiB."
                );
            }

            p.load(
                    new ByteArrayInputStream(bytes)
            );

        } catch (IllegalArgumentException ex) {
            throw new IOException(
                    "Malformed project file.",
                    ex
            );
        }

        int version = number(
                required(p, "format"),
                1, 7,
                "Project format"
        );

        String title = required(p, "name");

        name(title, 80, "Project name");

        String order = null;

        int length;
        int pulses = 0;

        if (version == 1) {
            order = required(p, "order")
                    .replaceAll("\\s", "")
                    .toUpperCase(Locale.ROOT);

            if (!order.matches("[A-D]{1,256}")) {
                throw new IOException(
                        "Invalid legacy arrangement."
                );
            }

            length = order.length()
                    * Song.TICKS_PER_BAR;

        } else if (version == 7) {
            pulses = number(required(p, "lengthPPQ"), 1, Project.MAX, "Length");
            length = (pulses + Project.STEP - 1) / Project.STEP;
        } else {
            length = number(
                    required(p, "lengthTicks"),
                    Song.MIN_TICKS,
                    Song.MAX_TICKS,
                    "Song length"
            );
        }

        Song song = Song.empty(
                title,
                length,
                version < 4
        );

        if (version == 7) song.lengthPPQ = pulses;

        String[] c = fields(
                p,
                "controls",
                version >= 3 ? 9 : 4
        );

        song.style = number(
                c[0], 0,
                Song.STYLES.length - 1,
                "Style"
        );

        song.bpm = number(c[1], 60, 220, "Tempo");
        song.key = number(c[2], 0, 11, "Key");

        song.seed = number(
                c[3],
                Integer.MIN_VALUE,
                Integer.MAX_VALUE,
                "Seed"
        );

        if (version >= 3) {
            song.masterGain = number(
                    c[4], 0, 100, "Master gain"
            );

            song.reverb = number(
                    c[5], 0, 100, "Reverb"
            );

            song.delay = number(
                    c[6], 0, 100, "Delay"
            );

            song.swing = number(
                    c[7], 0, 60, "Swing"
            );

            song.width = number(
                    c[8], 0, 150, "Width"
            );
        }

        int[] legacyMap = {
                0, 1, 2, 4, 6, 7
        };

        int count = version >= 4
                ? number(
                required(p, "trackCount"),
                0,
                Song.MAX_TRACKS,
                "Track count"
        )
                : version == 3
                ? Song.TRACKS.length
                : legacyMap.length;

        if (version >= 4) {
            song.lanes = new Song.Lane[count];
        }

        for (int i = 0; i < count; i++) {
            Song.Lane lane;

            if (version >= 4) {
                int type = number(
                        required(p, "trackType." + i),
                        0,
                        Song.TRACKS.length - 1,
                        "Track type"
                );

                lane = new Song.Lane(length, type);
                lane.pattern.length = song.lengthPPQ;

                song.lanes[i] = lane;

            } else {
                lane = song.lanes[
                        version == 3
                                ? i
                                : legacyMap[i]
                        ];
            }

            String[] s = fields(
                    p,
                    "lane." + i,
                    version >= 3 ? 9 : 4
            );

            lane.gain = number(
                    s[0], 0, 100, "Gain"
            );

            if (version >= 3) {
                lane.pan = number(
                        s[1], -100, 100, "Pan"
                );

                lane.cutoff = number(
                        s[2], 80, 18000, "Cutoff"
                );

                lane.resonance = number(
                        s[3], 0, 100, "Resonance"
                );

                lane.drive = number(
                        s[4], 0, 100, "Drive"
                );

                lane.sampleRootMidi = number(
                        s[5], 24, 96, "Sample root"
                );

                lane.rule = number(
                        s[6],
                        0,
                        Song.RULES.length - 1,
                        "Rule"
                );

                lane.density = number(
                        s[7], 1, 16, "Density"
                );

                lane.mute = parseBoolean(s[8]);

            } else {
                lane.rule = number(
                        s[1],
                        0,
                        Song.RULES.length - 1,
                        "Rule"
                );

                lane.density = number(
                        s[2], 1, 16, "Density"
                );

                lane.mute = parseBoolean(s[3]);
            }

            if (version >= 5) {
                lane.name = required(
                        p, "trackName." + i
                );

                lane.presetId = p.getProperty(
                        "presetId." + i,
                        ""
                );
            }

            if (version >= 6) {
                String[] a = fields(
                        p,
                        "sound." + i,
                        9
                );

                lane.soundEngine = number(
                        a[0],
                        0,
                        Song.SOUND_ENGINES.length - 1,
                        "Engine"
                );

                lane.waveform = number(
                        a[1],
                        0,
                        Song.WAVEFORMS.length - 1,
                        "Waveform"
                );

                lane.sub = number(
                        a[2], 0, 100, "Sub"
                );

                lane.detune = number(
                        a[3], 0, 100, "Detune"
                );

                lane.modulation = number(
                        a[4], 0, 100, "Modulation"
                );

                lane.attack = number(
                        a[5], 0, 100, "Attack"
                );

                lane.decay = number(
                        a[6], 0, 100, "Decay"
                );

                lane.sustain = number(
                        a[7], 0, 100, "Sustain"
                );

                lane.release = number(
                        a[8], 0, 100, "Release"
                );
            }

            lane.sample = p.getProperty(
                    "sample." + i,
                    ""
            );

            if (version == 7) {
                try {
                    StringTokenizer rows = new StringTokenizer(required(p, "events." + i), ";");
                    while (rows.hasMoreTokens()) {
                        Project.Note note = Project.Note.decode(rows.nextToken());
                        if (note.slice() != 0) throw new IOException("Invalid Studio slice");
                        lane.add(note);
                    }
                    rows = new StringTokenizer(p.getProperty("rests." + i, ""), ";");
                    while (rows.hasMoreTokens()) {
                        String[] f = rows.nextToken().split(",", -1);
                        if (f.length != 3) throw new IOException("Invalid rest");
                        int step = number(f[0], 0, length - 1, "Step");
                        if (lane.degree(step) != 0) throw new IOException("Rest conflicts with note");
                        lane.setStep(step, 0, Integer.parseInt(f[1]), Integer.parseInt(f[2]));
                    }
                } catch (IllegalArgumentException ex) {
                    throw new IOException("Invalid PPQ data on track " + (i + 1), ex);
                }
                continue;
            }
            String notes = required(
                    p,
                    "notes." + i
            );

            int expected = version == 1
                    ? 64
                    : length;

            if (notes.length() != expected) {
                throw new IOException(
                        "Invalid notes length on track "
                                + (i + 1)
                );
            }

            for (int k = 0; k < notes.length(); k++) {
                char ch = notes.charAt(k);

                if (ch < '0' || ch > '8') {
                    throw new IOException(
                            "Invalid note on track "
                                    + (i + 1)
                    );
                }
            }

            int[] velocities = version < 3 ? null : decodeSeries(p, "velocity." + i, length, 1, 127);
            int[] gates = version < 3 ? null : decodeSeries(p, "gate." + i, length, 1, 32);
            for (int t = 0; t < length; t++) {
                int index = version != 1 ? t : (order.charAt(t / Song.TICKS_PER_BAR) - 'A')
                        * Song.TICKS_PER_BAR + t % Song.TICKS_PER_BAR;
                lane.setStep(t, notes.charAt(index) - '0',
                        velocities == null ? 100 : velocities[t], gates == null ? 4 : gates[t]);
            }
        }

        validate(song);

        verifySamples(dir, song);

        return song;
    }

    private static void deleteTree(
            Path root
    ) throws IOException {
        if (!Files.exists(root, NOFOLLOW_LINKS)) {
            return;
        }

        try (var paths = Files.walk(root)) {
            for (Path path : paths
                    .sorted(Comparator.reverseOrder())
                    .toList()) {

                Files.deleteIfExists(path);
            }
        }
    }
}
