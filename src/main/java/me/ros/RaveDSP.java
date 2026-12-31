package me.ros;

import java.util.*;

import static java.lang.Math.*;

final class RaveDSP {

    static final int RATE = Audio.RATE;
    static final int SR = RATE * 2;

    private static final double TAU = 2 * PI;

    private RaveDSP() {}

    // =====================================================
    // DSP UTILITIES
    // =====================================================

    static double clamp(double x, double lo, double hi) {
        return max(lo, min(hi, x));
    }

    static double wrap(double x) {
        return x - floor(x);
    }

    static double hz(int midi) {
        return 440 * pow(2, (midi - 69) / 12.0);
    }

    static double coefficient(double seconds, double rate) {
        return -expm1(-1 / (max(.00001, seconds) * rate));
    }

    static long hash(long x) {
        x = (x ^ (x >>> 30)) * 0xbf58476d1ce4e5b9L;
        x = (x ^ (x >>> 27)) * 0x94d049bb133111ebL;
        return x ^ (x >>> 31);
    }

    static double random(long seed) {
        return (hash(seed) >>> 11) * 0x1.0p-53;
    }

    // =====================================================
    // BAND-LIMITED ANALOG OSCILLATORS
    // =====================================================

    static double blep(double p, double d) {

        if (p < d) {
            p /= d;
            return p + p - p * p - 1;
        }

        if (p > 1 - d) {
            p = (p - 1) / d;
            return p * p + p + p + 1;
        }

        return 0;
    }

    static double osc(
            double p,
            double d,
            int wave,
            double pw
    ) {

        p = wrap(p);
        d = clamp(d, 1e-8, .48);
        pw = clamp(pw, .12, .88);

        return switch (wave) {

            case 0 -> sin(TAU * p);

            case 1 -> 1 - 4 * abs(p - .5);

            case 2 -> 2 * p - 1 - blep(p, d);

            default -> (p < pw ? 1 : -1)
                    + blep(p, d)
                    - blep(wrap(p - pw), d)
                    - (2 * pw - 1);
        };
    }

    // =====================================================
    // ANALOG DRIVE AND MIXING DESK COLORATION
    // =====================================================

    static double soft(double x, double amount) {

        double g = 1 + 2.3 * amount;
        double y = x * g;

        return x + amount * (
                y / (1 + .48 * abs(y)) - x
        );
    }

    // Mild asymmetric saturation resembling an
    // overloaded analog channel rather than hard clipping.

    static double desk(double x, double amount) {

        double y = x * (1 + .55 * amount);

        double z = y
                + .045 * amount * y * y
                / (1 + y * y);

        double sat = z / sqrt(1 + .72 * z * z);

        return x + amount * (sat - x);
    }

    // =====================================================
    // STATE VARIABLE FILTER
    // =====================================================

    static final class Filter {

        double s1;
        double s2;

        double low(double x, double g, double k) {

            double v =
                    (s1 + g * (x - s2))
                            / (1 + g * (g + k));

            double y = s2 + g * v;

            s1 = 2 * v - s1;
            s2 = 2 * y - s2;

            return y;
        }
    }

    // =====================================================
    // DETERMINISTIC ANALOG VARIATION
    // =====================================================

    static final class Noise {

        long state;

        Noise(long seed) {
            state = hash(seed) | 1;
        }

        double next() {

            state ^= state << 13;
            state ^= state >>> 7;
            state ^= state << 17;

            return (
                    (state >>> 11) * 0x1.0p-53
            ) * 2 - 1;
        }
    }

    // =====================================================
    // VINTAGE ADSR ENVELOPE
    // =====================================================

    static final class Envelope {

        double value;
        double sustain;

        double attackStep;
        double decayC;
        double releaseC;

        // 0 = attack
        // 1 = decay / sustain
        // 2 = release
        // 3 = idle

        int stage = 3;

        int left;
        int releaseFrames;

