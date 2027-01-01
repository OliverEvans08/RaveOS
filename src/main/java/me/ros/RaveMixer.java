package me.ros;

import java.util.*;
import java.nio.file.*;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.lang.Math.*;
import static me.ros.RaveDSP.*;
import static me.ros.RaveDSP.clamp;

final class RaveMixer {

    private static final int R = Audio.RATE;

    private static final int MAX_VOICES = 128;
    private static final int MAX_PER_TRACK = 8;

    private static final long SAMPLE_BUDGET = 128L << 20;

    private static final double SMOOTH = coefficient(.015, R);

    private static final double DC = coefficient(.009, R);

    private final Path dir;
    private final AtomicBoolean cancel;

    private final Map<String, Audio.Clip> samples =
    new HashMap<>();

    private final Map<String, AudioAsset> backing = new HashMap<>();
    private static final int WARP_FADE = R / 100;
    private static final class AudioPlay {
        final AudioTrack.Region region;
        final long start;
        final AudioWarp reader;
        double left, right, targetL, targetR;
        AudioPlay previous;
        long change;
        AudioPlay(AudioTrack.Region region, long start, AudioWarp reader, double left, double right) {
            this.region = region;
            this.start = start;
            this.reader = reader;
            this.left = this.targetL = left;
            this.right = this.targetR = right;
        }
    }
    private final Map<Integer, AudioPlay> audioHistory = new HashMap<>();
    private final ArrayList<AudioPlay> audioWindow = new ArrayList<>();
    private int backingWindow = -1;
    private boolean pendingBackingEdit;
    private final ArrayList<AudioPlay> audioRetired = new ArrayList<>();

    private void prepareBacking(Song s) throws Exception {
        Set<String> needed = new HashSet<>();
        for (AudioTrack t : s.audioTracks) for (var r : t.regions) needed.add(r.asset());
        backing.keySet().retainAll(needed);
        for (String name : needed) if (!backing.containsKey(name)) {
            Audio.check(cancel);
            backing.put(name, AudioAsset.open(Workspace.sample(dir, name)));
        }
        for (AudioTrack t : s.audioTracks) for (var r : t.regions)
        if ((long) r.offset() + r.frames() > backing.get(r.asset()).frames)
        throw new IOException("Audio region exceeds source length");
    }
    private void locateBacking(boolean edit) {
        // Only live structural edits retire old readers; natural clip endings
        // already have their own edge fades.
        List<AudioPlay> oldWindow = edit ? new ArrayList<>(audioWindow) : List.of();
        Set<AudioPlay> reused = edit ? Collections.newSetFromMap(new IdentityHashMap<>()) : null;
        audioWindow.clear();
        int bpm = (int) (denominator / Project.PPQ);
        // At a loop wrap (or discontinuous transport), no clip state carries over.
        if (backingWindow != windowStart && windowStart != backingWindow + Project.STEP) audioHistory.clear();
        backingWindow = windowStart;
        Set<Integer> retained = new HashSet<>();
        for (int i = 0; i < song.audioTracks.size(); i++) {
            AudioTrack t = song.audioTracks.get(i);
            double pan = (t.pan / 100.0 + 1) * PI / 4;
            double l = t.mute ? 0 : t.gain / 100.0 * sqrt(2) * cos(pan);
            double r = t.mute ? 0 : t.gain / 100.0 * sqrt(2) * sin(pan);
            for (int j = 0; j < t.regions.size(); j++) {
                var clip = t.regions.get(j);
                int key = i * AudioTrack.MAX_REGIONS + j;
                AudioPlay old = audioHistory.get(key);
                if (old != null && !old.region.sameRange(clip)) old = null;
                long start = sample((clip.at() - (long) windowStart) * NUM);
                if (old != null && old.region.mode() == AudioTrack.Mode.ORIGINAL
                    && clip.mode() == AudioTrack.Mode.ORIGINAL && old.start <= frame) start = old.start;
                long length = clip.playbackFrames(bpm);
                boolean overlaps = start < windowEnd && start + length > frame;
                // Remember already-started Original regions: a BPM edit must not
                // re-trigger or jump their source position mid-recording.
                if (!overlaps && !(clip.mode() == AudioTrack.Mode.ORIGINAL && old != null && old.start <= frame)) continue;
                retained.add(key);
                AudioPlay play;
                if (old != null && old.start == start && old.region.equals(clip)
                    && Double.compare(old.reader.speed, clip.speed(bpm)) == 0
                    && (clip.anchors().isEmpty() || old.reader.bpm == bpm)) {
                    play = old;
                    play.targetL = l;
                    play.targetR = r;
                    if (edit) reused.add(old);
                } else {
                    play = new AudioPlay(clip, start, new AudioWarp(backing.get(clip.asset()), clip, bpm), l, r);
                    if (old != null && old.start <= frame && frame < old.start + old.reader.length) {
                        old.previous = null;
                        play.previous = old;
                        play.change = frame;
                        if (edit) reused.add(old);
                    } else if (edit && start < frame) {
                        play.left = play.right = 0;
                    }
                }
                audioHistory.put(key, play);
                if (overlaps && (l != 0 || r != 0 || abs(play.left) + abs(play.right) > 1e-6 || play.previous != null)) audioWindow.add(play);
            }
        }
        audioHistory.keySet().retainAll(retained);
        if (edit) for (AudioPlay old : oldWindow) {
            if (!reused.contains(old) && old.start <= frame && frame < old.start + old.reader.length) {
                old.previous = null;
                old.change = frame;
                audioRetired.add(old);
            }
        }
    }

