package io.github.ganyuke.steptracker.jrny;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class Conformance {
    private static final UUID PLAYER = UUID.fromString("12345678-1234-5678-0123-456789abcdef");
    private static final UUID WORLD = new UUID(0, 2);
    private static final UUID SERVER = new UUID(0, 3);

    public static void main(String[] args) throws IOException {
        Path directory = Files.createTempDirectory("jrny-conformance-");
        try {
            workedExample(directory.resolve("example.elaina"));
            recordingBoundaries(directory.resolve("runs.elaina"));
            clock(directory.resolve("example.rostolf"), directory.resolve("rotated.rostolf"));
        } finally {
            try (var files = Files.list(directory)) {
                for (Path file : files.toList()) Files.delete(file);
            }
            Files.delete(directory);
        }
        System.out.println("JRNY conformance checks passed.");
    }

    private static void workedExample(Path path) throws IOException {
        try (var writer = new JourneyWriter(path, PLAYER, WORLD, SERVER, 0, 5, 20, 0,
                new Position(800, 64, 400), 0)) {
            for (int i = 1; i <= 20; i++) {
                writer.sample(new Position(800 + i, i < 16 ? 64 : 63, 400), i < 16 ? 0 : 3, 0);
            }
        }
        byte[] actual = Files.readAllBytes(path);
        var expected = HexFormat.of().parseHex("""
                4a524e595f454c41494e4100 0100 0005 0000000000000000 0014 0058
                12345678123456780123456789abcdef 00000000000000000000000000000002
                00000000000000000000000000000003 0000 00000000000000000000
                0000c80000190040 42000e e600 03e0 420002 c0300000cd000019003f
                """.replaceAll("\\s", ""));
        check(Arrays.equals(actual, expected), "Section 11.2 bytes differ: " + HexFormat.of().formatHex(actual));
        try (var reader = new JourneyReader(path)) {
            check(reader.header().player().equals(PLAYER), "Player UUID");
            int index = 0;
            for (var run = reader.next(); run != null; run = reader.next()) {
                check(run.firstTick() == index * 5L, "Sample tick");
                for (int i = 0; i < run.count(); i++, index++) {
                    check(run.position(i).equals(new Position(800 + index, index < 16 ? 64 : 63, 400)),
                            "Decoded position");
                    check(run.travel() == (index < 16 ? 0 : 3), "Decoded transportation");
                }
            }
            check(index == 21, "Sample count");
        }

        Files.write(path, Arrays.copyOf(expected, 101)); // Complete travel change without its next position.
        expectInvalid(() -> readAll(path));
        Files.write(path, Arrays.copyOf(expected, expected.length - 1));
        expectInvalid(() -> readAll(path));
        expected[78] = 1;
        Files.write(path, expected);
        expectInvalid(() -> readAll(path));
    }

    private static void recordingBoundaries(Path path) throws IOException {
        Position extended = new Position(Integer.MIN_VALUE, -4096, Integer.MAX_VALUE);
        Position packed = new Position(-33554432, -2048, 33554431);
        try (var writer = new JourneyWriter(path, PLAYER, WORLD, SERVER, 10, 5, 20, 1, extended, 0)) {
            for (int i = 0; i < 16385; i++) writer.sample(extended, 0, 0);
            writer.sample(extended, 1, 0);
            writer.sample(packed, 2, 0);
            writer.sample(packed, 2, 4);
            for (int i = 0; i < 25; i++) writer.sample(packed, 2, 0);
            writer.sample(new Position(packed.x(), packed.y() + 1, packed.z()), 2, 0);
            writer.checkpoint();
        }
        try (var reader = new JourneyReader(path)) {
            check(reader.next().first().equals(extended), "Extended initial position");
            check(reader.next().count() == 16384, "Maximum stationary run");
            check(reader.next().count() == 1, "Split stationary run");
            check(reader.next().travel() == 1, "Stationary transportation change");
            var overflow = reader.next();
            check(overflow.first().equals(packed) && overflow.snapshotCause() == 1
                    && !overflow.startsTrail() && overflow.travel() == 2, "Overflow snapshot");
            var teleport = reader.next();
            check(teleport.first().equals(packed) && teleport.snapshotCause() == 4
                    && teleport.startsTrail(), "Same-block teleport");
            check(reader.next().count() == 25, "Stationary samples can exceed keyframe interval");
            check(reader.next().snapshotCause() == 0 && reader.next() == null, "Moving keyframe after idle");
        }
        byte[] bytes = Files.readAllBytes(path);
        Arrays.fill(bytes, 16, 24, (byte) 0xff);
        Files.write(path, bytes);
        expectInvalid(() -> readAll(path));
    }

    private static void clock(Path path, Path rotated) throws IOException {
        try (var writer = new ClockWriter(path, SERVER, 5, 0, 1000)) {
            for (int elapsed : new int[]{250, 500, 750, 1000, 1950}) writer.sample(elapsed);
        }
        try (var writer = new ClockWriter(rotated, SERVER, 5, 30, 5000)) {
            writer.sample(0xffffffffL);
        }
        try (var reader = new ClockReader(path); var next = new ClockReader(rotated)) {
            check(reader.serverRun().equals(next.serverRun()) && reader.tickStep() == next.tickStep(), "Clock rotation");
            check(reader.timestamp(25) == 2950 && reader.lastTick() == 25, "Lagged clock lookup");
            check(next.timestamp(35) == 5000 + 0xffffffffL, "Unsigned elapsed time");
            var journey = new JourneyReader.Header(PLAYER, WORLD, SERVER, 5, 5, 20, 0);
            var mismatch = new JourneyReader.Header(PLAYER, WORLD, SERVER, 5, 10, 20, 0);
            check(reader.timestamp(journey, 10) == 1500, "Synchronized journey lookup");
            expectInvalid(() -> reader.timestamp(mismatch, 10));
            expectInvalid(() -> reader.timestamp(1));
            expectInvalid(() -> reader.timestamp(30));
        }
        byte[] bytes = Files.readAllBytes(path);
        bytes[bytes.length - 2] = 0;
        Files.write(path, bytes);
        expectInvalid(() -> { try (var ignored = new ClockReader(path)) {} });
        Files.write(path, Arrays.copyOf(bytes, bytes.length - 1));
        expectInvalid(() -> { try (var ignored = new ClockReader(path)) {} });
    }

    private static void readAll(Path path) throws IOException {
        try (var reader = new JourneyReader(path)) {
            while (reader.next() != null) {
                // Reading validates each record.
            }
        }
    }

    private static void expectInvalid(Check check) throws IOException {
        try {
            check.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Malformed input was accepted");
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    @FunctionalInterface
    private interface Check {
        void run() throws IOException;
    }
}
