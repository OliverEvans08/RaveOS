package me.ros;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import static java.lang.Math.*;

/** Offline tempo estimation. Analyses rhythmic changes, not vocal pitch.
 * No playback, audio mutation, external service or additional dependency. */
final class TempoDetector {
    private static final int MIN = 45, MAX = 240;
    private static final int HOP = Audio.RATE / 100;
    private static final double HZ = Audio.RATE / (double) HOP;
    private static final int WINDOW = 30 * Audio.RATE;
    private static final int MAX_WINDOWS = 3;
    private static final int BANDS = 4;
    private static final int MAX_LAG = (int) ceil(3 * 60 * HZ / MIN) + 2;

    record Result(double bpm, String confidence, List<Double> alternatives, double phaseSeconds, double phaseStrength) {
        Result {
            alternatives = List.copyOf(alternatives);
        }
        boolean found() {
            return Double.isFinite(bpm);
        }
        static Result unknown() {
            return new Result(Double.NaN, "No stable tempo", List.of(), Double.NaN, 0);
        }
    }
    private record Features(double[] onset, double[] envelope, int startFrame) {}
    private record Attack(double seconds, double weight) {}
    private record Phase(double seconds, double strength) {}
    private record Candidate(double bpm, double score) {}
    private TempoDetector() {}

    static Result detect(Path path) throws IOException, InterruptedException {
        Audio.check(null);
        AudioAsset asset = AudioAsset.open(path);
        int frames = asset.frames;
        if (frames < 4 * Audio.RATE) return Result.unknown();
        // Cover beginning, middle and end for longer recordings, with a bounded
        // CPU budget. Short recordings are analysed once, without duplication.
        int count = min(MAX_WINDOWS, (frames + WINDOW - 1) / WINDOW);
        int length = min(WINDOW, frames / count);
        double[] onset = new double[MAX_LAG + 1], env = new double[MAX_LAG + 1];
        double[][] local = new double[count][];
        List<List<Attack>> attacks = new ArrayList<>();
        int used = 0;
        for (int i = 0; i < count; i++) {
            Audio.check(null);
            int start = count == 1 ? 0 : (int) ((long) (frames - length) * i / (count - 1));
            Features f = features(asset, start, length);
            if (f == null) continue;
            double[] a = correlation(f.onset()), b = correlation(f.envelope());
            local[used++] = combine(a, b);
            attacks.add(attacks(f));
            for (int j = 0; j <= MAX_LAG; j++) {
                onset[j] += a[j];
                env[j] += b[j];
            }
        }
        if (used == 0) return Result.unknown();
        for (int j = 0; j <= MAX_LAG; j++) {
            onset[j] /= used;
            env[j] /= used;
        }
        double[] curve = combine(onset, env);
        List<Candidate> peaks = peaks(curve);
        Candidate best = peaks.get(0);
        double evidence = at(curve, 60 * HZ / best.bpm());
        if (best.score() < .13 || evidence < .09) return Result.unknown();

        int agreeing = 0;
        for (int i = 0; i < used; i++) {
            double lag = 60 * HZ / best.bpm();
            if (at(local[i], lag) >= .13 || at(local[i], 2 * lag) >= .20) agreeing++;
        }
        double rival = 0;
        for (Candidate p : peaks) {
            if (!related(best.bpm(), p.bpm())) {
                rival = p.score();
                break;
            }
        }
        String confidence = evidence >= .44 && best.score() >= .40 && agreeing == used
        && best.score() - rival >= .08 ? "Strong rhythm"
        : evidence >= .22 && best.score() >= .23 && agreeing * 2 >= used
        ? "Moderate rhythm" : "Weak rhythm — verify by ear";
        if (used < count && confidence.equals("Strong rhythm")) confidence = "Moderate rhythm";
        // Correlation provides the beat period. Phase concentration across
        // several seconds gives finer precision than the quarter-BPM grid.
        // Do not use distant windows to select a phase alias: refine each
        // locally, then measure whether their absolute phases agree.
        double refined = refine(best.bpm(), attacks);
        Phase phase = phase(attacks, refined);
        List<Double> alternatives = new ArrayList<>();
        // Always expose valid half/double-time interpretations; even an exact
        // periodic signal cannot identify the intended musical beat level.
        addAlternative(alternatives, refined / 2, refined);
        addAlternative(alternatives, refined * 2, refined);
        for (Candidate p : peaks) {
            if (alternatives.size() >= 4 || p.score() < max(.13, best.score() * .70)) break;
            addAlternative(alternatives, p.bpm(), refined);
        }
        return new Result(refined, confidence, alternatives, phase.seconds(), phase.strength());
    }

