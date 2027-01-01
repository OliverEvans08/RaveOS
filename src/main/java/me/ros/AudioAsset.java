package me.ros;

import javax.sound.sampled.*;
import ws.schild.jave.Encoder;
import ws.schild.jave.MultimediaObject;
import ws.schild.jave.encode.ArgType;
import ws.schild.jave.encode.AudioAttributes;
import ws.schild.jave.encode.EncodingAttributes;
import ws.schild.jave.encode.ValueArgument;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Converts imported audio to self-contained, fixed-rate PCM assets. Long
 * recordings are mapped read-only, never expanded into the instrument bank. */
final class AudioAsset {
    static final int MAX_FRAMES = Audio.RATE * 60 * 30;
    // Instrument samples are independent of arrangement length. Retain the
    // existing library-wide ceiling (256 bars at the minimum supported BPM).
    static final int LIBRARY_FRAMES = (int) ((long) Project.MAX * Audio.RATE / Project.PPQ);
    private static final int HEADER = 44;

    static int projectFrames(Song song, int at) {
        if (at < 0 || at >= song.lengthPPQ) return 0;
        return (int) (AudioTrack.frames(song.lengthPPQ, song.bpm) - AudioTrack.frames(at, song.bpm));
    }
    static String duration(int frames) {
        return String.format(Locale.ROOT, "%.3f seconds", frames / (double) Audio.RATE);
    }
    static IOException tooLong(int maxFrames) {
        return new Limit("Audio exceeds the supported import duration (" + duration(maxFrames)
            + "). Choose a shorter file.");
    }
    /** Import a linear recording, not an instrument. The current song length
     * is deliberately not a decoding limit: the editor can extend it afterwards. */
    static int audioTrack(Path source, Path target, int at, int bpm) throws IOException {
        if (at < 0 || at >= Project.MAX || bpm < 60 || bpm > 220)
        throw new IllegalArgumentException("Invalid audio track placement");
        int limit = (int) Math.min(MAX_FRAMES,
            AudioTrack.frames(Project.MAX, bpm) - AudioTrack.frames(at, bpm));
        if (limit < 1) throw new IOException("No room for audio at this position");
        try {
            return convert(source, target, limit);
        } catch (Limit e) {
            throw new IOException("Recording exceeds the 256-bar project limit at " + bpm
                + " BPM (" + duration(limit) + " available). Lower the BPM, import earlier or choose a shorter recording.", e);
        }
    }
    private static final AudioFormat PCM24 = new AudioFormat(Audio.RATE, 24, 2, true, false);
    final ByteBuffer data;
    final int frames;
    private final int stride;
    private record Header(int frames, int stride) {}
    private AudioAsset(ByteBuffer data, Header h) {
        this.data = data;
        frames = h.frames();
        stride = h.stride();
    }