    private final ArrayList<Track> retired =
    new ArrayList<>();

    private Track[] tracks;

    private Song song;

    private final Space space = new Space();

    private long frame;
    private List<Event> score;
    private int cursor;
    private long denominator;
    private long remainder;
    private long origin;
    private long windowEnd;
    private long nextFrame = Long.MAX_VALUE;
    private int windowStart;
    private long windowUnits;
    private long phase;
    private static final long NUM = 60L * R;

    private double master;
    private double width;
    private double delay;
    private double reverb;

    private double kickEnv;

    private double comp = 1;

    private double lowL;
    private double lowR;

    private double masterL;
    private double masterR;

    private long dither = 0x357114L;

    Audio.Meter meter = new Audio.Meter(0, 0, 0);

    // =====================================================
    // PERSISTENT MIXING DESK CHANNEL
    // =====================================================

    private static final class Track {

        Song.Lane lane;

        final ArrayList<Voice> voices = new ArrayList<>();

        Synth mono;

        long gateEnd;
        long gridEnd;
        long lastStart = Long.MIN_VALUE;
        boolean gridVoice;

        double gainL;
        double gainR;

        double targetL;
        double targetR;

        double dcL;
        double dcR;

        double lowL;
        double lowR;

        double toneL;
        double toneR;

        final int index;

        Track(Song.Lane lane, int index) {

            this.lane = lane;

            this.index = index;

            updateGain();

            gainL = targetL;
            gainR = targetR;
        }

        void updateGain() {

            double p =
            (lane.pan / 100.0 + 1) * PI / 4;

            double g = level(lane) * 1.41421356;

            targetL = g * cos(p);

            targetR = g * sin(p);
        }

        void retire() {

            mono = null;

            for (Voice v : voices) {

                v.choke(R / 50);
            }
        }
    }

    // =====================================================
    // SAMPLE-ACCURATE MUSICAL EVENT
    // =====================================================

    // Units are sample frames multiplied by BPM * PPQ. Rounding is deferred
    // to the audio boundary, including the fractional phase of each loop.
    private record Event(long time, int track, int midi, int velocity, int duration, int at,
        long seed, boolean grid, boolean slide) {}

    // =====================================================
    // INITIALIZATION
    // =====================================================

    RaveMixer(
        Song s,
        Path dir,
        AtomicBoolean cancel
    ) throws Exception {

        this.dir = dir;

        this.cancel = cancel;

        song = s;

        prepare(s);
        prepareBacking(s);

        tracks = new Track[s.lanes.length];

        for (int i = 0; i < tracks.length; i++) {

            tracks[i] = new Track(s.lanes[i], i);
        }

        master = s.masterGain / 100.0;

        width = s.width / 100.0;

        delay = s.delay / 100.0;

        reverb = s.reverb / 100.0;

        space.tap = R * 45.0 / s.bpm;
        compile();
    }

    // =====================================================
    // SAMPLE BANK
    // =====================================================

