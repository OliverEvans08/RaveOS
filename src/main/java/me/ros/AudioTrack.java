package me.ros;

import java.util.*;
import java.util.function.UnaryOperator;

/** Audio regions use the same 480 PPQ placement as notes. Source offsets and
 * lengths are immutable 44.1 kHz frames. Warp settings never modify the source. */
final class AudioTrack {
    static final int MAX_TRACKS = 16, MAX_REGIONS = 2048;
    String name;
    int gain = 100, pan = 0;
    boolean mute;
    final List<Region> regions = new ArrayList<>();

    enum Mode {
        ORIGINAL("Original"), STRETCH("Stretch"), REPITCH("Repitch");
        private final String label;
        Mode(String label) {
            this.label = label;
        }
        @Override public String toString() {
            return label;
        }
    }

    /** Source frame relative to the trim, and target PPQ relative to clip start.
     * An explicit map includes the end marker; (0,0) is implicit. */
    record Anchor(int source, int tick) {}

    record Region(String asset, int at, int offset, int frames, Mode mode, double sourceBpm,
        int gain, int fadeIn, int fadeOut, double pitch, List<Anchor> anchors) {
        Region(String asset, int at, int offset, int frames) {
            this(asset, at, offset, frames, Mode.ORIGINAL, 0);
        }
        Region(String asset, int at, int offset, int frames, Mode mode, double sourceBpm) {
            this(asset, at, offset, frames, mode, sourceBpm, 100, 2, 2, 0, List.of());
        }
        Region {
            anchors = List.copyOf(anchors);
            if (asset == null || asset.isBlank() || asset.length() > 4096 || at < 0 || at >= Project.MAX
                || offset < 0 || frames < 1 || (long) offset + frames > AudioAsset.MAX_FRAMES
                || mode == null || !Double.isFinite(sourceBpm)
                || (sourceBpm != 0 && (sourceBpm < 20 || sourceBpm > 300))
                || (mode != Mode.ORIGINAL && sourceBpm == 0 && anchors.isEmpty())
                || gain < 0 || gain > 200 || fadeIn < 0 || fadeIn > 30000 || fadeOut < 0 || fadeOut > 30000
                || !Double.isFinite(pitch) || pitch < -12 || pitch > 12
                || (mode != Mode.STRETCH && (pitch != 0 || !anchors.isEmpty()))
                || anchors.size() > 128)
            throw new IllegalArgumentException("Invalid audio region settings");
            int previousSource = 0, previousTick = 0;
            for (Anchor a : anchors) {
                if (a.source <= previousSource || a.source > frames || a.tick <= previousTick
                    || (long) at + a.tick > Project.MAX)
                throw new IllegalArgumentException("Warp markers must increase in both source time and target PPQ");
                // Avoid effectively zero-length grains or unbounded stretch ratios.
                double segmentBpm = (a.tick - previousTick) * 60.0 * Audio.RATE
                / ((a.source - previousSource) * (double) Project.PPQ);
                if (segmentBpm < 20 || segmentBpm > 300)
                throw new IllegalArgumentException("Each warp segment must represent 20–300 source BPM");
                previousSource = a.source;
                previousTick = a.tick;
            }
            if (!anchors.isEmpty() && previousSource != frames)
            throw new IllegalArgumentException("Last warp marker must be the exact source end");
        }
        Region move(int tick) {
            return new Region(asset, tick, offset, frames, mode, sourceBpm, gain, fadeIn, fadeOut, pitch, anchors);
        }
        Region asset(String path) {
            return new Region(path, at, offset, frames, mode, sourceBpm, gain, fadeIn, fadeOut, pitch, anchors);
        }
        Region range(int tick, int from, int length) {
            if (from == offset && length == frames) return move(tick);
            if (!anchors.isEmpty()) throw new IllegalArgumentException("Clear custom warp markers before changing the trim");
            return new Region(asset, tick, from, length, mode, sourceBpm, gain, fadeIn, fadeOut, pitch, anchors);
        }
        Region warp(Mode next, double tempo) {
            return new Region(asset, at, offset, frames, next, tempo, gain, fadeIn, fadeOut,
                next == Mode.STRETCH ? pitch : 0, next == Mode.STRETCH ? anchors : List.of());
        }
        Region mix(int gain, int fadeIn, int fadeOut, double pitch) {
            return new Region(asset, at, offset, frames, mode, sourceBpm, gain, fadeIn, fadeOut, pitch, anchors);
        }
        Region map(List<Anchor> markers) {
            return new Region(asset, at, offset, frames, Mode.STRETCH, sourceBpm, gain, fadeIn, fadeOut, pitch, markers);
        }
        double speed(int bpm) {
            if (!anchors.isEmpty()) return frames / (double) playbackFrames(bpm);
            return mode == Mode.ORIGINAL ? 1.0 : bpm / sourceBpm;
        }
        private long outputAt(int tick, int bpm) {
            return AudioTrack.frames(at + (long) tick, bpm) - AudioTrack.frames(at, bpm);
        }
        long playbackFrames(int bpm) {
            if (!anchors.isEmpty()) return outputAt(anchors.get(anchors.size() - 1).tick, bpm);
            return Math.max(1, Math.round(frames / speed(bpm)));
        }
        double sourcePosition(double output, int bpm) {
            if (output <= 0) return 0;
            if (output >= playbackFrames(bpm)) return frames;
            if (anchors.isEmpty()) return Math.min(frames, output * speed(bpm));
            long lastOutput = 0;
            int lastSource = 0;
            for (Anchor a : anchors) {
                long end = outputAt(a.tick, bpm);
                if (output <= end) return lastSource + (output - lastOutput) * (a.source - lastSource) / (end - lastOutput);
                lastOutput = end;
                lastSource = a.source;
            }
            return frames;
        }
        double outputPosition(double source, int bpm) {
            if (source <= 0) return 0;
            if (source >= frames) return playbackFrames(bpm);
            if (anchors.isEmpty()) return Math.min(playbackFrames(bpm), source / speed(bpm));
            long lastOutput = 0;
            int lastSource = 0;
            for (Anchor a : anchors) {
                long end = outputAt(a.tick, bpm);
                if (source <= a.source) return lastOutput + (source - lastSource) * (end - lastOutput) / (a.source - lastSource);
                lastOutput = end;
                lastSource = a.source;
            }
            return playbackFrames(bpm);
        }
        int sourceFrames(long outputFrames, int bpm) {
            return (int) Math.round(sourcePosition(outputFrames, bpm));
        }
        double end(int bpm) {
            return anchors.isEmpty() ? at + ticks(playbackFrames(bpm), bpm) : at + anchors.get(anchors.size() - 1).tick;
        }
        List<Region> split(int cursor, int bpm) {
            long output = AudioTrack.frames(cursor, bpm) - AudioTrack.frames(at, bpm);
            int n = sourceFrames(output, bpm);
            if (output <= 0 || output >= playbackFrames(bpm) || n <= 0 || n >= frames)
            throw new IllegalArgumentException("Place the edit cursor inside the selected clip");
            List<Anchor> left = new ArrayList<>(), right = new ArrayList<>();
            int cut = cursor - at;
            if (!anchors.isEmpty()) {
                for (Anchor a : anchors) {
                    if (a.tick < cut) left.add(a);
                    if (a.tick > cut) right.add(new Anchor(a.source - n, a.tick - cut));
                }
                left.add(new Anchor(n, cut));
            }
            return List.of(new Region(asset, at, offset, n, mode, sourceBpm, gain, fadeIn, 2, pitch, left),
                new Region(asset, cursor, offset + n, frames - n, mode, sourceBpm, gain, 2, fadeOut, pitch, right));
        }
        boolean sameRange(Region other) {
            return asset.equals(other.asset) && at == other.at && offset == other.offset && frames == other.frames;
        }
    }
    AudioTrack(String name) {
        this.name = name;
    }
    AudioTrack copy() {
        AudioTrack t = new AudioTrack(name);
        t.gain = gain;
        t.pan = pan;
        t.mute = mute;
        t.regions.addAll(regions);
        return t;
    }
    static double ticks(long frames, int bpm) {
        return frames * (double) bpm * Project.PPQ / (60.0 * Audio.RATE);
    }
    static long frames(double ticks, int bpm) {
        return Math.round(ticks * 60.0 * Audio.RATE / (bpm * (double) Project.PPQ));
    }
    /** Smallest PPQ endpoint whose rounded frame boundary includes the complete clip. */
    static int requiredEnd(Region region, int bpm) {
        if (!region.anchors().isEmpty()) return region.at() + region.anchors().get(region.anchors().size() - 1).tick();
        long endFrame = frames(region.at(), bpm) + region.playbackFrames(bpm);
        if (endFrame > frames(Project.MAX, bpm))
        throw new IllegalArgumentException("Audio clip exceeds the 256-bar project limit at this BPM. Lower the BPM, move the clip earlier or trim it.");
        int lo = region.at() + 1, hi = Project.MAX;
        while (lo < hi) {
            int mid = lo + (hi - lo) / 2;
            if (frames(mid, bpm) >= endFrame) hi = mid;
            else lo = mid + 1;
        }
        return lo;
    }
    static int requiredLength(List<AudioTrack> tracks, int bpm) {
        int end = 0;
        for (AudioTrack track : tracks)
        for (Region region : track.regions) end = Math.max(end, requiredEnd(region, bpm));
        return end;
    }
    static int wholeSteps(int pulses) {
        return (pulses + Project.STEP - 1) / Project.STEP;
    }
    static void validate(List<AudioTrack> tracks) {
        if (tracks.size() > MAX_TRACKS) throw new IllegalArgumentException("Too many audio tracks");
        int count = 0;
        for (AudioTrack t : tracks) {
            if (t.name == null || t.name.isBlank() || t.name.length() > 80 || t.name.codePoints().anyMatch(Character::isISOControl)
                || t.gain < 0 || t.gain > 100 || t.pan < -100 || t.pan > 100)
            throw new IllegalArgumentException("Invalid audio track settings");
            count += t.regions.size();
            if (count > MAX_REGIONS) throw new IllegalArgumentException("Too many audio regions");
            for (Region r : t.regions) Objects.requireNonNull(r);
        }
    }
    static void copyInto(List<AudioTrack> from, List<AudioTrack> to, UnaryOperator<String> path) {
        to.clear();
        for (AudioTrack t : from) {
            AudioTrack copy = t.copy();
            copy.regions.replaceAll(r -> r.asset(path.apply(r.asset())));
            to.add(copy);
        }
    }
    static void write(Properties p, List<AudioTrack> tracks) {
        p.setProperty("audio.count", Integer.toString(tracks.size()));
        for (int i = 0; i < tracks.size(); i++) {
            AudioTrack t = tracks.get(i);
            String k = "audio." + i + ".";
            p.setProperty(k + "name", t.name);
            p.setProperty(k + "gain", "" + t.gain);
            p.setProperty(k + "pan", "" + t.pan);
            p.setProperty(k + "mute", "" + t.mute);
            p.setProperty(k + "count", "" + t.regions.size());
            for (int j = 0; j < t.regions.size(); j++) {
                Region r = t.regions.get(j);
                String q = k + j + ".";
                p.setProperty(q + "asset", r.asset());
                p.setProperty(q + "range", r.at() + "," + r.offset() + "," + r.frames());
                p.setProperty(q + "mode", r.mode().name());
                p.setProperty(q + "sourceBpm", Double.toString(r.sourceBpm()));
                p.setProperty(q + "mix", r.gain() + "," + r.fadeIn() + "," + r.fadeOut() + "," + r.pitch());
                if (!r.anchors().isEmpty()) {
                    StringJoiner map = new StringJoiner(";");
                    for (Anchor a : r.anchors()) map.add(a.source() + "," + a.tick());
                    p.setProperty(q + "warpMap", map.toString());
                } else p.remove(q + "warpMap");
            }
        }
    }
    static void read(Properties p, List<AudioTrack> tracks) {
        int n = Integer.parseInt(p.getProperty("audio.count", "0"));
        if (n < 0 || n > MAX_TRACKS) throw new IllegalArgumentException("Invalid audio track count");
        int total = 0;
        for (int i = 0; i < n; i++) {
            String k = "audio." + i + ".";
            AudioTrack t = new AudioTrack(p.getProperty(k + "name"));
            t.gain = Integer.parseInt(p.getProperty(k + "gain"));
            t.pan = Integer.parseInt(p.getProperty(k + "pan"));
            String mute = p.getProperty(k + "mute");
            if (!"true".equals(mute) && !"false".equals(mute)) throw new IllegalArgumentException("Invalid audio mute");
            t.mute = Boolean.parseBoolean(mute);
            int count = Integer.parseInt(p.getProperty(k + "count"));
            if (count < 0 || count > MAX_REGIONS - total) throw new IllegalArgumentException("Invalid audio region count");
            total += count;
            for (int j = 0; j < count; j++) {
                String q = k + j + ".";
                String[] f = p.getProperty(q + "range", "").split(",", -1);
                if (f.length != 3) throw new IllegalArgumentException("Invalid audio region range");
                String[] mix = p.getProperty(q + "mix", "100,2,2,0").split(",", -1);
                if (mix.length != 4) throw new IllegalArgumentException("Invalid clip mix settings");
                List<Anchor> anchors = new ArrayList<>();
                String map = p.getProperty(q + "warpMap", "");
                if (!map.isEmpty()) {
                    if (map.length() > 4096) throw new IllegalArgumentException("Invalid warp map");
                    for (String entry : map.split(";", -1)) {
                        String[] pair = entry.split(",", -1);
                        if (pair.length != 2) throw new IllegalArgumentException("Invalid warp marker");
                        anchors.add(new Anchor(Integer.parseInt(pair[0]), Integer.parseInt(pair[1])));
                    }
                }
                t.regions.add(new Region(p.getProperty(q + "asset"), Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]),
                    Mode.valueOf(p.getProperty(q + "mode", "ORIGINAL")),
                    Double.parseDouble(p.getProperty(q + "sourceBpm", "0")), Integer.parseInt(mix[0]),
                    Integer.parseInt(mix[1]), Integer.parseInt(mix[2]), Double.parseDouble(mix[3]), anchors));
            }
            tracks.add(t);
        }
        validate(tracks);
    }
}