        void configure(Song.Lane l, boolean fast) {

            double a =
                    (fast ? .004 : .007)
                            + .65 * pow(l.attack / 100.0, 2);

            double d =
                    .105 + 1.65 * pow(l.decay / 100.0, 2);

            double r =
                    (fast ? .032 : .072)
                            + 1.8 * pow(l.release / 100.0, 2);

            sustain = l.sustain / 100.0;

            attackStep = 1 / (RATE * a);

            decayC = coefficient(d / 3, RATE);

            releaseFrames = max(
                    1,
                    (int) round(RATE * r)
            );

            releaseC = exp(-7.0 / releaseFrames);
        }

        void on(int hold, boolean retrigger) {

            left = max(1, hold);

            if (stage >= 2 || retrigger) {
                stage = 0;
            }
        }

        void off() {

            if (stage < 2) {
                stage = 2;
                left = releaseFrames;
            }
        }

        double next() {

            if (stage == 3) {
                return 0;
            }

            if (stage < 2 && left <= 0) {
                off();
            }

            if (stage == 0) {

                value = min(1, value + attackStep);

                if (value >= 1) {
                    stage = 1;
                }

            } else if (stage == 1) {

                value += decayC * (sustain - value);

            } else {

                value *= releaseC;

                if (left < RATE * .004) {
                    value *= .985;
                }

                if (left <= 1 || value < .00003) {

                    stage = 3;
                    value = 0;
                }
            }

            left--;

            return value;
        }

        int remaining() {

            return stage == 3
                    ? 0
                    : max(0, left)
                    + (stage < 2 ? releaseFrames : 0);
        }
    }

    // =====================================================
    // CONTINUOUS REALTIME VOICE
    // =====================================================

    abstract static class Voice {

        double l;
        double r;

        abstract boolean next();

        abstract int remaining();

        abstract void release();

        // Native percussion has a gate. Grid hits remain free-running one-shots.
        int oneShotGate = -1;
        int fade = -1;
        int fadeTotal;

        final void choke(int frames) {

            if (fade < 0 || fade > frames) {
                fade = fadeTotal = max(1, frames);
            }
        }

        final boolean render() {
            if (oneShotGate >= 0 && oneShotGate-- == 0) release();

            if (fade == 0 || !next()) {

                l = 0;
                r = 0;

                return false;
            }

            if (fade > 0) {

                double x = fade-- / (double) fadeTotal;

                double g = x * x * (3 - 2 * x);

                l *= g;
                r *= g;
            }

            return true;
        }

        final int tail() {

            int frames = remaining();
            if (oneShotGate >= 0) frames = min(frames, oneShotGate + RATE / 100);
            return fade < 0 ? frames : min(fade, frames);
        }
    }

    // =====================================================
    // VINTAGE MELODIC SYNTHESIZER
    // =====================================================

    static final class Synth extends Voice {

        final int engine;
        final int type;

        final Envelope amp = new Envelope();

        final Filter fl = new Filter();
        final Filter fr = new Filter();
        final Filter acid2 = new Filter();

        final Noise noise;

        final double[] phase = new double[7];
        final double[] ratio = new double[7];
        final double[] oscillatorError = new double[7];

        final double tuning;

        double subPhase;
        double mainPhase;
        double secondPhase;
        double slowPhase;

        double drift;
        double driftTarget;

        double toneL;
        double toneR;

        boolean pitchAttack;

        double frequency;
        double targetFrequency;
        double glide;

        double velocity;
        double targetVelocity;

        double cutoff;
        double targetCutoff;

        double resonance;
        double drive;
        double mod;
        double sub;
        double detune;

        double filterEnv;

        double g;
        double k;
        double pw;

        double accent;
        double targetAccent;
        double noiseLP;

        double prevL;
        double prevR;
        double olderL;
        double olderR;

        int wave;
        int age;
        int control;
        int midi;
        int previousMidi;

        private static final double[] CENTS = {
                -32, -17, -7, 0, 7, 17, 32
        };

        private static final double[] CHORD = {
                1,
                1.189207115,
                1.498307077
        };

        private static final int[] REESE = {
                0, 6
        };

