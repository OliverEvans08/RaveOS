package me.ros;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.IntConsumer;

import static java.lang.Math.*;

final class Audio {

    static final int RATE = 44100;
    static final int LIMIT = RATE * 10;

    static final AudioFormat OUTPUT =
            new AudioFormat(RATE, 16, 2, true, false);

    private static final int BLOCK = 256;
    private static final int DEVICE_BUFFER = 65536;
    private static final long MAX_RIFF = 0xffffffffL - 36;

    private static final AtomicReference<AtomicBoolean> FIXED =
            new AtomicReference<>();

    private static final AtomicReference<Live> OWNER =
            new AtomicReference<>();

    private static final Object PLAY_LOCK = new Object();

    private static final Meter SILENT =
            new Meter(0, 0, 0);

    private Audio() {}

    record Meter(
            double peak,
            double rms,
            double reduction
    ) {}

    interface Sink {
        void write(byte[] data, int length) throws IOException;
    }

    record Clip(float[] l, float[] r, double rate) {

        int size() {
            return l.length;
        }

        long bytes() {
            return (long) size()
                    * Float.BYTES
                    * (l == r ? 1 : 2);
        }
    }

    static Meter meter() {
        Live l = OWNER.get();
        return l == null ? SILENT : l.meter;
    }

    static void check(AtomicBoolean c)
            throws InterruptedException {

        if (Thread.currentThread().isInterrupted()
                || c != null && c.get()) {

            throw new InterruptedException(
                    "Audio operation cancelled."
            );
        }
    }

    static double saw(double p) {
        return 2 * (p - floor(p)) - 1;
    }

    // =====================================================
    // SAMPLE DECODING
    // =====================================================

    static float[] read(Path path) throws Exception {

        Clip c = load(path, null);
        float[] m = new float[c.size()];

        for (int i = 0; i < m.length; i++) {

            if ((i & 1023) == 0) {
                check(null);
            }

            m[i] = (c.l[i] + c.r[i]) * .5f;
        }

        return m;
    }

    static Clip load(
            Path path,
            AtomicBoolean cancel
    ) throws Exception {

        check(cancel);

        try (AudioInputStream in =
                     AudioSystem.getAudioInputStream(
                             path.toFile()
                     )) {

            AudioFormat f = in.getFormat();

            int ch = f.getChannels();
            int bits = f.getSampleSizeInBits();
            int stride = f.getFrameSize();

            double rate = f.getSampleRate();

            boolean fl =
                    AudioFormat.Encoding.PCM_FLOAT.equals(
                            f.getEncoding()
                    );

            boolean sg =
                    AudioFormat.Encoding.PCM_SIGNED.equals(
                            f.getEncoding()
                    );

            boolean un =
                    AudioFormat.Encoding.PCM_UNSIGNED.equals(
                            f.getEncoding()
                    );

            if (ch < 1
                    || ch > 2
                    || !Double.isFinite(rate)
                    || rate < 8000
                    || rate > 192000) {

                throw new IOException(
                        "Use mono/stereo PCM at 8–192 kHz."
                );
            }

            if (!(fl && (bits == 32 || bits == 64))
                    && !((sg || un)
                    && (bits == 8
                    || bits == 16
                    || bits == 24
                    || bits == 32))) {

                throw new IOException(
                        "Unsupported PCM encoding."
                );
            }

            int bytes = bits / 8;

            if (stride != bytes * ch) {
                throw new IOException(
                        "Unsupported PCM frame layout."
                );
            }

            int maxFrames = (int) (rate * 10);
            int limit = (maxFrames + 1) * stride;

            long declared = in.getFrameLength();

            if (declared > maxFrames) {
                throw new IOException(
                        "Audio exceeds 10 seconds."
                );
            }

            byte[] buffer =
                    new byte[65536 / stride * stride];

            ByteArrayOutputStream data =
                    new ByteArrayOutputStream(
                            min(limit, buffer.length)
                    );

            while (data.size() < limit) {

                check(cancel);

                int n = in.read(
                        buffer,
                        0,
                        min(
                                buffer.length,
                                limit - data.size()
                        )
                );

                if (n < 0) {
                    break;
                }

                if (n == 0 || n % stride != 0) {
                    throw new IOException(
                            "Invalid PCM frame data."
                    );
                }

                data.write(buffer, 0, n);
            }

            byte[] raw = data.toByteArray();

            int n = raw.length / stride;

            if (n < 1
                    || n > maxFrames
                    || raw.length % stride != 0
                    || declared >= 0 && n != declared) {

                throw new IOException(
                        "Choose a complete, non-empty PCM "
                                + "file up to 10 seconds."
                );
            }

            boolean big = f.isBigEndian();
            double peak = 1;

            if (fl) {

                for (int i = 0; i < raw.length; i += bytes) {

                    if ((i / bytes & 1023) == 0) {
                        check(cancel);
                    }

                    peak = max(
                            peak,
                            abs(decode(
                                    raw, i, bytes,
                                    big, true, sg
                            ))
                    );
                }
            }

            float[] l = new float[n];
            float[] r = ch == 1 ? l : new float[n];

            for (int i = 0; i < n; i++) {

                if ((i & 1023) == 0) {
                    check(cancel);
                }

                l[i] = (float) (
                        decode(
                                raw,
                                i * stride,
                                bytes,
                                big,
                                fl,
                                sg
                        ) / peak
                );

                if (ch == 2) {

                    r[i] = (float) (
                            decode(
                                    raw,
                                    i * stride + bytes,
                                    bytes,
                                    big,
                                    fl,
                                    sg
                            ) / peak
                    );
                }
            }

            return new Clip(l, r, rate);

        } catch (UnsupportedAudioFileException e) {

            throw new IOException(
                    "Unsupported audio file.",
                    e
            );
        }
    }

