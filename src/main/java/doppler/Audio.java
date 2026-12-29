package doppler;

import java.io.*;
import java.nio.file.Path;
import javax.sound.sampled.*;

/** Mono audio reduced to 1 kHz, which covers the propeller tones used here. */
final class Audio {
    static final int RATE = 1000;

    static float[] readWav(Path file) throws IOException {
        try (AudioInputStream in = AudioSystem.getAudioInputStream(file.toFile())) {
            AudioFormat f = in.getFormat();
            if (f.getEncoding() != AudioFormat.Encoding.PCM_SIGNED || f.getSampleSizeInBits() != 16 || f.getSampleRate() < RATE)
                throw new IOException("Need a 16-bit PCM WAV at 1 kHz or more. Convert with: "
                    + "ffmpeg -i video.mp4 -vn -ac 1 -ar 8000 -c:a pcm_s16le clip.wav");
            byte[] b = in.readAllBytes();
            int ch = f.getChannels(), n = b.length / (2 * ch);
            float[] x = new float[n];
            for (int i = 0; i < n; i++) {
                float sum = 0;
                for (int c = 0; c < ch; c++) {
                    int k = 2 * (i * ch + c);
                    int hi = f.isBigEndian() ? b[k] : b[k + 1], lo = f.isBigEndian() ? b[k + 1] : b[k];
                    sum += (short) (hi << 8 | lo & 255);
                }
                x[i] = sum / (32768f * ch);
            }
            return resample(x, f.getSampleRate());
        } catch (UnsupportedAudioFileException e) {
            throw new IOException("Not a readable WAV file: " + file, e);
        }
    }

    /** Windowed-sinc low-pass and resample, so higher frequencies do not fold onto the propeller tones. */
    static float[] resample(float[] x, double rate) {
        if (rate == RATE) return x;
        double step = rate / RATE, cut = 0.9 / step, half = 24 * step;
        // Common rates (8, 48 kHz) divide exactly, so every output sample shares one set of filter weights.
        float[] shared = step == Math.rint(step) ? new float[2 * (int) half + 1] : null;
        if (shared != null) for (int k = 0; k < shared.length; k++) shared[k] = (float) weight(k - half, cut, half);
        float[] y = new float[(int) (x.length / step)];
        java.util.stream.IntStream.range(0, y.length).parallel().forEach(i -> {
            double at = i * step, sum = 0;
            int from = (int) Math.ceil(at - half), to = (int) Math.min(x.length - 1, at + half);
            for (int k = Math.max(0, from); k <= to; k++) sum += x[k] * (shared != null ? shared[k - from] : weight(k - at, cut, half));
            y[i] = (float) sum;
        });
        return y;
    }

    private static double weight(double d, double cut, double half) {
        double a = Math.PI * d * cut;
        return cut * (d == 0 ? 1 : Math.sin(a) / a) * (0.5 + 0.5 * Math.cos(Math.PI * d / half));
    }

    static void writeWav(Path file, float[] x) throws IOException {
        float peak = 1e-9f;
        for (float v : x) peak = Math.max(peak, Math.abs(v));
        byte[] b = new byte[x.length * 2];
        for (int i = 0; i < x.length; i++) {
            int s = Math.round(x[i] / peak * 30000);
            b[2 * i] = (byte) s;
            b[2 * i + 1] = (byte) (s >> 8);
        }
        AudioFormat f = new AudioFormat(RATE, 16, 1, true, false);
        AudioSystem.write(new AudioInputStream(new ByteArrayInputStream(b), f, x.length), AudioFileFormat.Type.WAVE, file.toFile());
    }
}