        Synth(
                Song.Lane lane,
                int midi,
                int vel,
                int hold,
                long frame,
                long seed
        ) {

            engine = lane.soundEngine;
            type = lane.type;

            noise = new Noise(seed);

            // Each voice has a slightly different tuning
            // calibration, as on aging analog hardware.

            tuning = (random(seed ^ 0x4d32L) - .5)
                    * (
                    type == 4 || engine == Song.ENGINE_ACID
                            ? 3
                            : 7
            );

            for (int j = 0; j < 7; j++) {

                oscillatorError[j] =
                        (random(seed + 307L * j + 9) - .5)
                                * 4;
            }

            for (int i = 0; i < phase.length; i++) {

                phase[i] = wrap(
                        frame * hz(midi) / RATE
                                + random(seed + i * 31L)
                );
            }

            mainPhase = phase[3];
            secondPhase = phase[5];
            subPhase = phase[0];

            slowPhase = random(seed ^ 0x5678L);

            frequency = targetFrequency = hz(midi);

            targetVelocity =
                    velocity = pow(vel / 127.0, 1.05);

            targetAccent =
                    accent = clamp(
                            (vel - 85) / 42.0,
                            0,
                            1
                    );

            cutoff = targetCutoff = lane.cutoff;

            configure(lane);

            note(lane, midi, vel, hold, false);
        }

        // =================================================
        // INSTRUMENT CONFIGURATION
        // =================================================

        void configure(Song.Lane lane) {

            amp.configure(
                    lane,
                    type == 4 || engine == Song.ENGINE_ACID
            );

            wave = lane.waveform;

            targetCutoff = lane.cutoff;

            resonance = lane.resonance / 100.0;
            drive = lane.drive / 100.0;
            mod = lane.modulation / 100.0;
            sub = lane.sub / 100.0;
            detune = lane.detune / 100.0;

            for (int j = 0; j < 7; j++) {

                ratio[j] = pow(
                        2,
                        (
                                CENTS[j] * (.20 + 1.48 * detune)
                                        + oscillatorError[j]
                        ) / 1200
                );
            }
        }

        // =================================================
        // NOTE ARTICULATION AND CONTINUOUS LEGATO
        // =================================================

        void note(
                Song.Lane lane,
                int pitch,
                int vel,
                int hold,
                boolean connected
        ) {

            configure(lane);

            previousMidi = midi;

            midi = pitch;

            targetFrequency = hz(pitch);

            targetVelocity = pow(vel / 127.0, 1.05);

            targetAccent = clamp(
                    (vel - 85) / 42.0,
                    0,
                    1
            );

            boolean slide = connected && previousMidi != midi;

            glide = coefficient(
                    slide
                            ? engine == Song.ENGINE_ACID
                            ? .026
                            : .013
                            : .002,
                    SR
            );

            if (!connected) {

                frequency = targetFrequency;
                filterEnv = 1;

                age = 0;
            }

            // Tied destinations change targets only. The oscillator, filter,
            // attack/decay and modulation clocks continue from the last sample.
            amp.on(hold, !connected);
            pitchAttack = !connected;
        }

        // =================================================
        // CONTINUOUS SOUND GENERATION
        // =================================================

