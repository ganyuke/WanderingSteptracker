package io.github.ganyuke.steptracker.jrny;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class Export {
    private record Cell(UUID world, int x, int z) {}

    private Export() {}

    public static void main(String[] args) throws IOException {
        if (args.length < 2 || !Set.of("trails", "heatmap").contains(args[0])) {
            System.err.println("Usage: java -jar WanderingSteptracker-1.0.0.jar <trails|heatmap> <file.elaina> ...");
            System.exit(2);
        }

        boolean trails = args[0].equals("trails");
        Map<Cell, Long> cells = new TreeMap<>(Comparator.comparing(Cell::world)
                .thenComparingInt(Cell::x).thenComparingInt(Cell::z));
        Set<Path> inputs = new HashSet<>();
        try (var out = new BufferedWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8))) {
            if (trails) {
                out.write("player,world,server_run,recording_start_tick,tick,x,z,transportation,starts_trail\n");
            } else {
                out.write("world,x,z,samples\n");
            }
            for (int i = 1; i < args.length; i++) {
                Path input = Path.of(args[i]).toRealPath();
                if (inputs.add(input)) {
                    export(input, trails, out, cells);
                }
            }
            for (var entry : cells.entrySet()) {
                Cell cell = entry.getKey();
                out.write(cell.world() + "," + cell.x() + "," + cell.z() + "," + entry.getValue() + "\n");
            }
        }
        if (System.out.checkError()) {
            throw new IOException("Cannot write CSV");
        }
    }

    private static void export(Path input, boolean trails, Writer out, Map<Cell, Long> cells) throws IOException {
        try (var reader = new JourneyReader(input)) {
            var header = reader.header();
            String prefix = header.player() + "," + header.world() + "," + header.serverRun() + ","
                    + Long.toUnsignedString(header.startTick()) + ",";
            for (var run = reader.next(); run != null; run = reader.next()) {
                if (!trails && run.dx() == 0 && run.dz() == 0) {
                    cells.merge(new Cell(header.world(), run.first().x(), run.first().z()),
                            (long) run.count(), Math::addExact);
                    continue;
                }
                for (int i = 0; i < run.count(); i++) {
                    Position position = run.position(i);
                    if (trails) {
                        long tick = Jrny.tick(run.firstTick(), i, header.tickStep());
                        out.write(prefix + Long.toUnsignedString(tick) + "," + position.x() + ","
                                + position.z() + "," + run.travel() + "," + (i == 0 && run.startsTrail()) + "\n");
                    } else {
                        cells.merge(new Cell(header.world(), position.x(), position.z()), 1L, Math::addExact);
                    }
                }
            }
        } catch (IOException failure) {
            throw new IOException("Cannot export " + input, failure);
        }
    }
}