    private static Features features(AudioAsset asset, int start, int length) throws InterruptedException {
        int n = length / HOP;
        if (n < 400) return null;
        double[][] energy = new double[BANDS][n];
        // Three one-pole crossovers: bass, low mids, upper mids and highs.
        // Separate channel filters preserve anti-phase stereo recordings.
        double[] cutoff = {
            180, 800, 3000
        }, alpha = new double[3];
        for (int b = 0; b < 3; b++) alpha[b] = 1 - exp(-2 * PI * cutoff[b] / Audio.RATE);
        double[][] lp = new double[2][3];
        double peak = 0;
        for (int t = 0; t < n; t++) {
            if ((t & 31) == 0) Audio.check(null);
            double[] sum = new double[BANDS];
            int from = start + t * HOP;
            for (int j = 0; j < HOP; j++) {
                int frame = from + j;
                for (int c = 0; c < 2; c++) {
                    double x = c == 0 ? asset.left(frame) : asset.right(frame);
                    double prev = 0;
                    for (int b = 0; b < 3; b++) {
                        lp[c][b] += alpha[b] * (x - lp[c][b]);
                        double v = lp[c][b] - prev;
                        sum[b] += v * v;
                        prev = lp[c][b];
                    }
                    double v = x - prev;
                    sum[3] += v * v;
                }
            }
            for (int b = 0; b < BANDS; b++) {
                energy[b][t] = sqrt(sum[b] / (2 * HOP));
                peak = max(peak, energy[b][t]);
            }
        }
        if (peak < .00015) return null;
        double[] onset = new double[n], envelope = new double[n];
        int bands = 0;
        for (int b = 0; b < BANDS; b++) {
            double[] e = energy[b];
            double mean = Arrays.stream(e).average().orElse(0);
            if (mean < max(.00003, peak * .001)) continue;
            bands++;
            // Log compression lets softer syllables contribute alongside loud
            // vowels, while positive differences capture consonant attacks.
            for (int t = 0; t < n; t++) e[t] = log1p(4 * e[t] / mean);
            double[] smooth = new double[n];
            for (int t = 0; t < n; t++) {
                smooth[t] = (e[max(0, t-1)] + 2 * e[t] + e[min(n-1, t+1)]) / 4;
            }
            for (int t = 5; t < n; t++) {
                onset[t] += max(0, smooth[t] - smooth[t-3]);
                envelope[t] += smooth[t];
            }
        }
        if (bands == 0) return null;
        // Exclude filter settling / artificial window boundaries.
        double[] o = Arrays.copyOfRange(onset, 8, n);
        double[] e = Arrays.copyOfRange(envelope, 8, n);
        double avg = Arrays.stream(o).average().orElse(0);
        if (avg / bands < .003) return null;
        int attacks = 0, last = -20;
        for (int t = 1; t < o.length - 1; t++) {
            if (t - last >= 12 && o[t] > avg * 1.8 && o[t] >= o[t-1] && o[t] > o[t+1]) {
                attacks++;
                last = t;
            }
        }
        if (attacks < 5) return null;
        // Light smoothing tolerates normal vocal timing variation.
        return new Features(smooth(o, 2), smooth(e, 3), start + 8 * HOP);
    }

    private static List<Attack> attacks(Features f) {
        double[] o = f.onset();
        double mean = Arrays.stream(o).average().orElse(0);
        List<Attack> out = new ArrayList<>();
        for (int i = 1; i < o.length - 1; i++) {
            if (o[i] < mean * 1.5 || o[i] < o[i-1] || o[i] <= o[i+1]) continue;
            double den = o[i-1] - 2*o[i] + o[i+1];
            double fraction = abs(den) < 1e-12 ? 0 : max(-.5, min(.5, .5*(o[i-1]-o[i+1])/den));
            // Positive difference compares against three earlier frames. Its
            // centre is slightly before the current feature's centre.
            double time = max(0, (f.startFrame() + (i + fraction - 1) * HOP) / Audio.RATE);
            double weight = min(6, o[i] / max(1e-9, mean));
            out.add(new Attack(time, weight));
        }
        return out;
    }
    private static double localPhaseScore(List<List<Attack>> windows, double bpm) {
        double score = 0, total = 0;
        for (List<Attack> window : windows) {
            if (window.size() < 5) continue;
            double x = 0, y = 0, weight = 0;
            double start = window.get(0).seconds();
            for (Attack a : window) {
                double angle = (a.seconds() - start) * bpm * PI / 30;
                x += a.weight() * cos(angle);
                y += a.weight() * sin(angle);
                weight += a.weight();
            }
            score += hypot(x, y);
            total += weight;
        }
        return total == 0 ? 0 : score / total;
    }
    private static double refine(double bpm, List<List<Attack>> windows) throws InterruptedException {
        double best = bpm, base = localPhaseScore(windows, bpm), score = base;
        if (base < .16) return bpm;
        double radius = min(1.5, bpm * .008);
        for (double candidate = max(MIN, bpm-radius); candidate <= min(MAX, bpm+radius); candidate += .025) {
            Audio.check(null);
            double value = localPhaseScore(windows, candidate) - .003 * abs(candidate-bpm) / radius;
            if (value > score) {
                score = value;
                best = candidate;
            }
        }
        // Refine even when the initial peak was nearly correct; avoid changes
        // on diffuse vocal rhythm where the fine estimate is not meaningful.
        return score >= .25 ? round(best * 100) / 100.0 : bpm;
    }
    private static Phase phase(List<List<Attack>> windows, double bpm) {
        double x = 0, y = 0, weight = 0;
        for (List<Attack> window : windows) for (Attack a : window) {
            double angle = a.seconds() * bpm * PI / 30;
            x += a.weight() * cos(angle);
            y += a.weight() * sin(angle);
            weight += a.weight();
        }
        double strength = weight == 0 ? 0 : hypot(x, y) / weight;
        if (strength < .20) return new Phase(Double.NaN, strength);
        double angle = atan2(y, x);
        if (angle < 0) angle += 2*PI;
        return new Phase(angle * 30 / (PI*bpm), strength);
    }

