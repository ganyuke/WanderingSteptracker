package io.github.ganyuke.steptracker.jrny;

import java.io.*;
import java.nio.file.*;
import java.util.Objects;
import java.util.UUID;

public final class JourneyReader implements Closeable {
    public record Header(UUID player, UUID world, UUID serverRun, long startTick,
                         int tickStep, int keyframeInterval, int entryCause) {}

    // The first position is included in count. An initial sample or snapshot has zero deltas.
    public record Run(long firstTick, Position first, int dx, int dy, int dz,
                      int count, int travel, boolean startsTrail, int snapshotCause) {
        public Position position(int offset) {
            Objects.checkIndex(offset, count);
            return first.advance(dx, dy, dz, offset);
        }
    }

    private final DataInputStream in;
    private final Header header;
    private Position position;
    private int travel;
    private long index;
    private boolean initial = true;

    public JourneyReader(Path file) throws IOException {
        in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)));
        try {
            Jrny.prefix(in, Jrny.ELAINA);
            int flags = in.readUnsignedByte();
            int step = in.readUnsignedShort();
            long tick = in.readLong();
            int interval = in.readUnsignedShort();
            Jrny.require(flags <= 1, "Reserved ELAINA flag is set");
            Jrny.require(step > 0 && step <= 255 && interval > 0, "Invalid sampling intervals");
            Jrny.require(in.readUnsignedShort() == Jrny.ELAINA_HEADER, "Invalid ELAINA header length");
            UUID player = Jrny.uuid(in);
            UUID world = Jrny.uuid(in);
            UUID serverRun = Jrny.uuid(in);
            travel = in.readUnsignedByte();
            int entry = in.readUnsignedByte();
            Jrny.require(travel <= 12 && entry <= 2, "Unknown journey state");
            for (int i = 0; i < 10; i++) {
                Jrny.require(in.readUnsignedByte() == 0, "Reserved ELAINA header field is set");
            }
            position = Position.read(in, flags == 1);
            header = new Header(player, world, serverRun, tick, step, interval, entry);
        } catch (IOException failure) {
            try (in) {
                throw failure;
            }
        }
    }

    public Header header() {
        return header;
    }

    /** Reads a complete run or returns null at a clean EOF. */
    public Run next() throws IOException {
        if (initial) {
            initial = false;
            return new Run(header.startTick(), position, 0, 0, 0, 1, travel, true, -1);
        }
        try {
            int word = control();
            if (word == -1) {
                return null;
            }
            if (word >>> 13 == 7) {
                travel = (word >>> 9) & 15;
                Jrny.require(travel <= 12 && (word & 511) == 0, "Invalid transportation change");
                word = control();
                Jrny.require(word >= 0 && word >>> 13 != 7, "Transportation change lacks a position");
            }
            if (word >>> 13 == 6) {
                int cause = (word >>> 8) & 15;
                travel = (word >>> 4) & 15;
                Jrny.require(cause <= 7 && travel <= 12 && (word & 15) == 0, "Invalid snapshot");
                position = Position.read(in, (word & 0x1000) != 0);
                return new Run(advance(1), position, 0, 0, 0, 1, travel, cause >= 2, cause);
            }
            if (word >>> 14 == 2) {
                int count = (word & 0x3fff) + 1;
                return new Run(advance(count), position, 0, 0, 0, count, travel, false, -1);
            }
            int dx = Jrny.signed(word >>> 9, 5);
            int dy = Jrny.signed(word >>> 5, 4);
            int dz = Jrny.signed(word, 5);
            int count = word >>> 14 == 1 ? in.readUnsignedByte() + 1 : 1;
            Position first = position.advance(dx, dy, dz, 1);
            position = position.advance(dx, dy, dz, count);
            return new Run(advance(count), first, dx, dy, dz, count, travel, false, -1);
        } catch (ArithmeticException failure) {
            throw new IOException("Coordinate or tick overflow", failure);
        }
    }

    private int control() throws IOException {
        int high = in.read();
        return high < 0 ? -1 : high << 8 | in.readUnsignedByte();
    }

    private long advance(int count) {
        long firstTick = Jrny.tick(header.startTick(), Math.addExact(index, 1), header.tickStep());
        index = Math.addExact(index, count);
        Jrny.tick(header.startTick(), index, header.tickStep());
        return firstTick;
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
