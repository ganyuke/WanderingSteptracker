# WanderingSteptracker

WanderingSteptracker records player movement and transportation on Minecraft Paper 26.4. It uses the JRNY v1 format in [SPEC.md](SPEC.md).

## Build and install

With Java 25, run `./gradlew build`. Place `build/libs/WanderingSteptracker-1.0.0.jar` in Paper's `plugins/` directory and restart the server. The build pins [Paper API 26.4 build 71](https://jd.papermc.io/paper/26.4/).

Recording begins automatically. All online players are sampled every five server ticks. The shared clock records elapsed wall time even during server lag. Player recordings flush every 20 polls and at logout, world change, and normal shutdown. A crash can lose buffered samples or leave a partial tail in a current file.

## Client trail

[WanderingSteptracer](../WanderingSteptracer/README.md) displays the current login's trail in Fabric clients. Steptracker streams the same sampled positions and trail breaks it records to each client that supports the trail channel. Each client receives only its own trail. The server keeps the latest 20 samples per player while waiting for the client to register the channel.

## Export trails and heatmaps

Copy `plugins/WanderingSteptracker/tracking/` after a clean server stop for a consistent export. Keep `recordings/` and `clocks/` together when backing up or moving the archive. Each plugin start creates a fresh server run. Clock files rotate daily.

```sh
java -jar WanderingSteptracker-1.0.0.jar trails tracking/recordings/*/*.elaina > trails.csv
java -jar WanderingSteptracker-1.0.0.jar heatmap tracking/recordings/*/*.elaina > heatmap.csv
```

Use `x` and `z` as the map coordinates. For trails, group by player, world, server run, and recording start tick. Draw points in tick order and start a new line whenever `starts_trail` is true. For heatmaps, use `samples` as the weight of each block in its world. Stationary time contributes to that weight. Pass only a single player's files to produce an individual heatmap.

## Java API

`io.github.ganyuke.steptracker.jrny.JourneyReader` streams position runs with each player's UUID, world UUID, and server run UUID. Iterate `next()` until it returns `null`. Each run exposes its first tick, count, transportation ID, and whether a trail begins there. The underlying file format also preserves Y.

`ClockReader` validates a ROSTOLF segment on open and resolves timestamps by tick. Select a segment with the same server run UUID and tick step as the journey that contains the sample tick. Pass the journey header to `timestamp(header, tick)` to verify the pairing. Coordinate exports work with the ELAINA files alone.

Treat the recording directory and exported CSV files as private player location history.
