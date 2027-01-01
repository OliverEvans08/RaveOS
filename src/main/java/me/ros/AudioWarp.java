package me.ros;

import java.util.LinkedHashMap;
import java.util.Map;
import static java.lang.Math.*;

/** Stereo WSOLA with bounded deterministic seek history, optional independent
 * pitch, and band-limited resampling. All times are relative output frames. */
final class AudioWarp {
    private static final int HOP = 1024, SEARCH = 512, RESET = 16;
    private static final int TAPS = 48, PHASES = 256;
    private static final double[] FADE = new double[HOP];
    // Quantised, conservative cutoff; share immutable tables among readers.
    private static final Map<Integer, float[][]> FILTERS = new LinkedHashMap<>(16, .75f, true);
    static {
        for (int i = 0; i < HOP; i++) FADE[i] = .5 - .5 * cos(PI * i / HOP);
    }

    final AudioAsset asset;
    final AudioTrack.Region region;
    final long length;
    final double speed;
    final int bpm;
    private final boolean stretch, direct;
    private final double pitchRatio;
    private final int hop, search, stride;
    private final float[][] filter;
    private final double[] refL, refR;
    private long grain = -1;
    private int previous, current;
    private double sampleL, sampleR;
    double left, right;

    AudioWarp(AudioAsset asset, AudioTrack.Region region, int bpm) {
        this.asset = asset;
        this.region = region;
        this.bpm = bpm;
        speed = region.speed(bpm);
        length = region.playbackFrames(bpm);
        pitchRatio = pow(2, region.pitch() / 12);
        direct = abs(speed - 1) < 1e-12 && region.pitch() == 0 && region.anchors().isEmpty();
        stretch = !direct && region.mode() == AudioTrack.Mode.STRETCH;
        filter = direct || stretch && pitchRatio == 1 ? null : filter(stretch ? pitchRatio : speed);
        int usable = (int) min(HOP, min(region.frames() / max(1, pitchRatio), length) / 4);
        hop = max(8, Integer.highestOneBit(max(1, usable)));
        search = min(SEARCH, max(4, (int) round(hop * pitchRatio / 2)));
        stride = max(1, hop / 128);
        refL = stretch ? new double[(hop + stride - 1) / stride] : null;
        refR = stretch ? new double[refL.length] : null;
    }

    private float l(int p) {
        return p < 0 || p >= region.frames() ? 0 : asset.left(region.offset() + p);
    }
    private float r(int p) {
        return p < 0 || p >= region.frames() ? 0 : asset.right(region.offset() + p);
    }
    private boolean valid(double p) {
        return p >= 0 && p < region.frames();
    }

    /** Edge extension is used only for interpolation taps, never to extend audio. */
    private void sample(double p) {
        sampleL = sampleR = 0;
        if (!valid(p)) return;
        if (filter == null) {
            int i = (int) p;
            sampleL = l(i);
            sampleR = r(i);
            return;
        }
        int base = (int) floor(p), phase = (int) round((p - base) * PHASES);
        float[] weights = filter[phase];
        int from = base - TAPS / 2 + 1;
        for (int j = 0; j < TAPS; j++) {
            int i = max(0, min(region.frames() - 1, from + j));
            sampleL += l(i) * weights[j];
            sampleR += r(i) * weights[j];
        }
    }

    void read(long output) {
        left = right = 0;
        if (output < 0 || output >= length) return;
        if (direct) {
            left = l((int) output);
            right = r((int) output);
        } else if (stretch) {
            long g = output / hop;
            int i = (int) (output % hop);
            if (g != grain) position(g);
            double p = current + i * pitchRatio;
            if (g == 0) {
                sample(p);
                left = sampleL;
                right = sampleR;
            } else {
                double q = previous + (hop + i) * pitchRatio;
                double w = FADE[i * (HOP / hop)];
                // Near trims, avoid fading into a nonexistent grain.
                if (!valid(q)) w = 1;
                if (!valid(p)) w = 0;
                sample(q);
                left = sampleL * (1 - w);
                right = sampleR * (1 - w);
                sample(p);
                left += sampleL * w;
                right += sampleR * w;
            }
        } else {
            sample(output * speed);
            left = sampleL;
            right = sampleR;
        }
        // Preserve the old 2 ms safety fade; longer user fades are in output time.
        double fi = max(88, region.fadeIn() * (Audio.RATE / 1000.0));
        double fo = max(88, region.fadeOut() * (Audio.RATE / 1000.0));
        double edge = min(1, min(output / fi, (length - 1 - output) / fo));
        // Linear default is backward compatible; longer fades use a smooth curve.
        if (region.fadeIn() > 2 && output < fi || region.fadeOut() > 2 && length - 1 - output < fo)
        edge = .5 - .5 * cos(PI * edge);
        edge *= region.gain() / 100.0;
        left *= edge;
        right *= edge;
    }

