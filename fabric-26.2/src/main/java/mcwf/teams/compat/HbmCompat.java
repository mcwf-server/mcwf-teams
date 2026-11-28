package mcwf.teams.compat;

import mcwf.teams.BeaconRules;
import mcwf.teams.McwfTeams;
import net.minecraft.server.level.ServerLevel;

import java.lang.reflect.Proxy;

/**
 * Hooks HBM's Nuclear Tech {@code com.hbm.api.explosion.NukeDetonations} API. HBM calls it for full nuclear
 * detonations (the MK5 nuke explosion) and for mini-nukes; {@link BeaconRules#onNukeDetonated} filters by radius.
 *
 * <p>Bound reflectively so there's no compile-time dependency on HBM (it isn't on a public Maven) and the mod runs
 * without it. HBM's nuke rays respect explosion resistance, so without this hook a nuke could never break a beacon.
 */
public final class HbmCompat {
    private HbmCompat() {
    }

    public static void register() {
        try {
            Class<?> api = Class.forName("com.hbm.api.explosion.NukeDetonations");
            Class<?> listenerType = Class.forName("com.hbm.api.explosion.NukeDetonations$Listener");
            Object listener = Proxy.newProxyInstance(HbmCompat.class.getClassLoader(), new Class<?>[]{listenerType},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "detonated" -> {
                            // detonated(ServerLevel level, double x, double z, float radius)
                            BeaconRules.onNukeDetonated((ServerLevel) args[0], (double) args[1], (double) args[2], (float) args[3]);
                            yield null;
                        }
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "mcwf_teams NukeDetonations listener";
                        default -> null;
                    });
            api.getMethod("register", listenerType).invoke(null, listener);
            McwfTeams.LOGGER.info("Hooked HBM nuclear detonations for Team Beacon destruction");
        } catch (ReflectiveOperationException | LinkageError ex) {
            McwfTeams.LOGGER.error("HBM is installed but its NukeDetonations API couldn't be hooked; "
                    + "Team Beacons will be indestructible by nukes", ex);
        }
    }
}
