package doppler;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Reads the sound of any video or audio file with ffmpeg, or with Windows' own codecs when ffmpeg is missing. */
final class Media {
    /** Mono samples at Audio.RATE. */
    static float[] read(Path file) throws IOException {
        if (!Files.isRegularFile(file)) throw new NoSuchFileException(file.toString());
        String exe = tool("ffmpeg");
        if (exe != null) {
            byte[] b = run(exe, "-v", "error", "-nostdin", "-i", file.toAbsolutePath().toString(), "-map", "0:a:0", "-ac", "1",
                "-ar", String.valueOf(Audio.RATE), "-f", "f32le", "-");
            float[] x = new float[b.length / 4];
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(x);
            return x;
        }
        if (file.toString().toLowerCase(Locale.ROOT).endsWith(".wav")) return Audio.readWav(file);
        Path script = Path.of(System.getProperty("doppler.home", "."), "decode.ps1");
        if (!Files.exists(script)) throw new IOException("ffmpeg was not found, and neither was " + script);
        Path wav = Files.createTempFile("doppler", ".wav");
        try {
            run("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.toString(), "-In",
                file.toAbsolutePath().toString(), "-Out", wav.toString());
            return Audio.readWav(wav);
        } finally {
            Files.deleteIfExists(wav);
        }
    }

    /** The creation time stored in the file, as ISO text, or null. Editing and uploading often change or remove it. */
    static String created(Path file) {
        String exe = tool("ffprobe");
        if (exe == null) return null;
        try {
            String s = new String(run(exe, "-v", "error", "-show_entries", "format_tags=creation_time", "-of",
                "default=nw=1:nk=1", file.toAbsolutePath().toString())).trim();
            return s.isEmpty() ? null : s.lines().findFirst().orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    private static String tool(String name) {
        List<String> dirs = new ArrayList<>(List.of(Objects.toString(System.getenv("PATH"), "").split(File.pathSeparator)));
        if (System.getenv("LOCALAPPDATA") != null) {
            // A program started before winget installed ffmpeg still has the old PATH.
            Path packages = Path.of(System.getenv("LOCALAPPDATA"), "Microsoft", "WinGet", "Packages");
            try (var found = Files.newDirectoryStream(packages, "Gyan.FFmpeg*")) {
                for (Path p : found)
                    try (var builds = Files.newDirectoryStream(p, "ffmpeg-*")) { for (Path b : builds) dirs.add(b.resolve("bin").toString()); }
            } catch (IOException e) {
                // Not installed with winget.
            }
        }
        for (String d : dirs)
            for (String end : new String[] {".exe", ""}) {
                File f = new File(d, name + end);
                if (f.isFile() && f.canExecute()) return f.getPath();
            }
        return null;
    }

    private static byte[] run(String... command) throws IOException {
        Path log = Files.createTempFile("doppler", ".log");
        try {
            Process p = new ProcessBuilder(command).redirectError(log.toFile()).start();
            p.getOutputStream().close();
            byte[] out = p.getInputStream().readAllBytes();
            if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException(command[0] + " did not finish"); }
            String said = Files.readString(log, java.nio.charset.StandardCharsets.ISO_8859_1).trim();
            if (p.exitValue() != 0) throw new IOException("Cannot read the sound in this file"
                + (said.contains("matches no streams") ? ": it has no audio track" : ": " + said));
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        } finally {
            Files.deleteIfExists(log);
        }
    }
}