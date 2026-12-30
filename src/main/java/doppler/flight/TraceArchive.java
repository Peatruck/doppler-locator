package doppler.flight;

import doppler.geo.GeoBox;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;

/** Reads the daily readsb "globe_history" archives published by adsb.lol: a tar file with one trace per aircraft. */
final class TraceArchive {
    private static final String TRACE_FILE_NAME = "trace_full_";
    /** Larger entries, in bytes, are not aircraft traces. */
    private static final long MAX_TRACE_SIZE = 200_000_000;
    private static final int BUFFER_BYTES = 1 << 20;
    /** Processors left free for reading the archive and for the rest of the computer. */
    private static final int SPARE_PROCESSORS = 2;
    /** Traces that may wait in memory for each thread, so that reading cannot run far ahead of parsing. */
    private static final int WAITING_TRACES_PER_THREAD = 4;

    private TraceArchive() {}

    /** Streams every aircraft with fixes in the box, from an archive that may be split into parts. */
    static void read(List<Path> parts, GeoBox box, Consumer<Aircraft> sink) throws IOException {
        List<InputStream> streams = new ArrayList<>();
        for (Path part : parts) {
            streams.add(Files.newInputStream(part));
        }
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - SPARE_PROCESSORS);
        Semaphore waitingRoom = new Semaphore(threads * WAITING_TRACES_PER_THREAD);
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        try (var pool = Executors.newFixedThreadPool(threads);
             var in = new BufferedInputStream(
                 new SequenceInputStream(Collections.enumeration(streams)), BUFFER_BYTES)) {
            TarHeader header;
            while (errors.isEmpty() && (header = TarHeader.readNext(in)) != null) {
                if (!header.isFile() || !header.name().contains(TRACE_FILE_NAME) || header.size() > MAX_TRACE_SIZE) {
                    in.skipNBytes(header.size() + header.padding());
                    continue;
                }
                byte[] trace = in.readNBytes((int) header.size());
                if (trace.length < header.size()) {
                    throw new EOFException("Archive ends early: " + parts);
                }
                in.skipNBytes(header.padding());

                String name = header.name();
                waitingRoom.acquireUninterruptibly();
                pool.execute(() -> {
                    try {
                        Aircraft aircraft = TraceParser.parse(trace, box);
                        if (aircraft != null) {
                            synchronized (sink) {
                                sink.accept(aircraft);
                            }
                        }
                    } catch (Throwable e) {
                        errors.add(new IOException(name + ": " + e.getMessage(), e));
                    } finally {
                        waitingRoom.release();
                    }
                });
            }
        }
        if (!errors.isEmpty()) {
            throw new IOException(errors.get(0));
        }
    }

    /** The block that comes before each file in a tar archive. */
    private record TarHeader(String name, long size, byte type) {
        private static final int BLOCK_SIZE = 512;
        private static final int NAME_LENGTH = 100;
        private static final int SIZE_OFFSET = 124;
        private static final int SIZE_LENGTH = 12;
        private static final int TYPE_OFFSET = 156;
        private static final int OCTAL = 8;
        /** Set on the first byte of sizes too large for octal text, which are stored in binary instead. */
        private static final int BINARY_SIZE_FLAG = 0x80;

        /** The next header, or null at the end of the archive. */
        static TarHeader readNext(InputStream in) throws IOException {
            byte[] block = in.readNBytes(BLOCK_SIZE);
            if (block.length < BLOCK_SIZE || block[0] == 0) {
                return null;
            }
            return new TarHeader(text(block, 0, NAME_LENGTH), size(block), block[TYPE_OFFSET]);
        }

        private static long size(byte[] block) {
            if ((block[SIZE_OFFSET] & BINARY_SIZE_FLAG) != 0) {
                return new BigInteger(1, Arrays.copyOfRange(block, SIZE_OFFSET + 1, SIZE_OFFSET + SIZE_LENGTH))
                    .longValue();
            }
            return Long.parseLong(text(block, SIZE_OFFSET, SIZE_LENGTH).trim(), OCTAL);
        }

        private static String text(byte[] block, int offset, int maxLength) {
            int length = 0;
            while (length < maxLength && block[offset + length] != 0) {
                length++;
            }
            return new String(block, offset, length, StandardCharsets.UTF_8);
        }

        boolean isFile() {
            return type == '0' || type == 0;
        }

        /** Unused bytes after the file, which fill its last block. */
        long padding() {
            return (BLOCK_SIZE - size % BLOCK_SIZE) % BLOCK_SIZE;
        }
    }
}
