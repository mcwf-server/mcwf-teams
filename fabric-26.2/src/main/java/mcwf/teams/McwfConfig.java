package mcwf.teams;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** {@code config/mcwf_teams.json}. Written with defaults on first launch. */
public final class McwfConfig {
    /**
     * Smallest HBM detonation blast radius that can destroy a Team Beacon. Proper nukes only: HBM's mini-nukes top out
     * at 35 (the high-yield Fat Man round and the micro missile, which spawn a small MK5 blast); the smallest proper
     * nuke is 100 (nuclear charge, nuclear missile, nuclear artillery shell). 75 sits between them.
     */
    public float nukeMinRadius = 75.0F;

    /** Beacons within (blast radius × this) blocks horizontally of a qualifying detonation are destroyed. */
    public float nukeRadiusScale = 1.0F;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static McwfConfig instance = new McwfConfig();

    public static McwfConfig get() {
        return instance;
    }

    public static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("mcwf_teams.json");
        try {
            if (Files.exists(file)) {
                McwfConfig loaded = GSON.fromJson(Files.readString(file), McwfConfig.class);
                if (loaded != null) instance = loaded;
            }
            Files.writeString(file, GSON.toJson(instance)); // also fills in any newly added keys
        } catch (IOException | RuntimeException ex) {
            McwfTeams.LOGGER.error("Failed to load {}; using defaults", file, ex);
        }
    }
}