        @Override
        boolean next() {

            double envelope = amp.next();

            if (amp.stage == 3) {
                return false;
            }

            // Slowly drifting analog control voltages.

            if ((control++ & 7) == 0) {

                if ((control & 2047) == 1) {

                    driftTarget = noise.next()
                            * (type == 4 ? 2 : 4.5);
                }

                drift += .012 * (driftTarget - drift);

                cutoff += .055 * (targetCutoff - cutoff);

                double bloom =
                        (
                                engine == Song.ENGINE_ACID
                                        ? 2.6
                                        : 1.5
                        ) * mod;

                double motion =
                        1 + .045 * sin(TAU * slowPhase);

                double fc = clamp(

                        cutoff * pow(
                                2,
                                bloom * filterEnv
                                        + .27 * accent
                        ) * motion,

                        70,

                        17000
                );

                double wantedG = tan(PI * fc / SR);

                g = g == 0
                        ? wantedG
                        : g + .22 * (wantedG - g);

                k = max(.24, 1.45 - 1.15 * resonance);

                pw = .5
                        + .25 * mod * sin(TAU * slowPhase);
            }

            velocity += .006 * (targetVelocity - velocity);

            accent += .004 * (targetAccent - accent);

            filterEnv *= engine == Song.ENGINE_ACID
                    ? .99986
                    : .99991;

            slowPhase = wrap(
                    slowPhase + (.35 + .65 * mod) / RATE
            );

            double cents =
                    tuning
                            + drift
                            + (
                            type == 4
                                    ? .6
                                    : 1.2 + 2.0 * mod
                    ) * sin(TAU * slowPhase);

            // Classic hoover pitch-envelope movement.

            if (pitchAttack && engine == Song.ENGINE_HOOVER) {

                cents -= 22 * exp(
                        -age / (RATE * .030)
                );
            }

            double bend = pow(2, cents / 1200);

            double x = 0;
            double y = 0;

            for (int os = 0; os < 2; os++) {

                frequency += glide
                        * (targetFrequency - frequency);

                double d = min(.45, frequency * bend / SR);

                mainPhase = wrap(mainPhase + d);

                double ds = d * (1.0015 + .014 * detune);

                secondPhase = wrap(secondPhase + ds);

                subPhase = wrap(subPhase + .5 * d);

                double a = 0;
                double b = 0;

                switch (engine) {

                    // =====================================
                    // CLASSIC JP-STYLE UNISON
                    // =====================================

                    case Song.ENGINE_SUPERSAW,
                         Song.ENGINE_JP,
                         Song.ENGINE_PAD -> {

                        for (int j = 0; j < 7; j++) {

                            double delta =
                                    min(.47, d * ratio[j]);

                            phase[j] = wrap(
                                    phase[j] + delta
                            );

                            double v = osc(
                                    phase[j],
                                    delta,
                                    2,
                                    .5
                            );

                            double p = (j - 3) / 3.0;

                            double weight =
                                    j == 3 ? 1.02 : .67;

                            a += v * (weight - .15 * p);
                            b += v * (weight + .15 * p);
                        }

                        a *= .23;
                        b *= .23;

                        if (engine == Song.ENGINE_PAD) {

                            a = a * .8
                                    + .2 * sin(TAU * mainPhase);

                            b = b * .8
                                    + .2 * sin(TAU * mainPhase);
                        }
                    }

                    // =====================================
                    // OLD-SCHOOL PWM HOOVER
                    // =====================================

                    case Song.ENGINE_HOOVER -> {

                        for (int j = 0; j < 3; j++) {

                            int q = j * 3;

                            double delta =
                                    min(.47, d * ratio[q]);

                            phase[q] = wrap(
                                    phase[q] + delta
                            );

                            double v =

                                    .66 * osc(
                                            phase[q],
                                            delta,
                                            3,
                                            clamp(
                                                    pw + (j - 1) * .06,
                                                    .15,
                                                    .85
                                            )
                                    )

                                            + .34 * osc(
                                            phase[q],
                                            delta,
                                            2,
                                            .5
                                    );

                            a += v * (j == 0 ? .58 : .36);
                            b += v * (j == 2 ? .58 : .36);
                        }

                        a = .80 * a
                                + .29 * osc(
                                subPhase,
                                d / 2,
                                3,
                                .43
                        );

                        b = .80 * b
                                + .29 * osc(
                                subPhase,
                                d / 2,
                                3,
                                .43
                        );
                    }

                    // =====================================
                    // REESE BASS
                    // =====================================

                    case Song.ENGINE_REESE -> {

                        for (int j : REESE) {

                            phase[j] = wrap(
                                    phase[j] + d * ratio[j]
                            );
                        }

                        double p = osc(
                                phase[0],
                                d * ratio[0],
                                2,
                                .5
                        );

                        double q = osc(
                                phase[6],
                                d * ratio[6],
                                2,
                                .5
                        );

                        a = .55 * p + .45 * q;
                        b = .45 * p + .55 * q;
                    }

                    // =====================================
                    // RAVE CHORD STAB
                    // =====================================

                    case Song.ENGINE_STAB -> {

                        for (int j = 0; j < 3; j++) {

                            double delta =
                                    min(.47, d * CHORD[j]);

                            phase[j] = wrap(
                                    phase[j] + delta
                            );

                            double v =

                                    .7 * osc(
                                            phase[j],
                                            delta,
                                            2,
                                            .5
                                    )

                                            + .3 * osc(
                                            phase[j],
                                            delta,
                                            3,
                                            .38
                                    );

                            a += v * (j == 1 ? .28 : .4);
                            b += v * (j == 2 ? .28 : .4);
                        }
                    }

                    // =====================================
                    // CLASSIC DANCE ORGAN
                    // =====================================

                    case Song.ENGINE_ORGAN -> {

                        double p = TAU * mainPhase;

                        a = .52 * sin(p)
                                + .32 * sin(2 * p)
                                + .19 * sin(3 * p)
                                + .13 * filterEnv * sin(4 * p)
                                + .07 * sin(6 * p);

                        b = a * .88
                                + .12 * sin(TAU * secondPhase);
                    }

                    // =====================================
                    // FM SYNTHESIZER
                    // =====================================

                    case Song.ENGINE_FM -> {

                        double index =
                                (.35 + 3.2 * mod)
                                        * (.35 + .65 * filterEnv);

                        a = b = sin(

                                TAU * mainPhase

                                        + index * sin(
                                        TAU * secondPhase * 2
                                )
                        );
                    }

                    // =====================================
                    // CLASSIC TRANCE PLUCK
                    // =====================================

                    case Song.ENGINE_PLUCK,
                         Song.ENGINE_TRANCE -> {

                        a = .69 * osc(
                                mainPhase,
                                d,
                                wave,
                                pw
                        )

                                + .24 * osc(
                                secondPhase,
                                ds,
                                2,
                                .5
                        )

                                + .12 * sin(TAU * mainPhase);

                        b = a;
                    }

                    // =====================================
                    // ACID SYNTHESIZER
                    // =====================================

                    case Song.ENGINE_ACID -> {

                        a = b = osc(
                                mainPhase,
                                d,
                                wave == 3 ? 3 : 2,
                                .48
                        );
                    }

                    // =====================================
                    // NOISE SWEEP
                    // =====================================

                    case Song.ENGINE_SWEEP -> {

                        double w = noise.next();

                        noiseLP += .07 * (w - noiseLP);

                        a = w - noiseLP;

                        b = .8 * a + .2 * noise.next();

                        double rise =
                                1 - exp(
                                        -age / (RATE * .35)
                                );

                        a *= rise;
                        b *= rise;
                    }

                    // =====================================
                    // ANALOG SUBTRACTIVE SYNTH
                    // =====================================

                    default -> {

                        a = .82 * osc(
                                mainPhase,
                                d,
                                wave,
                                pw
                        )

                                + .25 * detune * osc(
                                secondPhase,
                                ds,
                                wave,
                                pw
                        );

                        b = a;
                    }
                }

                // =========================================
                // SUB-OSCILLATOR
                // =========================================

                if (engine != Song.ENGINE_SWEEP) {

                    double bottom =
                            .42 * sub * sin(TAU * subPhase);

                    a += bottom;
                    b += bottom;
                }

                // =========================================
                // ANALOG FILTER AND DRIVE STAGES
                // =========================================

                a = fl.low(
                        soft(a, .10 + drive * .65),
                        g,
                        k
                );

                if (engine == Song.ENGINE_ACID) {

                    a = acid2.low(
                            soft(a, .32 + drive * .3),
                            g,
                            1.1
                    );

                    b = a;

                } else {

                    b = fr.low(
                            soft(b, .10 + drive * .65),
                            g,
                            k
                    );
                }

                a = desk(a, .14 + drive * .35);
                b = desk(b, .14 + drive * .35);

                // Oversampled reconstruction filtering.

                x = .25 * olderL + .5 * prevL + .25 * a;

                y = .25 * olderR + .5 * prevR + .25 * b;

                olderL = prevL;
                olderR = prevR;

                prevL = a;
                prevR = b;
            }

            age++;

            // Gentle bandwidth coloration resembling older
            // synth outputs, converters and analog channels.

            double tone =
                    type == 4
                            ? .52
                            : engine == Song.ENGINE_STAB
                            ? .57
                            : .72;

            toneL += tone * (x - toneL);
            toneR += tone * (y - toneR);

            x = .25 * x + .75 * toneL;
            y = .25 * y + .75 * toneR;

            // Subtle early digital sampler texture.
            // Applied before the amplitude envelope.

            if (engine == Song.ENGINE_STAB) {

                x = .78 * x
                        + .22 * rint(x * 1024) / 1024;

                y = .78 * y
                        + .22 * rint(y * 1024) / 1024;
            }

            double gain =
                    envelope * velocity
                            * (type == 4 ? .76 : .64);

            double mid = (x + y) * .5;

            double side =
                    (x - y) * (type == 4 ? .13 : .39);

            l = (mid + side) * gain;
            r = (mid - side) * gain;

            return true;
        }

