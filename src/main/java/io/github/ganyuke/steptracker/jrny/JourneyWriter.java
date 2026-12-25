package io.github.ganyuke.steptracker.jrny;

import java.io.*;
import java.nio.file.Path;
import java.util.UUID;

public final class JourneyWriter implements Closeable {
    private final DataOutputStream out;
    private final int keyframeInterval;
    private Position previous;
    private int travel;
    private int sinceSnapshot;
    private int pendingDelta;
    private int pendingCount;

    public JourneyWriter(Path file, UUID player, UUID world, UUID run, long tick,
                         int step, int keyframeInterval, int entry, Position initial, int travel)
            throws IOException {
        Jrny.require(step > 0 && step <= 255 && keyframeInterval > 0 && keyframeInterval <= 65535,
                "Invalid sampling intervals");
        Jrny.require(travel >= 0 && travel <= 12 && entry >= 0 && entry <= 2, "Invalid journey state");
        this.keyframeInterval = keyframeInterval;
        this.previous = initial;
        this.travel = travel;
        out = Jrny.create(file);
        try {
            out.writeBytes(Jrny.ELAINA);
            out.writeByte(1);
            out.writeByte(initial.packed() ? 0 : 1);
            out.writeShort(step);
            out.writeLong(tick);
            out.writeShort(keyframeInterval);
            out.writeShort(Jrny.ELAINA_HEADER);
            Jrny.uuid(out, player);
            Jrny.uuid(out, world);
            Jrny.uuid(out, run);
            out.writeByte(travel);
            out.writeByte(entry);
            out.write(new byte[10]);
            initial.write(out);
        } catch (IOException failure) {
            try (out) {
                throw failure;
            }
        }
    }

    // A cause of zero means there was no observed discontinuity.
    public void sample(Position position, int nextTravel, int cause) throws IOException {
        Jrny.require(nextTravel >= 0 && nextTravel <= 12 && (cause == 0 || cause >= 2 && cause <= 7),
                "Invalid journey state");
        long dx = (long) position.x() - previous.x();
        long dy = (long) position.y() - previous.y();
        long dz = (long) position.z() - previous.z();
        boolean overflow = dx < -16 || dx > 15 || dy < -8 || dy > 7 || dz < -16 || dz > 15
                || position.packed() != previous.packed();
        boolean moving = !position.equals(previous);

        if (cause != 0 || overflow || moving && sinceSnapshot >= keyframeInterval - 1) {
            flushRun();
            if (cause == 0 && overflow) {
                cause = 1;
            }
            int extended = position.packed() ? 0 : 0x1000;
            out.writeShort(0xc000 | extended | (cause << 8) | (nextTravel << 4));
            position.write(out);
            sinceSnapshot = 0;
        } else {
            if (nextTravel != travel) {
                flushRun();
                out.writeShort(0xe000 | (nextTravel << 9));
            }
            int delta = ((int) dx & 31) << 9 | ((int) dy & 15) << 5 | ((int) dz & 31);
            int limit = moving ? 256 : 16384;
            if (pendingDelta != delta || pendingCount == limit) {
                flushRun();
            }
            pendingDelta = delta;
            pendingCount++;
            sinceSnapshot = Math.min(keyframeInterval, sinceSnapshot + 1);
        }
        previous = position;
        travel = nextTravel;
    }

    private void flushRun() throws IOException {
        int count = pendingCount;
        if (count == 0) {
            return;
        }
        pendingCount = 0;
        if (pendingDelta == 0) {
            out.writeShort(0x8000 | (count - 1));
        } else if (count == 1) {
            out.writeShort(pendingDelta);
        } else {
            out.writeShort(0x4000 | pendingDelta);
            out.writeByte(count - 1);
        }
    }

    public void checkpoint() throws IOException {
        flushRun();
        out.flush();
    }

    @Override
    public void close() throws IOException {
        try (out) {
            flushRun();
        }
    }
}