    private void prepare(Song s) throws Exception {

        Set<String> needed = new HashSet<>();

        for (Song.Lane l : s.lanes) {

            if (!l.sample.isEmpty()) {

                needed.add(l.sample);
            }
        }

        samples.keySet().retainAll(needed);

        long bytes = 0;

        for (Audio.Clip c : samples.values()) {

            bytes += c.bytes();
        }

        Set<Audio.Clip> seen =
        Collections.newSetFromMap(
            new IdentityHashMap<>()
        );

        seen.addAll(samples.values());

        if (tracks != null) {

            for (Track t : tracks) {

                for (Voice v : t.voices) {

                    if (v instanceof Sample a
                        && seen.add(a.clip)) {

                        bytes += a.clip.bytes();
                    }
                }
            }
        }

        for (Track t : retired) {

            for (Voice v : t.voices) {

                if (v instanceof Sample a
                    && seen.add(a.clip)) {

                    bytes += a.clip.bytes();
                }
            }
        }

        for (String name : needed) {

            if (samples.containsKey(name)) {

                continue;
            }

            Audio.check(cancel);

            Path file = Workspace.sample(dir, name);

            if (!Files.isRegularFile(
                file,
                LinkOption.NOFOLLOW_LINKS
                )) {

                throw new IOException(
                    "Missing WAV: " + name
                );
            }

            Audio.Clip c = Audio.load(file, cancel);

            bytes += c.bytes();

            if (bytes > SAMPLE_BUDGET) {

                throw new IOException(
                    "Active sample bank exceeds 128 MiB."
                );
            }

            samples.put(name, c);
        }
    }

    // =====================================================
    // LIVE PROJECT UPDATES
    // =====================================================

    void sync(
        Song s,
        boolean structure
    ) throws Exception {

        prepare(s);
        prepareBacking(s);

        if (structure || tracks.length != s.lanes.length) {

            for (Track t : tracks) {

                t.retire();

                retired.add(t);
            }

            tracks = new Track[s.lanes.length];

            for (int i = 0; i < tracks.length; i++) {

                tracks[i] = new Track(s.lanes[i], i);

                tracks[i].gainL = 0;

                tracks[i].gainR = 0;
            }
        } else {

            for (int i = 0; i < tracks.length; i++) {

                Track t = tracks[i];

                Song.Lane a = t.lane;

                Song.Lane b = s.lanes[i];

                boolean different =

                a.type != b.type

                || a.soundEngine != b.soundEngine

                || !a.sample.equals(b.sample)

                || !a.presetId.equals(b.presetId);

                if (different) {

                    t.retire();
                } else {

                    for (Voice v : t.voices) {

                        if (v instanceof Synth sy) {

                            sy.configure(b);
                        }
                    }
                }

                t.lane = b;

                t.updateGain();
            }
        }

        boolean rebuild = structure || song.seed != s.seed || song.key != s.key
        || song.swing != s.swing || song.lengthPPQ != s.lengthPPQ
        || song.lanes.length != s.lanes.length;
        for (int i = 0; !rebuild && i < s.lanes.length; i++) {
            Song.Lane a = song.lanes[i], b = s.lanes[i];
            rebuild = a.type != b.type || a.mute != b.mute || (a.gain == 0) != (b.gain == 0)
            || !a.pattern.notes.equals(b.pattern.notes);
        }
        song = s;
        if (frame < windowEnd) locateBacking(true);
        else pendingBackingEdit = true;
        if (!rebuild) return;
        compile();
        if (frame < windowEnd) {
            // A published edit replaces future events, including within this window.
            locate();
            while (nextFrame < frame) {
                cursor++;
                advance();
            }
        }
    }

    // =====================================================
    // MUSICAL GAIN STAGING
    // =====================================================

    private static double level(Song.Lane l) {

        return l.mute

        ? 0

        : .76 * pow(l.gain / 100.0, 1.1);
    }

    // =====================================================
    // VINTAGE GROOVE SEQUENCER
    // =====================================================

    private void compile() {
        Project project = Project.arrangement(song);
        if (denominator == 0) denominator = (long) project.bpm * Project.PPQ;
        List<Project.Event> notes = project.events();
        score = new ArrayList<>(notes.size());
        long serial = 0;
        for (Project.Event event : notes) {
            int track = event.track();
            Song.Lane l = song.lanes[track];
            if (l.mute || l.gain == 0) continue;
            Project.Note n = event.note();
            int at = event.at();
            int tick = at / Project.STEP;
            int beat = tick & 3;
            long seed = hash(((long) song.seed << 32)
                ^ (track * 0x9e3779b97f4a7c15L)
                ^ (tick * 0xbf58476d1ce4e5b9L) ^ serial++);
            if (n.degree() == 0) {
                // Authored microtiming is exact. Do not humanise it twice.
                score.add(new Event(at * NUM, track, n.pitch(),
                    min(127, n.velocity() + (n.accent() ? 12 : 0)),
                    event.length(), at, seed, false, n.slide()));
                continue;
            }

            double pocket = switch (l.type) {

                // Kick anchors the rhythm.

                case 0 -> 0;

                // Clap sits slightly behind the beat.

                case 1 -> .004 + .004 * random(seed);

                // Hats have independent groove.

                case 2, 3 -> beat == 2

                ? .001 + .003 * random(seed)

                : .002 + .006 * random(seed);

                // Bass remains closely locked to the kick.

                case 4 -> .001 + .002 * random(seed);

                // Slightly imperfect melodic articulation.

                default -> .001 + .004 * random(seed);
            };

            double accent = switch (l.type) {

                case 0 -> 1;

                case 2, 3 -> beat == 2

                ? 1.06

                : beat % 2 == 1

                ? .85

                : .94;

                default -> beat == 0

                ? 1.02

                : beat % 2 == 1

                ? .96

                : 1;
            };

            double variation =

            (random(seed + 19) - .5)

            * (
                l.type == 0

                ? 2

                : l.type <= 3

                ? 10

                : 7
            );

            int vel = (int) clamp(

                round(
                n.velocity() * accent
                + variation
                ),

                1,

                127
            );

            // Retain fractional swing for the audio path, even between PPQ pulses.
            double swing = Project.swingOffset(at, project.swing);
            long time = at * NUM + round(swing * NUM + pocket * R * denominator);
            if (time >= project.length * NUM) time = at * NUM;
            score.add(new Event(time, track, Song.midiFor(song, track, n.degree()),
                vel, event.length(), at, seed, true, false));
        }
        score.sort(Comparator.comparingLong(Event::time)
            .thenComparingInt(e -> tracks[e.track].lane.type == 3 ? 0 : 1));
    }