        @Override
        int remaining() {
            return amp.remaining();
        }

        @Override
        void release() {
            amp.off();
        }
    }

    // =====================================================
    // VINTAGE RAVE DRUM MACHINE
    // =====================================================

    static final class Drum extends Voice {

        final int type;
        final int duration;

        final double velocity;
        final double decay;
        final double root;
        final double drive;
        final double modulation;
        final double g;
        final double k;
        final double attack;

        final Noise noise;

        final Filter filter = new Filter();

        double phase;

        double noiseSlow;
        double noiseFast;

        double hatLow;
        double hatHigh;

        int age;

        private static final double[] METAL = {
                1817,
                2719,
                3911,
                5273,
                6833,
                8423
        };

        final double[] metalPhase = new double[6];
        final double[] metalRatio = new double[6];

        Drum(
                Song song,
                Song.Lane lane,
                int midi,
                int vel,
                long seed
        ) {

            type = lane.type;

            noise = new Noise(seed);

            velocity = pow(vel / 127.0, 1.1);

            drive = lane.drive / 100.0;

            modulation = lane.modulation / 100.0;

            double d = lane.decay / 100.0;

            // Analog drum circuits do not produce
            // completely identical hits every time.

            double variation =
                    .95 + .10 * random(seed ^ 0x6621L);

            decay = variation * switch (type) {

                case 0 -> .095 + .19 * d;

                case 1 -> .060 + .19 * d;

                case 2 -> .024 + .065 * d;

                case 3 -> .095 + .28 * d;

                default -> .075 + .38 * d;
            };

            duration = (int) ceil(

                    RATE * (
                            decay * 6
                                    + .2 * lane.release / 100.0
                    )
            );

            double f = hz(
                    type == 0
                            ? 24 + song.key
                            : midi - 12
            );

            if (type == 0) {

                while (f < 43) {
                    f *= 2;
                }

                while (f > 74) {
                    f /= 2;
                }
            }

            root = f * (
                    type == 0
                            ? 1
                            : .993 + .014 * random(seed + 23)
            );

            // Remove excessively sharp digital transients.

            attack =

                    (
                            type == 0
                                    ? .0026
                                    : type == 1
                                    ? .0022
                                    : .0032
                    )

                            + .014 * pow(
                            lane.attack / 100.0,
                            2
                    );

            double ceiling =
                    type == 0
                            ? 9500
                            : type == 1
                            ? 11000
                            : 11200;

            g = tan(
                    PI * clamp(
                            lane.cutoff,
                            80,
                            ceiling
                    ) / RATE
            );

            k = 1.45 - 1.0 * lane.resonance / 100.0;

            for (int i = 0; i < 6; i++) {

                metalPhase[i] = random(seed + i);

                metalRatio[i] =
                        .985 + .03 * random(seed + 101L + i);
            }
        }

