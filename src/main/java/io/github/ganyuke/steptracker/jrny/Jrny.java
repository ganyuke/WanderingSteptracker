package io.github.ganyuke.steptracker.jrny;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;

final class Jrny {
    static final String ELAINA = "JRNY_ELAINA\0";
    static final String ROSTOLF = "JRNY_ROSTOLF";
    static final int ELAINA_HEADER = 88;
    static final int ROSTOLF_HEADER = 48;

    private Jrny() {}

    // Treat ticks as unsigned, while keeping sample counts in Java's signed long range.
    static long tick(long start, long index, int step) {
        if (index < 0 || Long.compareUnsigned(index, Long.divideUnsigned(-1L, step)) > 0) {
            throw new ArithmeticException("Tick overflow");
        }
        long offset = index * step;
        long result = start + offset;
        if (Long.compareUnsigned(result, start) < 0) {
            throw new ArithmeticException("Tick overflow");
        }
        return result;
    }

    static DataOutputStream create(Path file) throws IOException {
        return new DataOutputStream(new BufferedOutputStream(
                Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)));
    }

    static void prefix(DataInput in, String expected) throws IOException {
        byte[] magic = new byte[12];
        in.readFully(magic);
        require(expected.equals(new String(magic, StandardCharsets.US_ASCII)), "Invalid signature");
        require(in.readUnsignedByte() == 1, "Unsupported JRNY version");
    }

    static void uuid(DataOutput out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    static UUID uuid(DataInput in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    static void require(boolean valid, String message) throws IOException {
        if (!valid) {
            throw new IOException(message);
        }
    }

    static int signed(int bits, int width) {
        int shift = 32 - width;
        return bits << shift >> shift;
    }
}