    static int inspect(Path file) throws IOException {
        return inspectHeader(file).frames();
    }
    private static Header inspectHeader(Path file) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("Missing audio asset: " + file);
        try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "r")) {
            if (f.length() < HEADER || f.readInt() != 0x52494646) throw new IOException("Invalid backing WAV");
            long riff = Integer.toUnsignedLong(Integer.reverseBytes(f.readInt()));
            if (f.readInt() != 0x57415645 || f.readInt() != 0x666d7420 || Integer.reverseBytes(f.readInt()) != 16
                || Short.reverseBytes(f.readShort()) != 1 || Short.reverseBytes(f.readShort()) != 2
                || Integer.reverseBytes(f.readInt()) != Audio.RATE) throw new IOException("Invalid backing PCM format");
            int byteRate = Integer.reverseBytes(f.readInt()), stride = Short.reverseBytes(f.readShort()), bits = Short.reverseBytes(f.readShort());
            if ((bits != 16 && bits != 24) || stride != bits / 4 || byteRate != Audio.RATE * stride
                || f.readInt() != 0x64617461) throw new IOException("Invalid backing PCM format");
            long bytes = Integer.toUnsignedLong(Integer.reverseBytes(f.readInt()));
            if (bytes < stride || bytes % stride != 0 || bytes / stride > MAX_FRAMES || bytes + HEADER != f.length() || riff != bytes + 36)
            throw new IOException("Invalid backing WAV length");
            return new Header((int)(bytes / stride), stride);
        }
    }
    static AudioAsset open(Path file) throws IOException {
        Header h = inspectHeader(file);
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
            return new AudioAsset(ch.map(FileChannel.MapMode.READ_ONLY, HEADER, h.frames() * (long)h.stride()).order(ByteOrder.LITTLE_ENDIAN), h);
        }
    }
    private float sample(int index) {
        if (stride == 4) return data.getShort(index) / 32768f;
        int x = (data.get(index) & 255) | ((data.get(index + 1) & 255) << 8) | (data.get(index + 2) << 16);
        return x / 8388608f;
    }
    float left(int frame) {
        return sample(frame * stride);
    }
    float right(int frame) {
        return sample(frame * stride + stride / 2);
    }

    /** Preserve native PCM for existing sampler-sized WAVs; use mapped,
     * canonical PCM for larger recordings or other formats. */
    static void instrument(Path source, Path target, int maxFrames) throws IOException {
        if (maxFrames < 1 || maxFrames > MAX_FRAMES) throw new IllegalArgumentException("Invalid audio frame limit");
        checkInterrupted();
        if (!Files.isRegularFile(source, NOFOLLOW_LINKS)) throw new IOException("Invalid audio file");
        if (Files.exists(target, NOFOLLOW_LINKS)) throw new IOException("Audio asset already exists");
        boolean nativeWav = false;
        if (source.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".wav")) {
            int canonical = 0;
            try {
                canonical = inspect(source);
            } catch (IOException ignored) {}
            if (canonical > 0) {
                if (canonical > maxFrames) throw tooLong(maxFrames);
                nativeWav = true;
            } else {
                try (AudioInputStream in = AudioSystem.getAudioInputStream(source.toFile())) {
                    AudioFormat f = in.getFormat();
                    long n = in.getFrameLength();
                    double rate = f.getSampleRate();
                    int channels = f.getChannels();
                    boolean pcm = AudioFormat.Encoding.PCM_SIGNED.equals(f.getEncoding())
                    || AudioFormat.Encoding.PCM_UNSIGNED.equals(f.getEncoding())
                    || AudioFormat.Encoding.PCM_FLOAT.equals(f.getEncoding());
                    if (pcm && n > 0 && Double.isFinite(rate) && rate >= 8000 && rate <= 192000) {
                        if (Math.round(n * (double) Audio.RATE / rate) > maxFrames) throw tooLong(maxFrames);
                        if (channels >= 1 && channels <= 2
                            && n <= Audio.HEAP_CLIP_BYTES / (channels * Float.BYTES)
                            && Files.size(source) <= 64L * 1024 * 1024) {
                            Audio.Clip clip = Audio.load(source, null);
                            if (Math.round(clip.size() * (double) Audio.RATE / clip.rate()) > maxFrames)
                            throw tooLong(maxFrames);
                            nativeWav = true;
                        }
                    }
                } catch (Limit e) {
                    throw e;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                } catch (InterruptedIOException e) {
                    throw e;
                } catch (Exception ignored) {
                    /* Try general decoder. */
                }
            }
        }
        if (nativeWav) {
            Path temp = Files.createTempFile(target.getParent(), "sample-", ".tmp");
            try {
                Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING, NOFOLLOW_LINKS);
                checkInterrupted();
                Files.move(temp, target);
                return;
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        // Retain the original sampler conversion policy; backing stems use 24 bit.
        convert(source, target, maxFrames, Audio.OUTPUT);
    }
    static int convert(Path source, Path target, int maxFrames) throws IOException {
        return convert(source, target, maxFrames, PCM24);
    }
    private static int convert(Path source, Path target, int maxFrames, AudioFormat pcmFormat) throws IOException {
        if (maxFrames < 1 || maxFrames > MAX_FRAMES) throw new IllegalArgumentException("Invalid audio frame limit");
        checkInterrupted();
        if (!Files.isRegularFile(source, NOFOLLOW_LINKS)) throw new IOException("Choose a regular audio file");
        if (Files.exists(target, NOFOLLOW_LINKS)) throw new IOException("Audio asset already exists");
        Path temp = Files.createTempFile(target.getParent(), "audio-", ".tmp");
        try {
            int frames;
            try {
                frames = javaDecode(source, temp, maxFrames, pcmFormat);
            } catch (Limit e) {
                throw e;
            } catch (InterruptedIOException e) {
                throw e;
            } catch (Exception nativeError) {
                try {
                    frames = javeDecode(source, temp, maxFrames, pcmFormat);
                } catch (IOException e) {
                    e.addSuppressed(nativeError);
                    throw e;
                }
            }
            checkInterrupted();
            if (frames != inspect(temp)) throw new IOException("Audio conversion failed validation");
            Files.move(temp, target);
            return frames;
        } finally {
            Files.deleteIfExists(temp);
        }
    }
    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Audio import cancelled");
    }

    private static int javaDecode(Path source, Path temp, int maxFrames, AudioFormat pcmFormat) throws Exception {
        try (AudioInputStream in = AudioSystem.getAudioInputStream(source.toFile())) {
            AudioFormat sourceFormat = in.getFormat();
            if (pcmFormat.matches(sourceFormat)) return write(in, temp, maxFrames, 0, pcmFormat);
            int limit = maxFrames, padding = 0;
            double rate = sourceFormat.getSampleRate();
            long declared = in.getFrameLength();
            boolean nativePCM = AudioFormat.Encoding.PCM_SIGNED.equals(sourceFormat.getEncoding())
            || AudioFormat.Encoding.PCM_UNSIGNED.equals(sourceFormat.getEncoding())
            || AudioFormat.Encoding.PCM_FLOAT.equals(sourceFormat.getEncoding());
            if (nativePCM && declared > 0 && Double.isFinite(rate) && rate >= 8000 && rate <= 192000) {
                long expected = Math.round(declared * (double) Audio.RATE / rate);
                if (expected > maxFrames) throw tooLong(maxFrames);
                if (rate != Audio.RATE && expected > 0) {
                    // Java Sound's resampler can emit filter padding beyond the
                    // declared PCM duration. Discard only that bounded padding,
                    // never any source audio beyond the project's duration.
                    limit = (int) expected;
                    padding = (int) Math.ceil(128 * Math.max(1, Audio.RATE / rate));
                }
            }
            try (AudioInputStream pcm = AudioSystem.getAudioInputStream(pcmFormat, in)) {
                return write(pcm, temp, limit, padding, pcmFormat);
            }
        }
    }

    /** JAVE2 locates its bundled native encoder. RaveOS never launches or
     * locates an executable itself. The intermediate WAV may have additional
     * RIFF chunks, so read its PCM and rewrite our canonical 44-byte header. */
    private static int javeDecode(Path source, Path temp, int maxFrames, AudioFormat pcmFormat) throws IOException {
        checkInterrupted();
        Path decoded = Files.createTempFile(temp.getParent(), "audio-decode-", ".wav");
        try {
            AudioAttributes audio = new AudioAttributes();
            audio.setCodec(pcmFormat.getSampleSizeInBits() == 24 ? "pcm_s24le" : "pcm_s16le");
            audio.setChannels(2);
            audio.setSamplingRate(Audio.RATE);

            EncodingAttributes attributes = new EncodingAttributes();
            attributes.setOutputFormat("wav");
            attributes.setAudioAttributes(audio);
            // Decode slightly beyond the permitted duration. The PCM writer
            // rejects excessive frame counts rather than silently truncating.
            // The extra second also avoids float rounding at the exact limit.
            attributes.setDuration(maxFrames / (float) Audio.RATE + 1.0f);

            try {
                MultimediaObject input = new MultimediaObject(source.toAbsolutePath().toFile());
                // Skip JAVE2's second, unrestricted metadata-probe invocation.
                input.setReadURLOnce(true);
                new Encoder().encode(List.of(input), decoded.toFile(), attributes, null, List.of(
                    new ValueArgument(ArgType.INFILE, "-protocol_whitelist",
                    ignored -> Optional.of("file,pipe,crypto,data")),
                    new ValueArgument(ArgType.OUTFILE, "-map",
                    ignored -> Optional.of("0:a:0"))));
            } catch (Exception | LinkageError e) {
                checkInterrupted();
                throw new IOException("JAVE2 could not decode this audio file. Check the file and bundled native dependencies.", e);
            }
            checkInterrupted();
            try (AudioInputStream pcm = AudioSystem.getAudioInputStream(decoded.toFile())) {
                if (!pcmFormat.matches(pcm.getFormat())) throw new IOException("JAVE2 returned an unexpected PCM format");
                return write(pcm, temp, maxFrames, 0, pcmFormat);
            } catch (UnsupportedAudioFileException e) {
                throw new IOException("JAVE2 did not produce a readable PCM WAV", e);
            }
        } finally {
            Files.deleteIfExists(decoded);
        }
    }
    private static final class Limit extends IOException {
        Limit(String message) {
            super(message);
        }
    }
    private static int write(InputStream in, Path temp, int maxFrames, int padding, AudioFormat format) throws IOException {
        checkInterrupted();
        int stride = format.getFrameSize();
        try (RandomAccessFile out = new RandomAccessFile(temp.toFile(), "rw")) {
            out.setLength(0);
            out.write(new byte[HEADER]);
            byte[] buf = new byte[65536 / stride * stride];
            long bytes = 0, decoded = 0;
            long allowed = maxFrames * (long)stride;
            for (int n; (n = in.read(buf)) != -1;) {
                checkInterrupted();
                if (n == 0) continue;
                if (n % stride != 0) throw new IOException("Incomplete PCM frame");
                decoded += n;
                if (decoded > allowed + padding * (long)stride) {
                    if (padding > 0) throw new IOException("Unexpected resampler output length");
                    throw tooLong(maxFrames);
                }
                int used = (int) Math.min(n, allowed - bytes);
                if (used > 0) {
                    out.write(buf, 0, used);
                    bytes += used;
                }
            }
            if (bytes == 0 || bytes % stride != 0) throw new IOException("Empty or incomplete audio");
            out.seek(0);
            out.writeBytes("RIFF");
            out.writeInt(Integer.reverseBytes((int) bytes + 36));
            out.writeBytes("WAVEfmt ");
            out.writeInt(Integer.reverseBytes(16));
            out.writeShort(Short.reverseBytes((short) 1));
            out.writeShort(Short.reverseBytes((short) 2));
            out.writeInt(Integer.reverseBytes(Audio.RATE));
            out.writeInt(Integer.reverseBytes(Audio.RATE * stride));
            out.writeShort(Short.reverseBytes((short) stride));
            out.writeShort(Short.reverseBytes((short) format.getSampleSizeInBits()));
            out.writeBytes("data");
            out.writeInt(Integer.reverseBytes((int) bytes));
            return (int) (bytes / stride);
        }
    }
}
