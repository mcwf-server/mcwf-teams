package mcwf.teams.compat;

import mcwf.teams.BeaconRules;
import mcwf.teams.McwfTeams;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

import java.lang.reflect.Proxy;
import java.util.Comparator;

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

    private static final String MK5 = "com.hbm.entity.logic.EntityNukeExplosionMK5";

    /** The MK5 explosion entity at (x, z), or null (e.g. for HBM's small nukes, which have no entity). */
    static Entity blastEntity(ServerLevel level, double x, double z) {
        AABB column = new AABB(x - 1, level.getMinY(), z - 1, x + 1, level.getMaxY() + 1, z + 1);
        return level.getEntities((Entity) null, column, e -> e.getClass().getName().equals(MK5)).stream()
                .min(Comparator.comparingDouble(e -> Math.abs(e.getX() - x) + Math.abs(e.getZ() - z)))
                .orElse(null);
    }

    public static void register() {
        try {
            Class<?> api = Class.forName("com.hbm.api.explosion.NukeDetonations");
            Class<?> listenerType = Class.forName("com.hbm.api.explosion.NukeDetonations$Listener");
            Object listener = Proxy.newProxyInstance(HbmCompat.class.getClassLoader(), new Class<?>[]{listenerType},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "detonated" -> {
                            // detonated(ServerLevel level, double x, double z, float radius). The MK5 explosion entity that
                            // fires the hook tells us where the blast is and when it has finished.
                            ServerLevel level = (ServerLevel) args[0];
                            double x = (double) args[1], z = (double) args[2];
                            BeaconRules.onNukeDetonated(level, x, z, (float) args[3], blastEntity(level, x, z));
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
