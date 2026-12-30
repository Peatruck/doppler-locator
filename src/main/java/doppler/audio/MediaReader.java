package doppler.audio;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Locale;

/** Reads the sound of any video or audio file with ffmpeg, or with Windows' own codecs when ffmpeg is missing. */
public final class MediaReader {
    private MediaReader() {}

    /** One channel at the working sample rate. */
    public static float[] read(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new NoSuchFileException(file.toString());
        }
        String ffmpeg = ExternalTool.find("ffmpeg");
        if (ffmpeg != null) {
            return readWithFfmpeg(ffmpeg, file);
        }
        if (file.toString().toLowerCase(Locale.ROOT).endsWith(".wav")) {
            return WavFile.read(file);
        }
        return readWithWindowsCodecs(file);
    }

    private static float[] readWithFfmpeg(String ffmpeg, Path file) throws IOException {
        byte[] bytes = ExternalTool.run(ffmpeg, "-v", "error", "-nostdin",
            "-i", file.toAbsolutePath().toString(),
            "-map", "0:a:0",
            "-ac", "1",
            "-ar", String.valueOf(AudioSettings.SAMPLE_RATE),
            "-f", "f32le", "-");
        float[] samples = new float[bytes.length / Float.BYTES];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(samples);
        return samples;
    }

    private static float[] readWithWindowsCodecs(Path file) throws IOException {
        Path script = Path.of(System.getProperty("doppler.home", "."), "decode.ps1");
        if (!Files.exists(script)) {
            throw new IOException("ffmpeg was not found, and neither was " + script);
        }
        Path wav = Files.createTempFile("doppler", ".wav");
        try {
            ExternalTool.run("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass",
                "-File", script.toString(),
                "-In", file.toAbsolutePath().toString(),
                "-Out", wav.toString());
            return WavFile.read(wav);
        } finally {
            Files.deleteIfExists(wav);
        }
    }

    /** The creation time stored in the file, as ISO text, or null. Editing and uploading often change or remove it. */
    public static String creationTime(Path file) {
        String ffprobe = ExternalTool.find("ffprobe");
        if (ffprobe == null) {
            return null;
        }
        try {
            byte[] output = ExternalTool.run(ffprobe, "-v", "error",
                "-show_entries", "format_tags=creation_time",
                "-of", "default=nw=1:nk=1",
                file.toAbsolutePath().toString());
            String time = new String(output).trim();
            return time.isEmpty() ? null : time.lines().findFirst().orElse(null);
        } catch (IOException e) {
            return null;
        }
    }
}
