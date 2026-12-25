package io.github.ganyuke.steptracker;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import io.github.ganyuke.steptracker.jrny.ClockWriter;
import io.github.ganyuke.steptracker.jrny.JourneyWriter;
import io.github.ganyuke.steptracker.jrny.Position;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public final class WanderingSteptracker extends JavaPlugin implements Listener {
    private static final int STEP = 5;
    private static final int KEYFRAME_INTERVAL = 20;
    private static final long CLOCK_ROTATION_MS = TimeUnit.DAYS.toMillis(1);
    private static final int CHECKPOINT_SAMPLES = 20;
    private static final int TRAIL_BACKLOG = 20;

    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Set<UUID> chorusConsumers = new HashSet<>();
    private UUID run;
    private Path clocks;
    private Path recordings;
    private ClockWriter clock;
    private long anchorMillis;
    private long anchorNanos;
    private long clockStartMillis;
    private long nextSampleTick = -1;
    private long tick;
    private int lastPaperTick;
    private int samplesSinceCheckpoint;

    private static final class Session {
        UUID world;
        JourneyWriter writer;
        int entry;
        int discontinuity;
        final Deque<TrailSample> pendingTrail = new ArrayDeque<>();
        boolean trailGap;

        Session(int entry) {
            this.entry = entry;
        }

        void finish(int nextEntry) throws IOException {
            JourneyWriter previous = writer;
            writer = null;
            world = null;
            entry = nextEntry;
            discontinuity = 0;
            if (previous != null) {
                previous.close();
            }
        }

        void checkpoint() throws IOException {
            if (writer != null) {
                writer.checkpoint();
            }
        }
    }

    @Override
    public void onEnable() {
        run = UUID.randomUUID();
        nextSampleTick = -1;
        samplesSinceCheckpoint = 0;
        Path tracking = getDataFolder().toPath().resolve("tracking");
        recordings = tracking.resolve("recordings");
        clocks = tracking.resolve("clocks").resolve(run.toString());
        try {
            Files.createDirectories(recordings);
            Files.createDirectories(clocks.getParent());
            Files.createDirectory(clocks);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot initialize JRNY storage", failure);
        }
        anchorMillis = System.currentTimeMillis();
        anchorNanos = System.nanoTime();
        getServer().getMessenger().registerOutgoingPluginChannel(this, TrailSample.CHANNEL);
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTick(ServerTickEndEvent event) {
        try {
            poll(event.getTickNumber());
        } catch (IOException failure) {
            stopRecording(failure);
        } finally {
            chorusConsumers.clear();
        }
    }

    private void poll(int paperTick) throws IOException {
        if (nextSampleTick == -1) {
            tick = Integer.toUnsignedLong(paperTick);
            nextSampleTick = tick;
        } else {
            // Subtraction in int space handles Paper's 32-bit tick counter wrapping.
            tick += Integer.toUnsignedLong(paperTick - lastPaperTick);
        }
        lastPaperTick = paperTick;
        if (tick < nextSampleTick) {
            return;
        }
        if (tick > nextSampleTick) {
            for (Session session : sessions.values()) {
                session.finish(2);
            }
            closeClock();
            long excess = (tick - nextSampleTick) % STEP;
            if (excess != 0) {
                nextSampleTick = tick + STEP - excess;
                return;
            }
        }
        nextSampleTick = tick + STEP;

        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - anchorNanos);
        if (clock == null || elapsed - clockStartMillis >= CLOCK_ROTATION_MS) {
            closeClock();
            clock = new ClockWriter(clocks.resolve(tick + ".rostolf"), run, STEP, tick, anchorMillis + elapsed);
            clockStartMillis = elapsed;
        } else {
            clock.sample(elapsed - clockStartMillis);
        }

        for (Player player : getServer().getOnlinePlayers()) {
            record(player);
        }
        if (++samplesSinceCheckpoint == CHECKPOINT_SAMPLES) {
            for (Session session : sessions.values()) {
                session.checkpoint();
            }
            samplesSinceCheckpoint = 0;
        }
    }

    private void record(Player player) throws IOException {
        UUID playerId = player.getUniqueId();
        var location = player.getLocation();
        var currentWorld = player.getWorld();
        UUID world = currentWorld.getUID();
        Position position = new Position(location.getBlockX(), location.getBlockY(), location.getBlockZ());
        int travel = travel(player);
        Session session = sessions.computeIfAbsent(playerId, ignored -> new Session(2));

        if (session.world != null && !session.world.equals(world)) {
            session.finish(1);
        }
        boolean startsSegment = session.writer == null || session.discontinuity != 0;
        if (session.writer == null) {
            Path directory = Files.createDirectories(recordings.resolve(playerId.toString()));
            Path file = directory.resolve(run + "-" + tick + ".elaina");
            session.writer = new JourneyWriter(file, playerId, world, run, tick, STEP, KEYFRAME_INTERVAL,
                    session.entry, position, travel);
            session.world = world;
        } else {
            session.writer.sample(position, travel, session.discontinuity);
        }
        session.discontinuity = 0;
        var sample = new TrailSample(currentWorld.getKey().toString(), position.x(), position.y(), position.z(),
                startsSegment);
        sendTrailSample(player, session, sample);
    }

    private void sendTrailSample(Player player, Session session, TrailSample sample) {
        if (!player.getListeningPluginChannels().contains(TrailSample.CHANNEL)) {
            if (session.pendingTrail.size() == TRAIL_BACKLOG) {
                session.pendingTrail.removeFirst();
                session.trailGap = true;
            }
            session.pendingTrail.addLast(sample);
            return;
        }
        while (!session.pendingTrail.isEmpty()) {
            var pending = session.pendingTrail.removeFirst();
            player.sendPluginMessage(this, TrailSample.CHANNEL, pending.encode(session.trailGap));
            session.trailGap = false;
        }
        player.sendPluginMessage(this, TrailSample.CHANNEL, sample.encode(false));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        sessions.put(event.getPlayer().getUniqueId(), new Session(0));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        Session session = sessions.remove(id);
        chorusConsumers.remove(id);
        finish(session, 2);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        finish(sessions.computeIfAbsent(event.getPlayer().getUniqueId(), ignored -> new Session(1)), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (event.getItem().getType() == Material.CHORUS_FRUIT) {
            chorusConsumers.add(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getTo() == null || !Objects.equals(event.getFrom().getWorld(), event.getTo().getWorld())) {
            return;
        }
        UUID id = event.getPlayer().getUniqueId();
        int cause = switch (event.getCause()) {
            case ENDER_PEARL -> 2;
            case CONSUMABLE_EFFECT -> chorusConsumers.remove(id) ? 3 : 7;
            case COMMAND -> 4;
            case PLUGIN -> 6;
            default -> 7;
        };
        discontinuity(id, cause);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerPostRespawnEvent event) {
        discontinuity(event.getPlayer().getUniqueId(), 5);
    }

    private void discontinuity(UUID id, int cause) {
        Session session = sessions.get(id);
        if (session != null && session.writer != null) {
            session.discontinuity = cause;
        }
    }

    private static int travel(Player player) {
        Entity vehicle = player.getVehicle();
        if (vehicle != null) {
            return switch (vehicle) {
                case Boat ignored -> 3;
                case Minecart ignored -> 4;
                case Horse ignored -> 5;
                case Donkey ignored -> 6;
                case Mule ignored -> 6;
                case Camel ignored -> 7;
                case Pig ignored -> 8;
                case Strider ignored -> 9;
                default -> vehicle.getType() == EntityType.CAMEL_HUSK ? 7 : 12;
            };
        }
        if (player.getGameMode() == GameMode.SPECTATOR) return 11;
        if (player.isFlying() && player.getGameMode() == GameMode.CREATIVE) return 10;
        if (player.isGliding()) return 2;
        if (player.isSwimming()) return 1;
        return 0;
    }

    private void finish(Session session, int nextEntry) {
        if (session == null) {
            return;
        }
        try {
            session.finish(nextEntry);
        } catch (IOException failure) {
            stopRecording(failure);
        }
    }

    private void closeClock() throws IOException {
        if (clock != null) {
            ClockWriter previous = clock;
            clock = null;
            previous.close();
        }
    }

    private void stopRecording(IOException failure) {
        getLogger().log(Level.SEVERE, "JRNY storage failed. Stopping recording.", failure);
        getServer().getPluginManager().disablePlugin(this);
    }

    @Override
    public void onDisable() {
        for (Session session : sessions.values()) {
            try {
                session.finish(2);
            } catch (IOException failure) {
                getLogger().log(Level.SEVERE, "Cannot finish a player recording.", failure);
            }
        }
        sessions.clear();
        chorusConsumers.clear();
        try {
            closeClock();
        } catch (IOException failure) {
            getLogger().log(Level.SEVERE, "Cannot finish the master clock.", failure);
        }
    }
}
