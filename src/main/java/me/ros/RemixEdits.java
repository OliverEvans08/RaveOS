package me.ros;

import java.util.List;

/** Non-destructive remix operations, expressed entirely in the existing PPQ model. */
final class RemixEdits {
    private RemixEdits() {}

    static String position(int ppq) {
        return (ppq / Project.BAR + 1) + "." + (ppq % Project.BAR / Project.PPQ + 1)
        + "." + (ppq % Project.PPQ / Project.STEP + 1)
        + (ppq % Project.STEP == 0 ? "" : "+" + ppq % Project.STEP);
    }

    static int parsePosition(String text) {
        String[] pair = text.strip().split("\\+", -1);
        String[] part = pair[0].split("\\.", -1);
        if (pair.length > 2 || part.length != 3) throw new IllegalArgumentException("Use bar.beat.step, e.g. 2.1.1");
        int bar = Integer.parseInt(part[0]), beat = Integer.parseInt(part[1]), step = Integer.parseInt(part[2]);
        int fine = pair.length == 2 ? Integer.parseInt(pair[1]) : 0;
        if (bar < 1 || bar > Project.MAX / Project.BAR || beat < 1 || beat > 4 || step < 1 || step > 4 || fine < 0 || fine >= Project.STEP)
        throw new IllegalArgumentException("Position is outside the musical grid");
        return (bar-1)*Project.BAR + (beat-1)*Project.PPQ + (step-1)*Project.STEP + fine;
    }

    /** Inward edge trim; preserves custom warp maps via Region.split. */
    static AudioTrack.Region trim(AudioTrack.Region r, int cursor, int bpm, boolean left) {
        List<AudioTrack.Region> halves = r.split(cursor, bpm);
        AudioTrack.Region kept = halves.get(left ? 1 : 0);
        return kept.mix(r.gain(), r.fadeIn(), r.fadeOut(), r.pitch());
    }

    /** Map the whole selected source range to exactly the requested musical length. */
    static AudioTrack.Region fit(AudioTrack.Region r, int beats) {
        if (beats < 1 || beats > Project.MAX / Project.PPQ)
        throw new IllegalArgumentException("Choose a positive length in beats within the project.");
        int pulses = beats * Project.PPQ;
        double tempo = pulses * 60.0 * Audio.RATE / (r.frames() * (double) Project.PPQ);
        if (tempo < 20 || tempo > 300)
        throw new IllegalArgumentException("That length requires a source tempo outside 20–300 BPM. Choose another length.");
        return r.warp(AudioTrack.Mode.STRETCH, tempo).map(List.of(new AudioTrack.Anchor(r.frames(), pulses)));
    }

    /** The detector provides phase, not a musical downbeat. Never silently align it. */
    static int suggestedBeat(AudioTrack.Region r, TempoDetector.Result result) {
        if (!result.found() || !Double.isFinite(result.phaseSeconds()) || result.phaseStrength() < .20
            || r.sourceBpm() == 0 || Math.abs(r.sourceBpm() - result.bpm()) >= .15) return -1;
        double period = 60 / result.bpm(), start = r.offset() / (double) Audio.RATE;
        double first = result.phaseSeconds() + Math.ceil((start - result.phaseSeconds()) / period) * period;
        long frame = Math.round(Math.max(0, first - start) * Audio.RATE);
        return frame < r.frames() ? (int) frame : -1;
    }
}
