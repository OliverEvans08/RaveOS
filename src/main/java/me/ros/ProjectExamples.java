package me.ros;

import java.util.List;
import java.util.function.Function;

final class ProjectExamples {

    private ProjectExamples() {}

    // =====================================================
    // PROJECT TEMPLATE DEFINITION
    // =====================================================

    record Template(
            String title,
            String description,
            Function<String, Song> factory
    ) {

        Song create(String name) {

            Song song = factory.apply(name);

            song.name = name;

            return song;
        }
    }

    // =====================================================
    // PROJECT TEMPLATE REGISTRY
    // =====================================================

    static final List<Template> TEMPLATES = List.of(

            new Template(
                    "Blank project",
                    "Empty sequencer with default instruments.",
                    ProjectExamples::blank
            ),

            new Template(
                    "Generated song",
                    "Original algorithmically generated project.",
                    Song::new
            ),

            new Template(
                    "Production — Euro Rave",
                    "148 BPM / 128 bars / editable full arrangement.",
                    name -> Song.production(name, 0)
            ),

            new Template(
                    "Production — Acid Techno",
                    "150 BPM / 128 bars / editable full arrangement.",
                    name -> Song.production(name, 1)
            ),

            new Template(
                    "Production — Hard Trance",
                    "152 BPM / 128 bars / editable full arrangement.",
                    name -> Song.production(name, 2)
            ),

            new Template(
                    "Production — Breakbeat",
                    "138 BPM / 128 bars / editable full arrangement.",
                    name -> Song.production(name, 3)
            ),

            new Template(
                    "Production — Happy Hardcore",
                    "170 BPM / 128 bars / editable full arrangement.",
                    name -> Song.production(name, 4)
            ),

            new Template(
                    "Production — Classic Trance",
                    "138 BPM / 128 bars / editable full arrangement.",
                    name -> Song.production(name, 5)
            ),

            new Template(
                    "Example — Acid Techno",
                    "150 BPM / 8 bars / hardcoded acid arrangement.",
                    ProjectExamples::acidTechno
            ),

            new Template(
                    "Example — Classic Trance",
                    "138 BPM / 8 bars / hardcoded melodic arrangement.",
                    ProjectExamples::classicTrance
            ),

            new Template(
                    "Example — Audio Study",
                    "116 BPM / 99 bars / full analysis-derived arrangement.",
                    ProjectExamples::analysis
            )
    );

    // =====================================================
    // BLANK PROJECT
    // =====================================================

    static Song blank(String name) {

        Song song = new Song(name);

        song.clearNotes();

        return song;
    }

    // =====================================================
    // EXAMPLE 1 — ACID TECHNO
    // =====================================================

    private static Song acidTechno(String name) {

        Song song = blank(name);

        song.resize(128);

        song.style = 1;
        song.bpm = 150;
        song.key = 5;
        song.seed = 303;

        song.masterGain = 88;
        song.reverb = 12;
        song.delay = 24;
        song.swing = 8;
        song.width = 100;

        song.lanes[0].gain = 92;

        song.lanes[4].gain = 70;

        song.lanes[5].gain = 78;
        song.lanes[5].cutoff = 3600;
        song.lanes[5].resonance = 85;
        song.lanes[5].drive = 60;

        repeat(
                song, 0, 0, 8,
                "1000100010001000",
                120, 1
        );

        repeat(
                song, 1, 0, 8,
                "0000100000001000",
                105, 1
        );

        repeat(
                song, 2, 0, 8,
                "0010001000100010",
                88, 1
        );

        repeat(
                song, 3, 4, 8,
                "0000001000000010",
                82, 1
        );

        repeat(
                song, 4, 0, 8,
                "0010001000100030",
                105, 2
        );

        repeat(
                song, 5, 2, 8,
                "1030503010350307",
                108, 2
        );

        repeat(
                song, 6, 4, 8,
                "0000500000030000",
                90, 3
        );

        bar(
                song, 5, 7,
                "1053075010350758",
                115, 2
        );

        return song;
    }

    // =====================================================
    // EXAMPLE 2 — CLASSIC TRANCE
    // =====================================================

