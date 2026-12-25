package io.github.ganyuke.steptracker.jrny;

import java.io.*;
import java.nio.file.*;
import java.util.UUID;

public final class ClockReader implements Closeable {
    private final RandomAccessFile file;
    private final UUID serverRun;
    private final int tickStep;
    private final long startTick;
    private final long startTimestamp;
    private final long count;
    private final long lastTick;

    public ClockReader(Path path) throws IOException {
        file = new RandomAccessFile(path.toFile(), "r");
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            Jrny.prefix(in, Jrny.ROSTOLF);
            tickStep = in.readUnsignedByte();
            Jrny.require(tickStep > 0, "Invalid clock interval");
            Jrny.require(in.readUnsignedShort() == Jrny.ROSTOLF_HEADER, "Invalid clock header length");
            serverRun = Jrny.uuid(in);
            startTick = in.readLong();
            startTimestamp = in.readLong();
            long body = file.length() - Jrny.ROSTOLF_HEADER;
            Jrny.require(body >= 4 && body % 4 == 0, "Invalid clock body length");
            count = body / 4;
            lastTick = Jrny.tick(startTick, count - 1, tickStep);
            Jrny.require(in.readInt() == 0, "Initial elapsed time is nonzero");
            long last = 0;
            for (long i = 1; i < count; i++) {
                long elapsed = Integer.toUnsignedLong(in.readInt());
                Jrny.require(elapsed >= last, "Clock elapsed time decreased");
                last = elapsed;
            }
            Math.addExact(startTimestamp, last);
        } catch (ArithmeticException failure) {
            try (file) {
                throw new IOException("Clock tick or timestamp overflow", failure);
            }
        } catch (IOException failure) {
            try (file) {
                throw failure;
            }
        }
    }

    public UUID serverRun() { return serverRun; }
    public int tickStep() { return tickStep; }
    public long startTick() { return startTick; }
    public long lastTick() { return lastTick; }

    public long timestamp(JourneyReader.Header journey, long tick) throws IOException {
        Jrny.require(serverRun.equals(journey.serverRun()) && tickStep == journey.tickStep(),
                "Journey and clock refer to different timelines");
        Jrny.require(Long.compareUnsigned(tick, journey.startTick()) >= 0
                && Long.remainderUnsigned(tick - journey.startTick(), tickStep) == 0,
                "Tick is outside the journey's sampling alignment");
        return timestamp(tick);
    }

    public long timestamp(long tick) throws IOException {
        Jrny.require(Long.compareUnsigned(tick, startTick) >= 0
                && Long.compareUnsigned(tick, lastTick) <= 0, "Tick is outside clock segment");
        long offset = tick - startTick;
        Jrny.require(Long.remainderUnsigned(offset, tickStep) == 0, "Tick is misaligned");
        file.seek(Jrny.ROSTOLF_HEADER + Long.divideUnsigned(offset, tickStep) * 4);
        return startTimestamp + Integer.toUnsignedLong(file.readInt());
    }

    @Override
    public void close() throws IOException {
        file.close();
    }
}