    private static double[] smooth(double[] x, int radius) {
        double[] out = new double[x.length];
        for (int i = 0; i < x.length; i++) {
            double sum = 0;
            int n = 0;
            for (int j = max(0, i-radius); j <= min(x.length-1, i+radius); j++) {
                sum += x[j];
                n++;
            }
            out[i] = sum / n;
        }
        return out;
    }
    private static double[] correlation(double[] x) throws InterruptedException {
        double[] out = new double[MAX_LAG + 1];
        // Pearson correlation for each overlapping pair, not raw energy. This
        // avoids favouring louder sections or long overlaps automatically.
        for (int lag = 0; lag <= MAX_LAG; lag++) {
            if ((lag & 15) == 0) Audio.check(null);
            int n = x.length - lag;
            if (n < max(100, x.length / 2)) continue;
            double a = 0, b = 0, aa = 0, bb = 0, ab = 0;
            for (int i = 0; i<n; i++) {
                double u = x[i], v = x[i+lag];
                a += u;
                b += v;
                aa += u*u;
                bb += v*v;
                ab += u*v;
            }
            double denom = sqrt(max(0, aa-a*a/n)*max(0, bb-b*b/n));
            if (denom > 1e-10) out[lag] = max(-1, min(1, (ab-a*b/n)/denom));
        }
        return out;
    }
    private static double[] combine(double[] onset, double[] env) {
        double[] out = new double[onset.length];
        for (int i = 0; i<out.length; i++) out[i] = .72*onset[i] + .28*env[i];
        return out;
    }
    private static double at(double[] x, double lag) {
        int i = (int) round(lag);
        if (i < 1 || i >= x.length-1) return 0;
        double d = lag-i;
        return max(-1, min(1, x[i] + .5*d*(x[i+1]-x[i-1])
            + .5*d*d*(x[i+1]+x[i-1]-2*x[i])));
    }
    private static double score(double[] curve, double bpm) {
        double lag = 60 * HZ / bpm;
        double fundamental = at(curve, lag);
        double s = .72*fundamental + .20*at(curve, 2*lag) + .08*at(curve, 3*lag);
        // A nearly equally strong shorter period often means the longer
        // candidate is just a multiple of the same repeating rhythm.
        if (bpm*2 <= MAX) s -= .25 * max(0, at(curve, lag/2)-fundamental+.15);
        if (bpm*3 <= MAX) s -= .08 * max(0, at(curve, lag/3)-fundamental+.10);
        return s;
    }
    private static List<Candidate> peaks(double[] curve) {
        int count = (MAX-MIN)*4+1;
        double[] scores = new double[count];
        for (int i = 0; i<count; i++) scores[i] = score(curve, MIN+i*.25);
        List<Candidate> out = new ArrayList<>();
        for (int i = 0; i<count; i++) {
            if ((i == 0 || scores[i] >= scores[i-1]) && (i == count-1 || scores[i] >= scores[i+1])) {
                double bpm = MIN+i*.25;
                out.add(new Candidate(bpm, scores[i]));
            }
        }
        out.sort(Comparator.comparingDouble(Candidate::score).reversed());
        return out;
    }
    private static boolean related(double a, double b) {
        double ratio = max(a, b)/min(a, b);
        return abs(ratio-1)<.04 || abs(ratio-2)<.07 || abs(ratio-3)<.09;
    }
    private static void addAlternative(List<Double> list, double bpm, double main) {
        if (bpm < 20 || bpm > 300 || abs(bpm-main)<2) return;
        for (double other:list) if (abs(other-bpm)<2) return;
        list.add(bpm);
    }
}