        private static double clapBurst(
                double t,
                double onset
        ) {

            double a = t - onset;

            return a <= 0

                    ? 0

                    : (1 - exp(-a / .0016))
                    * exp(-a / .011);
        }

        @Override
        boolean next() {

            if (age >= duration) {
                return false;
            }

            double t = age++ / (double) RATE;

            double w = noise.next();

            // Band-shaped noise rather than bright,
            // unfiltered white noise.

            noiseSlow += .12 * (w - noiseSlow);

            noiseFast += .59 * (w - noiseFast);

            double band = noiseFast - noiseSlow;

            double x;

            switch (type) {

                // =========================================
                // FULL-BODIED OLD-SCHOOL RAVE KICK
                // =========================================

                case 0 -> {

                    double f = root

                            + (53 + 52 * modulation)
                            * exp(-t * 24)

                            + (62 + 72 * modulation)
                            * exp(-t * 105);

                    phase = wrap(phase + f / RATE);

                    double p = TAU * phase;

                    double body = sin(p)

                            + (.17 + .20 * drive)
                            * sin(2 * p)

                            + .09 * sin(3 * p);

                    body = desk(
                            body,
                            .36 + .28 * drive
                    );

                    x = body * exp(

                            -t / decay

                                    - pow(
                                    t / (decay * 2.2),
                                    4
                            )
                    )

                            + .13 * sin(TAU * 138 * t)
                            * exp(-t * 38)

                            + .035 * band
                            * exp(-t * 95);
                }

                // =========================================
                // ANALOG CLAP / SNARE
                // =========================================

                case 1 -> {

                    double burst = clapBurst(t, 0)

                            + .78 * clapBurst(t, .010)

                            + .62 * clapBurst(t, .021);

                    x = band * (

                            1.10 * burst

                                    + .94 * exp(-t / decay)
                    )

                            + .25 * sin(TAU * 177 * t)
                            * exp(-t * 30)

                            + .11 * sin(TAU * 329 * t)
                            * exp(-t * 42);
                }

                // =========================================
                // DARKER, FULLER CLASSIC HI-HATS
                // =========================================

                case 2, 3 -> {

                    double metal = 0;

                    for (int i = 0; i < 6; i++) {

                        double d =
                                METAL[i] * metalRatio[i] / RATE;

                        metalPhase[i] = wrap(
                                metalPhase[i] + d
                        );

                        metal += osc(
                                metalPhase[i],
                                d,
                                3,
                                .44 + i * .008
                        ) / 6;
                    }

                    double raw =
                            .64 * band + .32 * metal;

                    hatLow += .16 * (raw - hatLow);

                    hatHigh += .67
                            * ((raw - hatLow) - hatHigh);

                    double e =

                            .78 * exp(-t / decay)

                                    + .22 * exp(
                                    -t / (decay * .42)
                            );

                    x = 1.28 * hatHigh * e;
                }

                // =========================================
                // PITCHED PERCUSSION
                // =========================================

                default -> {

                    phase = wrap(

                            phase + (

                                    root

                                            + 62 * exp(-t * 32)

                            ) / RATE
                    );

                    x = (

                            .8 * sin(TAU * phase)

                                    + .22 * band

                    ) * exp(-t / decay);
                }
            }

            // Smooth transient without removing punch.

            double a = min(1, t / attack);

            a = a * a * (3 - 2 * a);

            double z = clamp(
                    (duration - age) / (RATE * .009),
                    0,
                    1
            );

            double y = filter.low(x, g, k);

            l = r = desk(
                    y,
                    .20 + .48 * drive
            )

                    * velocity
                    * a
                    * z

                    * (
                    type == 0
                            ? .98
                            : type == 1
                            ? .87
                            : .83
            );

            return true;
        }

