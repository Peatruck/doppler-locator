package doppler.audio;

import static doppler.audio.AudioSettings.SAMPLE_RATE;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;

/** Reads and writes 16-bit WAV files. */
public final class WavFile {
    private static final int BITS_PER_SAMPLE = 16;
    private static final int BYTES_PER_SAMPLE = BITS_PER_SAMPLE / 8;
    private static final float FULL_SCALE = 32768f;
    /** Written files are scaled so that their loudest sample has this value, a little below the limit. */
    private static final int WRITTEN_PEAK = 30000;
    /** Avoids dividing by zero in a silent recording. */
    private static final float SMALLEST_PEAK = 1e-9f;

    private WavFile() {}

    /** Reads the file as one channel at the working sample rate. */
    public static float[] read(Path file) throws IOException {
        try (AudioInputStream in = AudioSystem.getAudioInputStream(file.toFile())) {
            AudioFormat format = in.getFormat();
            if (format.getEncoding() != AudioFormat.Encoding.PCM_SIGNED
                || format.getSampleSizeInBits() != BITS_PER_SAMPLE
                || format.getSampleRate() < SAMPLE_RATE) {
                throw new IOException("Need a 16-bit PCM WAV at 1 kHz or more. Convert with: "
                    + "ffmpeg -i video.mp4 -vn -ac 1 -ar 8000 -c:a pcm_s16le clip.wav");
            }
            return Resampler.toWorkingRate(mixToMono(in.readAllBytes(), format), format.getSampleRate());
        } catch (UnsupportedAudioFileException e) {
            throw new IOException("Not a readable WAV file: " + file, e);
        }
    }

    private static float[] mixToMono(byte[] bytes, AudioFormat format) {
        int channels = format.getChannels();
        ByteBuffer samples = ByteBuffer.wrap(bytes)
            .order(format.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
        float[] mono = new float[bytes.length / (BYTES_PER_SAMPLE * channels)];
        for (int i = 0; i < mono.length; i++) {
            float sum = 0;
            for (int channel = 0; channel < channels; channel++) {
                sum += samples.getShort();
            }
            mono[i] = sum / (FULL_SCALE * channels);
        }
        return mono;
    }

    /** Writes samples at the working rate, scaled to near full volume. */
    public static void write(Path file, float[] samples) throws IOException {
        float peak = SMALLEST_PEAK;
        for (float sample : samples) {
            peak = Math.max(peak, Math.abs(sample));
        }
        ByteBuffer bytes = ByteBuffer.allocate(samples.length * BYTES_PER_SAMPLE).order(ByteOrder.LITTLE_ENDIAN);
        for (float sample : samples) {
            bytes.putShort((short) Math.round(sample / peak * WRITTEN_PEAK));
        }
        AudioFormat format = new AudioFormat(SAMPLE_RATE, BITS_PER_SAMPLE, 1, true, false);
        var stream = new AudioInputStream(new ByteArrayInputStream(bytes.array()), format, samples.length);
        AudioSystem.write(stream, AudioFileFormat.Type.WAVE, file.toFile());
    }
}