    private static double decode(
            byte[] b,
            int p,
            int n,
            boolean big,
            boolean fl,
            boolean sg
    ) {

        long v = 0;

        for (int i = 0; i < n; i++) {

            v = (v << 8)
                    | (b[p + (big ? i : n - i - 1)]
                    & 255L);
        }

        if (fl) {

            double x = n == 4
                    ? Float.intBitsToFloat((int) v)
                    : Double.longBitsToDouble(v);

            return Double.isFinite(x) ? x : 0;
        }

        long half = 1L << (8 * n - 1);

        if (sg && (v & half) != 0) {
            v -= 2 * half;
        }

        if (!sg) {
            v -= half;
        }

        return v / (double) half;
    }

    // =====================================================
    // CONTINUOUS AUDIO RENDERING
    // =====================================================

    private static long fixed(
            Song s,
            Path dir,
            boolean loop,
            Sink sink,
            int bits,
            AtomicBoolean cancel,
            IntConsumer position
    ) throws Exception {

        check(cancel);

        Workspace.validate(s);

        RaveMixer m =
                new RaveMixer(s, dir, cancel);

        int frameSize = bits / 4;

        byte[] bytes =
                new byte[BLOCK * frameSize];

        long total = 0;

        do {

            for (int tick = 0;
                 tick < s.steps();
                 tick++) {

                check(cancel);

                if (position != null) {
                    position.accept(tick);
                }

                int remaining = m.window(tick * Project.STEP);

                while (remaining > 0) {

                    check(cancel);

                    int n = min(BLOCK, remaining);

                    m.mix(n, bytes, bits, -1);

                    sink.write(
                            bytes,
                            n * frameSize
                    );

                    total += n;
                    remaining -= n;
                }
            }

        } while (loop);

        // Continue processing instruments and shared
        // effects after the final sequencer event.

        for (int tail = m.tail(); tail > 0;) {

            check(cancel);

            int n = min(BLOCK, tail);

            m.mix(n, bytes, bits, tail);

            sink.write(
                    bytes,
                    n * frameSize
            );

            tail -= n;
            total += n;
        }

        return total;
    }

    static void render(
            Song s,
            Path dir,
            boolean loop,
            Sink sink,
            IntConsumer position
    ) throws Exception {

        fixed(
                s,
                dir,
                loop,
                sink,
                16,
                null,
                position
        );
    }

