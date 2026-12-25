package io.github.ganyuke.steptracker.jrny;

import java.io.*;
import java.nio.file.Path;
import java.util.UUID;

public final class ClockWriter implements Closeable {
    private final DataOutputStream out;
    private long lastElapsed;

    public ClockWriter(Path file, UUID run, int step, long tick, long timestamp) throws IOException {
        Jrny.require(step > 0 && step <= 255, "Invalid clock interval");
        out = Jrny.create(file);
        try {
            out.writeBytes(Jrny.ROSTOLF);
            out.writeByte(1);
            out.writeByte(step);
            out.writeShort(Jrny.ROSTOLF_HEADER);
            Jrny.uuid(out, run);
            out.writeLong(tick);
            out.writeLong(timestamp);
            sample(0);
        } catch (IOException failure) {
            try (out) {
                throw failure;
            }
        }
    }

    public void sample(long elapsed) throws IOException {
        Jrny.require(elapsed >= lastElapsed && elapsed <= 0xffffffffL, "Invalid elapsed time");
        out.writeInt((int) elapsed);
        out.flush();
        lastElapsed = elapsed;
    }

    @Override
    public void close() throws IOException {
        out.close();
    }
}