    private static Song classicTrance(String name) {

        Song song = blank(name);

        song.resize(128);

        song.style = 5;
        song.bpm = 138;
        song.key = 9;
        song.seed = 1999;

        song.masterGain = 85;
        song.reverb = 35;
        song.delay = 30;
        song.swing = 0;
        song.width = 120;

        song.lanes[4].cutoff = 2400;

        song.lanes[6].soundEngine = Song.ENGINE_PLUCK;
        song.lanes[6].gain = 62;

        song.lanes[7].soundEngine = Song.ENGINE_SUPERSAW;
        song.lanes[7].gain = 65;
        song.lanes[7].detune = 65;
        song.lanes[7].release = 45;

        repeat(
                song, 0, 0, 8,
                "1000100010001000",
                118, 1
        );

        repeat(
                song, 1, 0, 8,
                "0000100000001000",
                100, 1
        );

        repeat(
                song, 2, 0, 8,
                "0010001000100010",
                82, 1
        );

        repeat(
                song, 3, 2, 8,
                "0010001000100010",
                74, 1
        );

        repeat(
                song, 4, 0, 8,
                "0010001000100010",
                104, 2
        );

        repeat(
                song, 6, 0, 8,
                "1030508030508070",
                98, 2
        );

        bar(
                song, 7, 4,
                "1000300050007000",
                110, 4
        );

        bar(
                song, 7, 5,
                "8000700050003000",
                110, 4
        );

        bar(
                song, 7, 6,
                "6000500030005000",
                110, 4
        );

        bar(
                song, 7, 7,
                "7000500030001000",
                115, 4
        );

        return song;
    }

    // =====================================================
    // EXAMPLE 3 — AUDIO STUDY
    //
    // Source: audio [music].mp3.analysis.txt
    //
    // Source duration: 205.147574 seconds
    // Source analysis frames: 8835
    // Source onset events: 502
    // Source estimated BPM: 116.680569
    // Refined onset tempo: approximately 115.95 BPM
    // Sequencer BPM: 116
    //
    // Estimated source key: A# major
    // Sequencer relative minor: G minor
    //
    // 99 bars
    // 1584 ticks
    // 4 beats per bar
    // 16 ticks per bar
    //
    // All notes are stored directly in the project.
    // No external audio or analysis file is required.
    // =====================================================

    private static Song analysis(String name) {

        Song song = blank(name);

        // Project settings.

        song.resize(99 * Song.TICKS_PER_BAR);

        song.style = 5;
        song.bpm = 116;
        song.key = 7;
        song.seed = 11595;

        // Master effects.

        song.masterGain = 85;
        song.reverb = 17;
        song.delay = 10;
        song.swing = 0;
        song.width = 108;

        // Mixer.

        int[] gains = {
                86, // Kick
                54, // Clap
                38, // Closed hat
                30, // Open hat
                66, // Bass
                37, // Inner voice
                58, // Lower pluck
                36  // Upper pluck
        };

        for (int i = 0; i < gains.length; i++) {

            song.lanes[i].gain = gains[i];
        }

        // Bass.

        song.lanes[4].cutoff = 1250;

        // Inner harmonic voice.

        song.lanes[5].name = "Inner voice";

        song.lanes[5].soundEngine =
                Song.ENGINE_ANALOG;

        song.lanes[5].waveform = 1;
        song.lanes[5].drive = 10;
        song.lanes[5].resonance = 14;
        song.lanes[5].attack = 20;

        // Lower melodic voice.

        song.lanes[6].name = "Lower pluck";

        song.lanes[6].soundEngine =
                Song.ENGINE_PLUCK;

        // Upper melodic voice.

        song.lanes[7].name = "Upper pluck";

        song.lanes[7].soundEngine =
                Song.ENGINE_PLUCK;

        song.lanes[7].detune = 12;
        song.lanes[7].sub = 0;
        song.lanes[7].attack = 3;

        // Decode embedded arrangement.

        String[] rows = SCORE.strip().split("\\R");

        if (rows.length != 99) {

            throw new IllegalStateException(
                    "Expected 99 arrangement bars."
            );
        }

        for (int b = 0; b < rows.length; b++) {

            String[] fields =
                    rows[b].trim().split("\\s+");

            if (fields.length != 5) {

                throw new IllegalStateException(
                        "Invalid arrangement at bar " + (b + 1)
                );
            }

            int energy =
                    Integer.parseInt(fields[0]);

            int velocity =
                    30 + 10 * energy;

            int start =
                    b * Song.TICKS_PER_BAR;

            // ---------------------------------------------
            // PERCUSSION
            //
            // 1 = Kick
            // 2 = Clap
            // 4 = Closed hat
            // 8 = Open hat
            // ---------------------------------------------

            for (int i = 0; i < 8; i++) {

                int mask =
                        fields[1].charAt(i) - '0';

                for (int track = 0; track < 4; track++) {

                    if ((mask & (1 << track)) != 0) {

                        put(
                                song,
                                track,
                                start + 2 * i,
                                1,
                                velocity + 7 - 10 * track,
                                1
                        );
                    }
                }
            }

            // Extracted bass pitches.

            line(
                    song,
                    4,
                    start,
                    fields[2],
                    velocity
            );

            // Extracted melodic pitches.

            line(
                    song,
                    6,
                    start,
                    fields[3],
                    velocity
            );

            // Extracted inner harmonic pitches.

            line(
                    song,
                    5,
                    start,
                    fields[4],
                    velocity
            );
        }

        return song;
    }

