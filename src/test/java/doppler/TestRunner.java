package doppler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Runs tests one after another, and holds the checks that they use. */
public final class TestRunner {
    /** A test, which fails by throwing anything. */
    public interface Test {
        void run() throws Exception;
    }

    /** A test that needs a folder for its files. */
    public interface FileTest {
        void run(Path folder) throws Exception;
    }

    private int failures;

    public void test(String name, Test test) {
        try {
            test.run();
            System.out.println("ok    " + name);
        } catch (Throwable e) {
            failures++;
            System.out.println("FAIL  " + name + ": " + e);
        }
    }

    /** Runs a test with an empty folder, which is deleted afterwards. */
    public void testWithFiles(String name, FileTest test) {
        test(name, () -> {
            Path folder = Files.createTempDirectory("doppler-test");
            try {
                test.run(folder);
            } finally {
                deleteFolder(folder);
            }
        });
    }

    private static void deleteFolder(Path folder) throws IOException {
        List<Path> files;
        try (var listing = Files.list(folder)) {
            files = listing.toList();
        }
        for (Path file : files) {
            Files.delete(file);
        }
        Files.delete(folder);
    }

    /** Prints the outcome, and returns whether every test passed. */
    boolean finish() {
        System.out.println(failures == 0 ? "All tests passed" : failures + " failed");
        return failures == 0;
    }

    public static void assertNear(double expected, double actual, double tolerance) {
        if (!(Math.abs(expected - actual) <= tolerance)) {
            throw new AssertionError("expected " + expected + " but got " + actual);
        }
    }

    public static void assertTrue(boolean condition, String problem) {
        if (!condition) {
            throw new AssertionError(problem);
        }
    }

    /** Checks that a test throws an IOException whose message contains some text. */
    public static void assertFails(String expectedMessage, Test test) throws Exception {
        try {
            test.run();
        } catch (IOException e) {
            assertTrue(e.getMessage().contains(expectedMessage), "wrong message: " + e.getMessage());
            return;
        }
        throw new AssertionError("expected an error about " + expectedMessage);
    }
}