    // =====================================================
    // 24-BIT WAV EXPORT
    // =====================================================

    static void export(
            Song s,
            Path dir,
            Path target,
            IntConsumer position
    ) throws Exception {

        check(null);

        Workspace.validate(s);

        target = target.toAbsolutePath().normalize();

        Path temp = Files.createTempFile(
                target.getParent(),
                "rave-mix-",
                ".tmp"
        );

        try {

            long frames;

            try (OutputStream out =
                         new BufferedOutputStream(
                                 Files.newOutputStream(temp)
                         )) {

                header(out, 0);

                long[] written = {0};

                frames = fixed(
                        s,
                        dir,
                        false,

                        (b, n) -> {

                            if (written[0] + n > MAX_RIFF) {

                                throw new IOException(
                                        "WAV exceeds RIFF size limit."
                                );
                            }

                            out.write(b, 0, n);
                            written[0] += n;
                        },

                        24,
                        null,
                        position
                );
            }

            long size = frames * 6;

            try (RandomAccessFile f =
                         new RandomAccessFile(
                                 temp.toFile(),
                                 "rw"
                         )) {

                f.seek(4);

                f.writeInt(
                        Integer.reverseBytes(
                                (int) (size + 36)
                        )
                );

                f.seek(40);

                f.writeInt(
                        Integer.reverseBytes(
                                (int) size
                        )
                );

                f.getFD().sync();
            }

            check(null);

            Workspace.replace(temp, target);

        } finally {

            Files.deleteIfExists(temp);
        }
    }

    private static void header(
            OutputStream o,
            long size
    ) throws IOException {

        o.write(
                "RIFF".getBytes(
                        StandardCharsets.US_ASCII
                )
        );

        le(o, size + 36, 4);

        o.write(
                "WAVEfmt ".getBytes(
                        StandardCharsets.US_ASCII
                )
        );

        le(o, 16, 4);
        le(o, 1, 2);
        le(o, 2, 2);
        le(o, RATE, 4);
        le(o, RATE * 6, 4);
        le(o, 6, 2);
        le(o, 24, 2);

        o.write(
                "data".getBytes(
                        StandardCharsets.US_ASCII
                )
        );

        le(o, size, 4);
    }

    private static void le(
            OutputStream o,
            long n,
            int bytes
    ) throws IOException {

        for (int i = 0; i < bytes; i++) {

            o.write(
                    (int) (n >>> (8 * i)) & 255
            );
        }
    }

    // =====================================================
    // AUDIO DEVICE MANAGEMENT
    // =====================================================

    private static void close(SourceDataLine line) {

        if (line == null) {
            return;
        }

        try {
            line.stop();
        } catch (RuntimeException ignored) {}

        try {
            line.flush();
        } catch (RuntimeException ignored) {}

        try {
            line.close();
        } catch (RuntimeException ignored) {}
    }

    static void stopPlayback() {

        AtomicBoolean c = FIXED.get();

        if (c != null) {
            c.set(true);
        }

        Live l = OWNER.get();

        if (l != null) {
            l.stop();
        }
    }

    private static final class Device {

        final SourceDataLine line;
        final int warmup;

        int queued;
        boolean started;

        Device(SourceDataLine line) {

            this.line = line;

            warmup = max(
                    4,
                    min(
                            DEVICE_BUFFER / 2,
                            line.getBufferSize() / 2
                    ) / 4 * 4
            );
        }

        void reset() {

            queued = 0;
            started = false;
        }

        void start() {

            if (!started) {

                line.start();
                started = true;
            }
        }

        void write(
                byte[] b,
                int length,
                AtomicBoolean cancel
        ) throws Exception {

            for (int offset = 0; offset < length;) {

                check(cancel);

                if (!line.isOpen()) {

                    throw new IOException(
                            "Audio device closed."
                    );
                }

                int count = min(
                        length - offset,
                        line.available() / 4 * 4
                );

                if (count <= 0) {

                    start();

                    Thread.sleep(1);

                    continue;
                }

                int n = line.write(
                        b,
                        offset,
                        count
                );

                if (n <= 0 || n % 4 != 0) {

                    throw new IOException(
                            "Audio device stopped accepting data."
                    );
                }

                offset += n;

                if (!started) {

                    queued += n;

                    if (queued >= warmup) {
                        start();
                    }
                }
            }
        }