    // =====================================================
    // ANALYSIS SEQUENCER
    //
    // Consecutive identical pitch candidates are combined
    // into longer notes to reduce unnecessary retriggering.
    // =====================================================

    private static void line(
            Song song,
            int track,
            int start,
            String notes,
            int velocity
    ) {

        int stride =
                Song.TICKS_PER_BAR / notes.length();

        for (int i = 0; i < notes.length();) {

            int j = i + 1;

            int maximumLength =
                    track == 5 ? 4 : 2;

            while (j < notes.length()
                    && notes.charAt(j) == notes.charAt(i)
                    && j - i < maximumLength) {

                j++;
            }

            int degree =
                    notes.charAt(i) - '0';

            int lane = track == 6 && degree <= 2
                    ? 7
                    : track;

            if (degree > 0) {

                put(
                        song,
                        lane,
                        start + i * stride,
                        degree,
                        velocity,
                        (j - i) * stride
                );
            }

            i = j;
        }
    }

    // =====================================================
    // WRITE AN INDIVIDUAL NOTE
    // =====================================================

    private static void put(
            Song song,
            int track,
            int tick,
            int degree,
            int velocity,
            int gate
    ) {

        Song.Lane lane = song.lanes[track];

        lane.setStep(tick, degree, Math.clamp(velocity, 1, 127), gate);
    }

    // =====================================================
    // EMBEDDED ANALYSIS-DERIVED SCORE
    //
    // One row represents one complete bar.
    //
    // Column 1: RMS-derived energy level
    // Column 2: Percussion bitmasks
    // Column 3: Bass scale degrees
    // Column 4: Melodic scale degrees
    // Column 5: Inner harmonic scale degrees
    //
    // Pitch encoding using G natural minor:
    //
    // 0 = Rest
    // 1 = G
    // 2 = A
    // 3 = A#
    // 4 = C
    // 5 = D
    // 6 = D#
    // 7 = F
    // 8 = G, next octave
    // =====================================================