    private long sample(long time) {
        return origin + Math.floorDiv(time + phase + denominator / 2, denominator);
    }

    // A window is only a UI progress marker. Each onset and end has its own
    // absolute position, independent of buffer size and the preceding note.
    int window(int startPPQ) {
        long rate = (long) song.bpm * Project.PPQ;
        if (rate != denominator) {
            remainder = round(remainder * (double) rate / denominator);
            denominator = rate;
            compile();
        }
        if (frame == 0 && startPPQ != 0) {
            long start = startPPQ * NUM;
            remainder = (start + denominator / 2) % denominator - denominator / 2;
        }
        if (frame > 0 && startPPQ <= windowStart) {
            audioHistory.clear();
            audioRetired.clear();
            backingWindow = -1;
            pendingBackingEdit = false;
        }
        windowStart = startPPQ;
        phase = remainder;
        origin = frame;
        windowUnits = min(Project.STEP, song.lengthPPQ - windowStart) * NUM;
        windowEnd = sample(windowUnits);
        remainder = windowUnits + phase - (windowEnd - frame) * denominator;
        locate();
        locateBacking(pendingBackingEdit);
        pendingBackingEdit = false;
        return (int) (windowEnd - frame);
    }

    private void locate() {
        int lo = 0, hi = score.size();
        long start = windowStart * NUM;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (score.get(mid).time < start) lo = mid + 1;
            else hi = mid;
        }
        cursor = lo;
        advance();
    }

    private void advance() {
        nextFrame = Long.MAX_VALUE;
        if (cursor < score.size()) {
            long offset = score.get(cursor).time - windowStart * NUM;
            if (offset < windowUnits) nextFrame = min(windowEnd - 1, sample(offset));
        }
    }

    // =====================================================
    // INSTRUMENT VOICE ALLOCATION
    // =====================================================

    private static boolean monophonic(Song.Lane l) {

        return l.type >= 4

        && l.soundEngine != Song.ENGINE_PAD

        && l.soundEngine != Song.ENGINE_STAB

        && l.soundEngine != Song.ENGINE_ORGAN

        && l.soundEngine != Song.ENGINE_SWEEP;
    }

    private int voiceCount() {

        int n = 0;

        for (Track t : tracks) {

            n += t.voices.size();
        }

        for (Track t : retired) {

            n += t.voices.size();
        }

        return n;
    }

    private boolean makeRoom(Track t) {
        int active = voiceCount();
        if (t.voices.size() >= MAX_PER_TRACK + 4 || active >= MAX_VOICES + 16)
        return false;

        if (t.voices.size() >= MAX_PER_TRACK) {

            for (Voice v : t.voices) {
                if (v.fade < 0) {
                    v.choke(R / 200);
                    break;
                }
            }
        }

        if (active >= MAX_VOICES) {

            Voice choice = null;

            for (Track a : tracks) {

                for (Voice v : a.voices) {

                    if (v.fade >= 0) {

                        continue;
                    }

                    if (choice == null

                        || abs(v.l) + abs(v.r)

                        < abs(choice.l) + abs(choice.r)) {

                        choice = v;
                    }
                }
            }

            if (choice != null) {

                choice.choke(R / 200);
            }
        }

        return true;
    }

    // =====================================================
    // NOTE EVENTS AND VOICE CROSSFADE
    // =====================================================

    private void fire(Track t, Event e) {
        long end = sample(e.time - windowStart * NUM + e.duration * NUM);
        int hold = (int) max(1L, end - frame);

        Song.Lane l = t.lane;

        if (l.mute || l.gain == 0) {

            return;
        }

        // Closed hats naturally choke open hats.

        if (l.type == 2) {

            for (Track a : tracks) {

                if (a.lane.type == 3) {

                    for (Voice v : a.voices) {

                        v.choke(R / 100);
                    }
                }
            }
        }

        // Keep legacy kick choking while allowing explicit PPQ layers.

        if (l.type == 0 && e.grid) {

            for (Voice v : t.voices) {

                v.choke(R / 120);
            }
        }

        // =============================================
        // IMPORTED SAMPLES
        // =============================================

        if (!l.sample.isEmpty()) {

            Audio.Clip clip = samples.get(l.sample);

            if (clip == null) {

                return;
            }

            if (!makeRoom(t)) return;

            Sample voice = new Sample(clip, l, e.midi, e.velocity, hold);
            if (!e.grid && !voice.pitched) voice.oneShotGate = hold;
            t.voices.add(voice);

            return;
        }

        // =============================================
        // DRUM MACHINE
        // =============================================

        if (l.soundEngine == Song.ENGINE_DRUM) {

            if (!makeRoom(t)) return;

            Drum voice = new Drum(song, l, e.midi, e.velocity, e.seed);
            if (!e.grid) voice.oneShotGate = hold;
            t.voices.add(voice);

            return;
        }

        // =============================================
        // LEGATO AND SMOOTH RETRIGGERING
        // =============================================

        boolean mono = e.grid && monophonic(l);
        boolean connected = t.mono != null && t.mono.fade < 0 && t.mono.amp.stage < 2
        && t.lastStart < frame && t.gateEnd >= frame
        && (e.slide || (mono && t.gridVoice && t.gridEnd > sample((e.at - windowStart) * NUM)));

        if (connected) {

            // True overlapping notes retain their oscillator,
            // filter and envelope state.

            t.mono.note(
                l,
                e.midi,
                e.velocity,
                hold,
                true
            );
        } else {

            // Disconnected notes crossfade rather than
            // abruptly retuning an already sounding voice.

            if (mono && t.gridVoice && t.mono != null) {

                t.mono.choke(R * 9 / 1000);
            }

            if (!makeRoom(t)) return;

            Synth s = new Synth(

                l,

                e.midi,

                e.velocity,

                hold,

                frame,

                e.seed
            );

            t.voices.add(s);

            t.mono = s;
        }

        t.gridVoice = e.grid;
        t.lastStart = frame;
        t.gateEnd = end;
        t.gridEnd = sample((e.at - windowStart + e.duration) * NUM);
    }

    // =====================================================
    // MIXING DESK BUSES
    // =====================================================

    private double kickL;
    private double kickR;

    private double bassL;
    private double bassR;

    private double musicL;
    private double musicR;

    private double drumsL;
    private double drumsR;

    private double echoL;
    private double echoR;

    private double roomL;
    private double roomR;

    private double chorusL;
    private double chorusR;

    // =====================================================
    // ANALOG-STYLE CHANNEL STRIP
    // =====================================================

    private void renderTrack(Track t) {

        double a = 0;
        double b = 0;

        for (int i = t.voices.size() - 1; i >= 0; i--) {

            Voice v = t.voices.get(i);

            if (!v.render()) {

                t.voices.remove(i);

                if (v == t.mono) {

                    t.mono = null;
                }
            } else {

                a += v.l;

                b += v.r;
            }
        }

        Song.Lane l = t.lane;

        // Smooth fader and pan changes.

        t.gainL += SMOOTH * (t.targetL - t.gainL);

        t.gainR += SMOOTH * (t.targetR - t.gainR);

        a *= t.gainL;

        b *= t.gainR;

        // Remove unwanted DC.

        t.dcL += DC * (a - t.dcL);

        t.dcR += DC * (b - t.dcR);

        a -= t.dcL;

        b -= t.dcR;

        // Preserve the body of kicks and basses while
        // reducing unnecessary low frequencies elsewhere.

        double hp =

        l.type < 1 || l.type == 4

        ? .0008

        : l.type >= 2 && l.type <= 3

        ? .036

        : .009;

        t.lowL += hp * (a - t.lowL);

        t.lowR += hp * (b - t.lowR);

        a -= t.lowL;

        b -= t.lowR;

        // Older synthesizers and mixing desks do not
        // retain the same pristine upper-frequency response
        // as modern digital instruments.

        // Imported samples bypass this additional
        // synthesizer-specific bandwidth coloration.

        if (l.sample.isEmpty()) {

            double tone =

            l.type == 0

            ? .67

            : l.type <= 3

            ? .64

            : .78;

            t.toneL += tone * (a - t.toneL);

            t.toneR += tone * (b - t.toneR);

            a = .30 * a + .70 * t.toneL;

            b = .30 * b + .70 * t.toneR;
        }

        // Gentle channel saturation gives each instrument
        // weight without forcing it into hard clipping.

        double colour =

        l.type == 0

        ? .45

        : l.type == 4

        ? .35

        : .23;

        a = desk(a, colour);

        b = desk(b, colour);

        // =============================================
        // BUS ROUTING
        // =============================================

        if (l.type == 0) {

            kickL += a;

            kickR += b;
        } else if (l.type == 4) {

            bassL += a;

            bassR += b;
        } else if (l.type < 4) {

            drumsL += a;

            drumsR += b;

            double send =

            l.type == 1

            ? .46

            : .07;

            roomL += send * a;

            roomR += send * b;
        } else {

            musicL += a;

            musicR += b;

            double d =

            l.soundEngine == Song.ENGINE_ACID

            ? .48

            : .36;

            double r =

            l.soundEngine == Song.ENGINE_PAD

            ? .72

            : .40;

            double c =

            l.soundEngine == Song.ENGINE_ACID

            ? .035

            : .16;

            echoL += a * d;

            echoR += b * d;

            roomL += a * r;

            roomR += b * r;

            chorusL += a * c;

            chorusR += b * c;
        }
    }

    // =====================================================
    // REALTIME MASTER MIX
    // =====================================================

    void mix(
        int frames,
        byte[] out,
        int bits,
        int tail
    ) {

        double peak = 0;

        double sum = 0;

        double minGain = 1;

        int at = 0;

        for (int i = 0; i < frames; i++, frame++) {

            kickL = kickR = 0;

            bassL = bassR = 0;

            musicL = musicR = 0;

            drumsL = drumsR = 0;

            echoL = echoR = 0;

            roomL = roomR = 0;

            chorusL = chorusR = 0;

            // =========================================
            // SAMPLE-ACCURATE NOTE EVENTS
            // =========================================

            while (nextFrame <= frame) {
                Event e = score.get(cursor++);
                fire(tracks[e.track], e);
                advance();
            }

            // =========================================
            // CONTINUOUS INSTRUMENT RENDERING
            // =========================================

            for (Track t : tracks) {

                renderTrack(t);
            }

            for (int q = retired.size() - 1; q >= 0; q--) {

                Track t = retired.get(q);

                renderTrack(t);

                if (t.voices.isEmpty()) {

                    retired.remove(q);
                }
            }

            // =========================================
            // MASTER CONTROL SMOOTHING
            // =========================================

            master += SMOOTH * (

                song.masterGain / 100.0 - master
            );

            width += SMOOTH * (

                song.width / 100.0 - width
            );

            delay += SMOOTH * (

                song.delay / 100.0 - delay
            );

            reverb += SMOOTH * (

                song.reverb / 100.0 - reverb
            );

            // =========================================
            // NATURAL KICK AND BASS INTERACTION
            // =========================================

            kickEnv = max(

                max(abs(kickL), abs(kickR)),

                kickEnv * .99978
            );

            // No exaggerated modern EDM pumping.

            double duck = 1 / (1 + .34 * kickEnv);

            // =========================================
            // SHARED VINTAGE EFFECTS
            // =========================================

            space.process(

                chorusL,
                chorusR,

                echoL,
                echoR,

                roomL,
                roomR,

                song.bpm
            );

            double a =

            kickL

            + bassL * duck

            + drumsL

            + musicL

            + space.cl

            + delay * space.dl

            + reverb * space.rl;

            double b =

            kickR

            + bassR * duck

            + drumsR

            + musicR

            + space.cr

            + delay * space.dr

            + reverb * space.rr;

            // =========================================
            // CLASSIC STEREO MIXING
            // =========================================

            lowL += .017 * (a - lowL);

            lowR += .017 * (b - lowR);

            double mid = (a + b) * .5;

            double side = (

                (a - lowL)

                - (b - lowR)

            ) * .5 * width;

            // Slightly more focused stereo image,
            // followed by mix-bus coloration.

            a = desk(
                (mid + side * .88) * .82,
                .48
            );

            b = desk(
                (mid - side * .88) * .82,
                .48
            );

            // =========================================
            // STEREO-LINKED MIX BUS COMPRESSION
            // =========================================

            // Dry stereo backing bypasses instrument synthesis, swing and vintage sends.
            // The existing master compressor, gain, peak protection and export still apply.
            if (tail < 0) {
                for (int q = 0; q < audioWindow.size(); q++) {
                    AudioPlay clip = audioWindow.get(q);
                    clip.left += SMOOTH * (clip.targetL - clip.left);
                    clip.right += SMOOTH * (clip.targetR - clip.right);
                    clip.reader.read(frame - clip.start);
                    double left = clip.reader.left * clip.left, right = clip.reader.right * clip.right;
                    if (clip.previous != null) {
                        long elapsed = frame - clip.change;
                        if (elapsed >= WARP_FADE) clip.previous = null;
                        else {
                            double w = .5 - .5 * cos(PI * elapsed / WARP_FADE);
                            AudioPlay old = clip.previous;
                            old.reader.read(frame - old.start);
                            left = old.reader.left * old.left * (1 - w) + left * w;
                            right = old.reader.right * old.right * (1 - w) + right * w;
                        }
                    }
                    a += left;
                    b += right;
                }
                for (int q = audioRetired.size() - 1; q >= 0; q--) {
                    AudioPlay old = audioRetired.get(q);
                    long elapsed = frame - old.change;
                    if (elapsed >= WARP_FADE || frame >= old.start + old.reader.length) {
                        audioRetired.remove(q);
                        continue;
                    }
                    double w = .5 + .5 * cos(PI * elapsed / WARP_FADE);
                    old.reader.read(frame - old.start);
                    a += old.reader.left * old.left * w;
                    b += old.reader.right * old.right * w;
                }
            }
            double p = max(abs(a), abs(b));

            double target = p > .68

            ? pow(.68 / p, .34)

            : 1;

            comp += (

                target < comp

                ? .0013

                : .00018

            ) * (target - comp);

            a *= comp * master;

            b *= comp * master;

            // =========================================
            // MASTER DC REMOVAL
            // =========================================

            masterL += .001 * (a - masterL);

            masterR += .001 * (b - masterR);

            a -= masterL;

            b -= masterR;

            // =========================================
            // SOFT PEAK PROTECTION
            // =========================================

            p = max(abs(a), abs(b));

            double safe = p > .75

            ? (

                .75

                + .20 * tanh(
                (p - .75) / .20
                )

            ) / p

            : 1;

            a *= safe;

            b *= safe;

            // =========================================
            // END-OF-RENDER FADE
            // =========================================

            double fade = tail < 0

            ? 1

            : clamp(

                (tail - i - 1) / (R * .025),

                0,

                1
            );

            a *= fade;

            b *= fade;

            // =========================================
            // MASTER METERING
            // =========================================

            peak = max(

                peak,

                max(abs(a), abs(b))
            );

            sum += a * a + b * b;

            minGain = min(

                minGain,

                comp * safe
            );

            // =========================================
            // AUDIO OUTPUT
            // =========================================

            at = pcm(out, at, a, bits);

            at = pcm(out, at, b, bits);
        }

        meter = new Audio.Meter(

            peak,

            sqrt(sum / (2 * frames)),

            -20 * log10(
            max(1e-9, minGain)
            )
        );
    }

    // =====================================================
    // PCM CONVERSION AND DITHER
    // =====================================================

    private int pcm(
        byte[] out,
        int at,
        double v,
        int bits
    ) {

        int scale = bits == 24

        ? 8388608

        : 32768;

        double noise = v == 0

        ? 0

        : random(dither++) - random(dither++);

        int n = (int) round(

            clamp(

            (Double.isFinite(v) ? v : 0)
            * scale + noise,

            -scale,

            scale - 1
            )
        );

        out[at++] = (byte) n;

        out[at++] = (byte) (n >> 8);

        if (bits == 24) {

            out[at++] = (byte) (n >> 16);
        }

        return at;
    }

    // =====================================================
    // EFFECT AND INSTRUMENT TAILS
    // =====================================================

    int tail() {

        int n = 0;

        for (Track t : tracks) {

            for (Voice v : t.voices) {

                n = max(n, v.tail());
            }
        }

        for (Track t : retired) {

            for (Voice v : t.voices) {

                n = max(n, v.tail());
            }
        }

        double fx = max(

            reverb > .0001 ? 3.8 : .25,

            delay > .0001

            ? 11 * 45.0 / song.bpm

            : 0
        );

        return n + (int) ceil(fx * R) + R / 20;
    }

    // =====================================================
    // FRACTIONAL DELAY LINE
    // =====================================================

    private static final class Line {

        final double[] data;

        int at;

        Line(int length) {

            data = new double[length];
        }

        double read(double delay) {

            double q = at - clamp(

                delay,

                1,

                data.length - 1
            );

            if (q < 0) {

                q += data.length;
            }

            int i = (int) q;

            return data[i]

            + (

                data[(i + 1) % data.length]

                - data[i]

            ) * (q - i);
        }

        double oldest() {

            return data[at];
        }

        void write(double x) {

            data[at] = x;

            if (++at == data.length) {

                at = 0;
            }
        }
    }

    // =====================================================
    // ALLPASS DIFFUSION
    // =====================================================

    private static final class Allpass {

        final Line line;

        Allpass(int n) {

            line = new Line(n);
        }

        double run(double x) {

            double z = line.oldest();

            double y = z - .58 * x;

            line.write(x + .58 * y);

            return y;
        }
    }

    // =====================================================
    // SHARED VINTAGE HARDWARE EFFECTS
    // =====================================================

    private static final class Space {

        final Line cL = new Line(2200);

        final Line cR = new Line(2200);

        final Line eL = new Line(R);

        final Line eR = new Line(R);

        final Line preL = new Line(613);

        final Line preR = new Line(727);

        final Allpass aL = new Allpass(227);

        final Allpass aR = new Allpass(283);

        final Allpass bL = new Allpass(89);

        final Allpass bR = new Allpass(113);

        final Line[] room = {

            new Line(1901),

            new Line(2411),

            new Line(3079),

            new Line(3527)
        };

        final double[] damp = new double[4];

        double cl;
        double cr;

        double dl;
        double dr;

        double rl;
        double rr;

        double phase;

        double tap;

        double echoLP1;
        double echoLP2;

        double echoHP1;
        double echoHP2;

        double roomHP1;
        double roomHP2;

        void process(

            double c1,
            double c2,

            double d1,
            double d2,

            double r1,
            double r2,

            int bpm

        ) {

            // =========================================
            // CLASSIC MODULATED CHORUS
            // =========================================

            phase = wrap(phase + .32 / R);

            double a = sin(2 * PI * phase);

            double b = cos(2 * PI * phase);

            cl =

            .48 * cL.read(620 + 120 * a)

            + .18 * cR.read(1050 + 150 * b);

            cr =

            .48 * cR.read(720 + 120 * b)

            + .18 * cL.read(1120 - 150 * a);

            cL.write(c1);

            cR.write(c2);

            // =========================================
            // DARK VINTAGE DELAY
            // =========================================

            tap += .00035 * (

                R * 45.0 / bpm - tap
            );

            echoHP1 += .023 * (d1 - echoHP1);

            echoHP2 += .023 * (d2 - echoHP2);

            // Repeated echoes become progressively darker.

            echoLP1 += .16 * (

                eL.read(tap) - echoLP1
            );

            echoLP2 += .16 * (

                eR.read(tap) - echoLP2
            );

            // Combine same-channel and cross-channel
            // feedback rather than pristine ping-pong echoes.

            eL.write(

                desk(

                d1 - echoHP1

                + .28 * echoLP1

                + .15 * echoLP2,

                .28
                )
            );

            eR.write(

                desk(

                d2 - echoHP2

                + .28 * echoLP2

                + .15 * echoLP1,

                .28
                )
            );

            dl = .70 * echoLP1;

            dr = .70 * echoLP2;

            // =========================================
            // COMPACT VINTAGE ROOM REVERB
            // =========================================

            roomHP1 += .021 * (r1 - roomHP1);

            roomHP2 += .021 * (r2 - roomHP2);

            double x = bL.run(

                aL.run(preL.oldest())
            );

            double y = bR.run(

                aR.run(preR.oldest())
            );

            preL.write(

                r1 - roomHP1 + .10 * echoLP1
            );

            preR.write(

                r2 - roomHP2 + .10 * echoLP2
            );

            for (int i = 0; i < 4; i++) {

                damp[i] += .23 * (

                    room[i].oldest() - damp[i]
                );
            }

            double sum = .5 * (

                damp[0]

                + damp[1]

                + damp[2]

                + damp[3]
            );

            // Reduced feedback keeps the sound closer
            // and less like modern cinematic reverb.

            room[0].write(

                .42 * x

                + .79 * (sum - damp[0])
            );

            room[1].write(

                .42 * y

                + .79 * (sum - damp[1])
            );

            room[2].write(

                .36 * x

                + .79 * (sum - damp[2])
            );

            room[3].write(

                -.36 * y

                + .79 * (sum - damp[3])
            );

            rl = .63 * (

                damp[0]

                + damp[1]

                - damp[2]

                + damp[3]
            );

            rr = .63 * (

                damp[0]

                - damp[1]

                + damp[2]

                + damp[3]
            );
        }
    }
}