        void finish(
                long end,
                AtomicBoolean cancel
        ) throws Exception {

            start();

            while (line.getLongFramePosition() < end) {

                check(cancel);

                if (!line.isOpen()) {

                    throw new IOException(
                            "Audio device closed."
                    );
                }

                Thread.sleep(5);
            }
        }
    }

    // =====================================================
    // FIXED PLAYBACK
    // =====================================================

    static void play(
            Song s,
            Path dir,
            boolean loop,
            IntConsumer position
    ) throws Exception {

        play(
                s,
                dir,
                loop,
                new AtomicBoolean(),
                position
        );
    }

    static void play(
            Song s,
            Path dir,
            boolean loop,
            AtomicBoolean cancel,
            IntConsumer position
    ) throws Exception {

        Objects.requireNonNull(cancel);

        synchronized (PLAY_LOCK) {

            if (OWNER.get() != null
                    || !FIXED.compareAndSet(null, cancel)) {

                throw new IOException(
                        "Another playback is active."
                );
            }
        }

        SourceDataLine line = null;

        try {

            check(cancel);

            line = AudioSystem.getSourceDataLine(OUTPUT);

            line.open(
                    OUTPUT,
                    DEVICE_BUFFER
            );

            Device device = new Device(line);

            long start = line.getLongFramePosition();

            long frames = fixed(
                    s,
                    dir,
                    loop,

                    (b, n) -> {

                        try {

                            device.write(
                                    b, n, cancel
                            );

                        } catch (InterruptedException e) {

                            Thread.currentThread().interrupt();

                            throw new IOException(e);

                        } catch (Exception e) {

                            throw new IOException(e);
                        }
                    },

                    16,
                    cancel,
                    position
            );

            device.finish(
                    start + frames,
                    cancel
            );

        } finally {

            close(line);

            FIXED.compareAndSet(
                    cancel,
                    null
            );
        }
    }

    // =====================================================
    // LIVE STUDIO TRANSPORT
    // =====================================================

    static final class Live {

        private record State(
                Song song,
                long layout
        ) {}

        private record Seek(
                long serial,
                int tick
        ) {}

        private record Marker(
                long frame,
                int tick
        ) {}

        private volatile State state;

        private volatile Seek request;
        private volatile Seek audible;

        private volatile boolean loop;

        private final AtomicBoolean cancel;

        private volatile Meter meter = SILENT;

        Live(
                Song snapshot,
                boolean loop,
                int start,
                AtomicBoolean cancel
        ) {

            state = new State(
                    snapshot,
                    0
            );

            this.loop = loop;

            this.cancel =
                    Objects.requireNonNull(cancel);

            request = audible = new Seek(
                    0,
                    tick(snapshot, start)
            );
        }

        private static int tick(
                Song s,
                int t
        ) {

            return max(
                    0,
                    min(
                            s.steps() - 1,
                            t
                    )
            );
        }

        synchronized void update(
                Song snapshot,
                boolean structure
        ) {

            state = new State(
                    snapshot,
                    state.layout + (structure ? 1 : 0)
            );
        }

        void setLoop(boolean value) {
            loop = value;
        }

        synchronized void seek(int t) {

            request = new Seek(
                    request.serial + 1,
                    tick(state.song, t)
            );
        }

        int position() {

            Seek a = audible;
            Seek r = request;

            return tick(
                    state.song,
                    a.serial == r.serial
                            ? a.tick
                            : r.tick
            );
        }

        void stop() {
            cancel.set(true);
        }