    private static final String SCORE = """
            0 00000000 00000000 15554574 1040
            0 00000000 00000030 11515577 0144
            1 00000000 00303000 44555555 4140
            0 00000000 00033000 55577507 0450
            6 00000000 00111333 65112515 0555
            4 00044444 21333333 57704773 1177
            4 04444444 23332333 47734770 7777
            4 44444404 37333733 67704773 7777
            5 44444040 77337733 47733333 4707
            4 04444444 37332733 47706770 7777
            4 44440444 37337733 47704437 7747
            4 04004444 73337733 47746400 4747
            4 44044444 23337333 47237770 7747
            7 00349430 73337333 47000000 4707
            7 50309490 33333773 34000700 7770
            7 90309030 37337733 33000700 7707
            7 20309434 37333773 33000000 7773
            6 24309434 37333773 33000703 7770
            6 90309430 37333773 07000000 7777
            7 50302430 37333773 33000700 7777
            7 90349830 37333333 33000703 7777
            7 90345830 77733373 33000000 0003
            7 90909094 73337373 07005505 3755
            7 20909020 33517111 75005100 7150
            7 94309030 13337333 05005550 5757
            7 90509450 33111311 77700550 7050
            7 90909490 13333333 05505750 3577
            7 90309030 33311111 05755550 5175
            7 90345030 11333333 55100550 5757
            7 90349030 33111111 77500510 7575
            7 90309450 13337333 55000703 5700
            7 50309430 23330373 33000700 7770
            7 50309490 73737373 33000703 0010
            7 50309830 33733333 33000000 0007
            7 90309430 03737773 33000300 0300
            7 90509030 33337733 37000700 7707
            7 90509430 37733733 33000000 0077
            7 54309030 37333373 33000700 7770
            7 90349450 37111111 33300530 0070
            7 90909052 11515151 05303033 0111
            7 50909494 11337333 72007600 0707
            7 50345430 77337773 55000000 3700
            8 90349434 03517111 03000100 0100
            8 90305052 71511111 05033333 1000
            7 54345034 71537733 33010765 0707
            7 94309434 77733333 05000000 0077
            5 44309450 00333773 05000003 0070
            6 90305490 67737733 33000000 0307
            7 90509830 37733733 33000000 0077
            7 90545430 37733733 33000700 0070
            7 90509430 73335333 33500703 0737
            8 50509430 73337073 33000003 0700
            7 50309030 77331133 33000303 0777
            7 50309850 71737773 33000003 0000
            7 50305830 77333773 33000003 0703
            7 90504030 33332333 33007550 0735
            7 90302020 33311311 57505500 7550
            7 90349030 33133333 15505550 1777
            7 90505034 73111311 55505550 5750
            7 50309030 11333333 53505555 5157
            7 90505430 73115151 05055500 5011
            7 90509430 71737733 55050550 1057
            7 90309430 23117711 77505500 7550
            7 50309830 03333773 55000003 5770
            7 90305830 77737773 33000003 0000
            6 90309430 77730773 33000700 0070
            7 54309834 37337773 33000000 0700
            6 50309430 37333773 33000700 0777
            6 90305830 37333723 33000000 7777
            7 90349430 37333773 33300703 0770
            7 90349020 73332333 33000703 0770
            7 90949444 73517111 33000300 0030
            7 94305012 71115111 03033333 1070
            7 90549454 71732333 35000755 1007
            7 90305430 53737333 56000330 0007
            7 94349454 53517511 03313370 0030
            7 50345052 15515111 05033332 0170
            7 90345430 11333773 32007760 0700
            7 54349050 37333333 56300330 7000
            5 44309034 00333733 00000703 0077
            7 50309430 73337333 33000700 0700
            7 50309454 73337773 33000703 0707
            7 90305030 73337733 03000700 0707
            7 90349830 23337333 33000700 0707
            7 90349430 23230773 33000700 7770
            6 50349434 33732773 33300703 0370
            7 54309034 27333773 33300700 0077
            7 54349054 37511511 33301377 7033
            7 90205052 11111151 05033033 7000
            7 50209450 11333333 22001660 0700
            7 90349430 03737333 55000330 3007
            7 90349434 23517551 03101101 0003
            7 90245052 71111111 05033337 1000
            7 54345034 75332333 13010760 0000
            6 54305090 37333333 55000300 0777
            2 00105410 00537733 00003700 0707
            1 40100000 37337073 33300003 7000
            0 00000000 00000000 30300000 0000
            0 00000000 00000000 00000000 0000
            """;

    // =====================================================
    // PATTERN HELPER — REPEAT BARS
    // =====================================================

    private static void repeat(
            Song song,
            int track,
            int firstBar,
            int endBar,
            String pattern,
            int velocity,
            int gate
    ) {

        for (int index = firstBar;
             index < endBar;
             index++) {

            bar(
                    song,
                    track,
                    index,
                    pattern,
                    velocity,
                    gate
            );
        }
    }

    // =====================================================
    // PATTERN HELPER — WRITE ONE BAR
    // =====================================================

    private static void bar(
            Song song,
            int track,
            int barIndex,
            String pattern,
            int velocity,
            int gate
    ) {

        if (pattern == null
                || !pattern.matches("[0-8]{16}")) {

            throw new IllegalArgumentException(
                    "A bar must contain exactly 16 digits from 0 to 8."
            );
        }

        if (track < 0
                || track >= song.lanes.length
                || barIndex < 0
                || (long) (barIndex + 1L) * Song.TICKS_PER_BAR
                > song.steps()) {

            throw new IllegalArgumentException(
                    "Example track or bar is outside the song."
            );
        }

        Song.Lane lane = song.lanes[track];

        for (int i = 0;
             i < Song.TICKS_PER_BAR;
             i++) {

            int tick =
                    barIndex * Song.TICKS_PER_BAR + i;

            int degree =
                    pattern.charAt(i) - '0';

            lane.setStep(tick, degree, degree == 0 ? 100 : velocity, degree == 0 ? 4 : gate);
        }
    }
}