        @Override
        int remaining() {
            return max(0, duration - age);
        }

        @Override
        void release() {
            choke(RATE / 100);
        }
    }

    // =====================================================
    // REALTIME SAMPLER
    // =====================================================

    static final class Sample extends Voice {

        final Audio.Clip clip;

        final boolean pitched;

        final Envelope amp = new Envelope();

        final Filter fl = new Filter();
        final Filter fr = new Filter();

        final double ratio;
        final double velocity;
        final double g;
        final double k;
        final double drive;

        final float[][] kernel;

        double at;

        int age;

        Sample(
                Audio.Clip clip,
                Song.Lane lane,
                int midi,
                int vel,
                int hold
        ) {

            this.clip = clip;

            pitched = lane.type >= 4;

            ratio = clip.rate() / RATE
                    * (
                    pitched

                            ? pow(
                            2,
                            (midi - lane.sampleRootMidi)
                                    / 12.0
                    )

                            : 1
            );

            velocity = pow(vel / 127.0, 1.1);

            g = tan(
                    PI * clamp(
                            lane.cutoff,
                            80,
                            18000
                    ) / RATE
            );

            k = 1.45 - 1.15 * lane.resonance / 100.0;

            drive = lane.drive / 100.0;

            amp.configure(lane, lane.type == 4);

            amp.on(hold, true);

            kernel = abs(ratio - 1) < 1e-9

                    ? null

                    : cachedKernel(ratio);
        }

