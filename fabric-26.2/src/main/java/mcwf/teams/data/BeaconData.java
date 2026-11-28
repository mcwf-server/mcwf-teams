package mcwf.teams.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import mcwf.teams.McwfTeams;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Persistent per-world state: whether the beacon system is active, which team owns which beacon, and which players are
 * locked as independent after losing their team. Stored as JSON in {@code <world>/mcwf_teams.json} (vanilla SavedData
 * needs a DataFixTypes entry, which mods can't supply).
 */
public final class BeaconData {
    public record BeaconLocation(ResourceKey<Level> dimension, BlockPos pos) {
        public boolean is(ResourceKey<Level> dim, BlockPos p) {
            return dimension.equals(dim) && pos.equals(p);
        }

        public String describe() {
            return pos.getX() + " " + pos.getY() + " " + pos.getZ() + " (" + dimension.identifier() + ")";
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static @Nullable BeaconData instance;

    private final Path file;
    private boolean active;
    private final Map<UUID, BeaconLocation> beacons = new HashMap<>();
    private final Set<UUID> locked = new HashSet<>();

    private BeaconData(Path file) {
        this.file = file;
    }

    /** The data for the running server, or null when no server is running. */
    public static @Nullable BeaconData get() {
        return instance;
    }

    public static void load(MinecraftServer server) {
        BeaconData data = new BeaconData(server.getWorldPath(LevelResource.ROOT).resolve("mcwf_teams.json"));
        data.read();
        instance = data;
    }

    public static void unload() {
        instance = null;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
        save();
    }

    public Map<UUID, BeaconLocation> beacons() {
        return Collections.unmodifiableMap(beacons);
    }

    public Optional<BeaconLocation> beacon(UUID teamId) {
        return Optional.ofNullable(beacons.get(teamId));
    }

    /** The team whose beacon is at this location, if any. */
    public Optional<UUID> teamAt(ResourceKey<Level> dim, BlockPos pos) {
        return beacons.entrySet().stream().filter(e -> e.getValue().is(dim, pos)).map(Map.Entry::getKey).findFirst();
    }

    public void putBeacon(UUID teamId, BeaconLocation location) {
        beacons.put(teamId, location);
        save();
    }

    public boolean removeBeacon(UUID teamId) {
        boolean removed = beacons.remove(teamId) != null;
        if (removed) save();
        return removed;
    }

    public boolean isLocked(UUID playerId) {
        return locked.contains(playerId);
    }

    public Set<UUID> lockedPlayers() {
        return Collections.unmodifiableSet(locked);
    }

    public void setLocked(UUID playerId, boolean value) {
        if (value ? locked.add(playerId) : locked.remove(playerId)) save();
    }

    private void read() {
        if (!Files.exists(file)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            active = root.has("active") && root.get("active").getAsBoolean();
            if (root.has("beacons")) {
                for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("beacons").entrySet()) {
                    JsonObject b = e.getValue().getAsJsonObject();
                    ResourceKey<Level> dim = ResourceKey.create(Registries.DIMENSION, Identifier.parse(b.get("dimension").getAsString()));
                    BlockPos pos = new BlockPos(b.get("x").getAsInt(), b.get("y").getAsInt(), b.get("z").getAsInt());
                    beacons.put(UUID.fromString(e.getKey()), new BeaconLocation(dim, pos));
                }
            }
            if (root.has("locked")) {
                for (JsonElement e : root.getAsJsonArray("locked")) locked.add(UUID.fromString(e.getAsString()));
            }
        } catch (IOException | RuntimeException ex) {
            McwfTeams.LOGGER.error("Failed to read {}; starting with empty Team Beacon data", file, ex);
        }
    }

    private void save() {
        JsonObject root = new JsonObject();
        root.addProperty("active", active);
        JsonObject beaconsJson = new JsonObject();
        beacons.forEach((team, loc) -> {
            JsonObject b = new JsonObject();
            b.addProperty("dimension", loc.dimension().identifier().toString());
            b.addProperty("x", loc.pos().getX());
            b.addProperty("y", loc.pos().getY());
            b.addProperty("z", loc.pos().getZ());
            beaconsJson.add(team.toString(), b);
        });
        root.add("beacons", beaconsJson);
        JsonArray lockedJson = new JsonArray();
        locked.forEach(id -> lockedJson.add(id.toString()));
        root.add("locked", lockedJson);
        try {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(root));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            McwfTeams.LOGGER.error("Failed to save {}", file, ex);
        }
    }
}
