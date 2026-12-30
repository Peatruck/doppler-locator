package doppler.audio;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** Finds and runs the programs that decode sound. */
final class ExternalTool {
    private static final long TIMEOUT_SECONDS = 60;
    private static final String[] EXECUTABLE_SUFFIXES = {".exe", ""};

    private ExternalTool() {}

    /** Full path of an ffmpeg program, or null when it is not installed. */
    static String find(String name) {
        List<String> folders = new ArrayList<>(
            List.of(Objects.toString(System.getenv("PATH"), "").split(File.pathSeparator)));
        folders.addAll(wingetFfmpegFolders());
        for (String folder : folders) {
            for (String suffix : EXECUTABLE_SUFFIXES) {
                File file = new File(folder, name + suffix);
                if (file.isFile() && file.canExecute()) {
                    return file.getPath();
                }
            }
        }
        return null;
    }

    /** A program started before winget installed ffmpeg still has the old PATH, so look where winget puts it. */
    private static List<String> wingetFfmpegFolders() {
        List<String> folders = new ArrayList<>();
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData == null) {
            return folders;
        }
        Path packages = Path.of(localAppData, "Microsoft", "WinGet", "Packages");
        try (var ffmpegPackages = Files.newDirectoryStream(packages, "Gyan.FFmpeg*")) {
            for (Path ffmpegPackage : ffmpegPackages) {
                try (var builds = Files.newDirectoryStream(ffmpegPackage, "ffmpeg-*")) {
                    for (Path build : builds) {
                        folders.add(build.resolve("bin").toString());
                    }
                }
            }
        } catch (IOException e) {
            // Not installed with winget.
        }
        return folders;
    }

    /** Runs a decoding command and returns what it wrote to standard output. */
    static byte[] run(String... command) throws IOException {
        Path errorLog = Files.createTempFile("doppler", ".log");
        try {
            Process process = new ProcessBuilder(command).redirectError(errorLog.toFile()).start();
            process.getOutputStream().close();
            byte[] output = process.getInputStream().readAllBytes();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException(command[0] + " did not finish");
            }
            if (process.exitValue() != 0) {
                String error = Files.readString(errorLog, StandardCharsets.ISO_8859_1).trim();
                throw new IOException("Cannot read the sound in this file"
                    + (error.contains("matches no streams") ? ": it has no audio track" : ": " + error));
            }
            return output;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        } finally {
            Files.deleteIfExists(errorLog);
        }
    }
}