        private static final Map<Double, float[][]> KERNELS =
                new LinkedHashMap<>(16, .75f, true);

        private static synchronized float[][] cachedKernel(
                double ratio
        ) {

            float[][] k = KERNELS.get(ratio);

            if (k == null) {

                k = sinc(ratio);

                if (KERNELS.size() >= 64) {

                    KERNELS.remove(
                            KERNELS.keySet()
                                    .iterator()
                                    .next()
                    );
                }

                KERNELS.put(ratio, k);
            }

            return k;
        }

        private static float[][] sinc(double ratio) {

            float[][] table = new float[129][48];

            double cutoff = .94 / max(1, ratio);

            for (int p = 0; p <= 128; p++) {

                double sum = 0;

                for (int i = 0; i < 48; i++) {

                    double x = i - 23 - p / 128.0;

                    double z = PI * x * cutoff;

                    double w = abs(x) >= 24

                            ? 0

                            : .42
                            + .5 * cos(PI * x / 24)
                            + .08 * cos(PI * x / 12);

                    table[p][i] = (float) (

                            cutoff * w

                                    * (
                                    abs(z) < 1e-9
                                            ? 1
                                            : sin(z) / z
                            )
                    );

                    sum += table[p][i];
                }

                for (int i = 0; i < 48; i++) {

                    table[p][i] /= sum;
                }
            }

            return table;
        }

        @Override
        boolean next() {

            int i = (int) at;

            if (i >= clip.size()) {
                return false;
            }

            double e = pitched ? amp.next() : 1;

            if (pitched && amp.stage == 3) {
                return false;
            }

            double a = 0;
            double b = 0;

            if (kernel == null) {

                a = clip.l()[i];
                b = clip.r()[i];

            } else {

                float[] taps = kernel[
                        (int) round((at - i) * 128)
                        ];

                for (int j = 0; j < 48; j++) {

                    int q = i + j - 23;

                    if (q >= 0 && q < clip.size()) {

                        a += taps[j] * clip.l()[q];
                        b += taps[j] * clip.r()[q];
                    }
                }
            }

            double edge =

                    min(1, age++ / (RATE * .0014))

                            * clamp(
                            (clip.size() - at)
                                    / (ratio * RATE * .005),
                            0,
                            1
                    );

            at += ratio;

            l = soft(
                    fl.low(a, g, k),
                    drive * .5
            ) * e * edge * velocity;

            r = soft(
                    fr.low(b, g, k),
                    drive * .5
            ) * e * edge * velocity;

            return true;
        }

        @Override
        int remaining() {

            int n = max(
                    0,
                    (int) ceil(
                            (clip.size() - at) / ratio
                    )
            );

            return pitched

                    ? min(n, amp.remaining())

                    : n;
        }

        @Override
        void release() {

            if (pitched) {

                amp.off();

            } else {

                choke(RATE / 100);
            }
        }
    }
}