    private int lastStart(long g) {
        long remain = max(1, length - g * hop);
        return max(0, region.frames() - (int) ceil(min(hop, remain) * pitchRatio));
    }
    private int nominal(long g) {
        return (int) max(0, min(lastStart(g), round(region.sourcePosition(g * hop, bpm))));
    }

    private void position(long target) {
        if (target == grain + 1 && grain >= 0) {
            advance(target);
            return;
        }
        // Restart from the same deterministic anchor as a continuous traversal.
        // For an anchor grain, reconstruct the previous block for its crossfade.
        long first = target == 0 ? 0 : ((target - 1) / RESET) * RESET;
        grain = first;
        current = nominal(first);
        previous = current;
        for (long g = first + 1; g <= target; g++) advance(g);
    }

    private void advance(long g) {
        previous = current;
        int expected = nominal(g), last = lastStart(g);
        // Periodic deterministic anchors bound both drift and seek work.
        if (g % RESET == 0) {
            current = expected;
            grain = g;
            return;
        }
        double ref = previous + hop * pitchRatio;
        int count = 0;
        double energy = 0;
        for (int i = 0; i < hop; i += stride) {
            double p = ref + i * pitchRatio;
            if (!valid(p)) break;
            double a = linear(p, true), b = linear(p, false);
            refL[count] = a;
            refR[count++] = b;
            energy += a*a + b*b;
        }
        int best = expected;
        if (count >= min(16, refL.length / 2) && energy > 1e-8) {
            // A strong new attack should stay near its timing anchor, rather
            // than being pulled toward a louder but unrelated earlier waveform.
            boolean attack = transientAt(expected);
            int radius = attack ? max(2, search / 4) : search;
            int lo = max(0, expected - radius), hi = min(last, expected + radius);
            double penalty = attack ? .12 : .025;
            double score = similarity(best, count, energy, expected, penalty);
            for (int p = lo; p <= hi; p += 12) {
                double s = similarity(p, count, energy, expected, penalty);
                if (s > score) {
                    score = s;
                    best = p;
                }
            }
            int a = max(lo, best - 12), b = min(hi, best + 12);
            for (int p = a; p <= b; p += 2) {
                double s = similarity(p, count, energy, expected, penalty);
                if (s > score) {
                    score = s;
                    best = p;
                }
            }
            a = max(lo, best - 2);
            b = min(hi, best + 2);
            for (int p = a; p <= b; p++) {
                double s = similarity(p, count, energy, expected, penalty);
                if (s > score) {
                    score = s;
                    best = p;
                }
            }
        }
        current = best;
        grain = g;
    }
    private boolean transientAt(int expected) {
        double before = 0, after = 0;
        int n = min(256, hop / 2);
        for (int i = 0; i < n; i += 8) {
            double a = l(expected - n + i), b = r(expected - n + i);
            before += a*a + b*b;
            a = l(expected + i);
            b = r(expected + i);
            after += a*a + b*b;
        }
        return after > .025 && after > 4 * before;
    }
    private double linear(double p, boolean left) {
        int i = (int) p;
        double f = p - i;
        if (pitchRatio == 1) return left ? l(i) : r(i);
        double a = left ? l(i) : r(i), b = left ? l(i+1) : r(i+1);
        return a + (b - a) * f;
    }
    private double similarity(int p, int count, double energy, int expected, double penalty) {
        double dot = 0, power = 0;
        int used = 0;
        for (int i = 0; i < count; i++) {
            double q = p + i * stride * pitchRatio;
            if (!valid(q)) break;
            double a = linear(q, true), b = linear(q, false);
            dot += refL[i]*a + refR[i]*b;
            power += a*a + b*b;
            used++;
        }
        // Penalise partial overlaps; otherwise tiny edge matches can dominate.
        return dot / sqrt(max(1e-20, energy * power)) * (used / (double) count)
        - penalty * abs(p - expected) / search;
    }

    private static synchronized float[][] filter(double speed) {
        double cutoff = speed > 1 ? .96 / speed : 1;
        int key = max(1, (int) floor(cutoff * 2048));
        float[][] existing = FILTERS.get(key);
        if (existing != null) return existing;
        cutoff = key / 2048.0;
        float[][] table = new float[PHASES+1][TAPS];
        for (int p = 0; p <= PHASES; p++) {
            double frac = p / (double) PHASES, sum = 0;
            for (int j = 0; j < TAPS; j++) {
                double x = j - TAPS / 2 + 1 - frac, z = PI * x * cutoff;
                double a = PI * x / (TAPS / 2.0);
                double w = abs(x) >= TAPS/2.0 ? 0 : .42 + .5*cos(a) + .08*cos(2*a);
                double h = cutoff * (abs(z) < 1e-12 ? 1 : sin(z)/z) * w;
                table[p][j] = (float) h;
                sum += h;
            }
            for (int j = 0; j < TAPS; j++) table[p][j] /= (float) sum;
        }
        FILTERS.put(key, table);
        if (FILTERS.size() > 16) FILTERS.remove(FILTERS.keySet().iterator().next());
        return table;
    }
}