        void run(Path dir) throws Exception {

            check(cancel);

            synchronized (PLAY_LOCK) {

                if (FIXED.get() != null
                        || !OWNER.compareAndSet(null, this)) {

                    throw new IOException(
                            "Another live playback is active."
                    );
                }
            }

            SourceDataLine out = null;

            try {

                out = AudioSystem.getSourceDataLine(OUTPUT);

                out.open(
                        OUTPUT,
                        DEVICE_BUFFER
                );

                Device device =
                        new Device(out);

                ArrayDeque<Marker> markers =
                        new ArrayDeque<>();

                byte[] bytes =
                        new byte[BLOCK * 4];

                State applied = null;

                RaveMixer m = null;

                long serial = -1;

                long submitted =
                        out.getLongFramePosition();

                int next = 0;
                int remaining = 0;
                int tail = -1;

                double peak = 0;
                double rms = 0;
                double reduction = 0;

                while (true) {

                    check(cancel);

                    State now = state;
                    Seek want = request;

                    // =====================================
                    // SEEK
                    // =====================================

                    if (serial != want.serial) {

                        out.stop();
                        out.flush();

                        device.reset();
                        markers.clear();

                        Workspace.validate(now.song);

                        m = new RaveMixer(
                                now.song,
                                dir,
                                cancel
                        );

                        submitted =
                                out.getLongFramePosition();

                        applied = now;
                        serial = want.serial;

                        next = tick(
                                now.song,
                                want.tick
                        );

                        remaining = 0;
                        tail = -1;

                        audible = new Seek(
                                serial,
                                next
                        );

                        peak = rms = reduction = 0;

                        meter = SILENT;

                        if (request.serial != serial) {
                            continue;
                        }

                    } else if (applied != now) {

                        Workspace.validate(now.song);

                        m.sync(
                                now.song,
                                applied.layout != now.layout
                        );

                        applied = now;
                    }

                    Song s = applied.song;

                    long played =
                            out.getLongFramePosition();

                    while (!markers.isEmpty()
                            && markers.peekFirst().frame
                            <= played) {

                        audible = new Seek(
                                serial,
                                markers.removeFirst().tick
                        );
                    }

                    // =====================================
                    // LOOP AND ARRANGEMENT
                    // =====================================

                    if (tail >= 0
                            && (loop
                            || next < s.steps())) {

                        if (next >= s.steps()) {
                            next = 0;
                        }

                        tail = -1;
                    }

                    if (remaining == 0 && tail < 0) {

                        if (next >= s.steps()) {

                            if (loop) {
                                next = 0;
                            } else {
                                tail = m.tail();
                            }
                        }

                        if (tail < 0) {

                            remaining =
                                    m.window(next * Project.STEP);

                            markers.addLast(
                                    new Marker(
                                            submitted,
                                            next++
                                    )
                            );
                        }
                    }

                    // =====================================
                    // FINISH PLAYBACK
                    // =====================================

                    if (tail == 0) {

                        device.start();

                        if (out.getLongFramePosition()
                                < submitted) {

                            if (!out.isOpen()) {

                                throw new IOException(
                                        "Audio device closed."
                                );
                            }

                            Thread.sleep(5);

                            continue;
                        }

                        break;
                    }

                    // =====================================
                    // RENDER CONTINUOUS AUDIO
                    // =====================================

                    int n = min(
                            BLOCK,
                            tail >= 0 ? tail : remaining
                    );

                    m.mix(
                            n,
                            bytes,
                            16,
                            tail
                    );

                    if (request.serial != serial) {
                        continue;
                    }

                    device.write(
                            bytes,
                            n * 4,
                            cancel
                    );

                    submitted += n;

                    if (tail >= 0) {
                        tail -= n;
                    } else {
                        remaining -= n;
                    }

                    // =====================================
                    // METERING
                    // =====================================

                    double hold =
                            exp(-n / (RATE * .35));

                    peak = max(
                            m.meter.peak,
                            peak * hold
                    );

                    reduction = max(
                            m.meter.reduction,
                            reduction * hold
                    );

                    rms = sqrt(
                            rms * rms * hold
                                    + m.meter.rms
                                    * m.meter.rms
                                    * (1 - hold)
                    );

                    meter = new Meter(
                            peak,
                            rms,
                            reduction
                    );
                }

            } finally {

                meter = SILENT;

                close(out);

                OWNER.compareAndSet(
                        this,
                        null
                );
            }
        }
    }
}
