package mcwf.teams.compat;

import mcwf.teams.McwfTeams;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Whether a nuclear blast actually reaches a Team Beacon, using HBM's own ray model
 * ({@code ExplosionNukeRayBatched.cacheChunksTick}) so that a beacon is destroyed exactly when the blast would have
 * carved its way to it. Blocks that survive the blast shield the beacon.
 *
 * <p>HBM's model, per ray: it starts with {@code 0.3 * strength} energy (MK5: {@code strength = 2 * radius}) and
 * steps one block at a time out to {@code radius}. A block with explosion resistance >= 2,000,000 (bedrock, other
 * beacons) stops the ray outright. Any other block costs {@code (nukeResistance + 1)^(3r / radius) - 1}, where r is
 * the distance from the blast. The ray dies when its energy runs out, and that block survives.
 *
 * <p>Must run when HBM fires its detonation hook, before any blocks are removed. HBM traces its rays against the same
 * intact world.
 */
public final class NukeShielding {
    private static final float RESISTANCE_CUTOFF = 2_000_000f;
    private static final float INITIAL_ENERGY_FACTOR = 0.3f;
    /** Rays aimed at the beacon's centre and at points near its eight corners: any one getting through is a hit. */
    private static final double CORNER_INSET = 0.4;
    private static final MethodHandle HBM_NUKE_RESISTANCE = findHbmResistance();

    private NukeShielding() {
    }

    /**
     * @param origin   blast centre
     * @param radius   blast radius (HBM's {@code radius}); rays don't travel further than this
     * @param strength HBM's {@code strength} (MK5: 2 * radius)
     */
    public static Result reaches(ServerLevel level, Vec3 origin, BlockPos target, double radius, double strength) {
        Vec3 centre = Vec3.atCenterOf(target);
        if (centre.distanceTo(origin) > radius + 1) return new Result(false, "out of range (" + Math.round(centre.distanceTo(origin)) + " > " + Math.round(radius) + " blocks)");
        Result first = rayReaches(level, origin, target, centre, radius, strength);
        if (first.reached()) return first;
        for (int i = 0; i < 8; i++) {
            Vec3 aim = centre.add((i & 1) == 0 ? -CORNER_INSET : CORNER_INSET,
                    (i & 2) == 0 ? -CORNER_INSET : CORNER_INSET,
                    (i & 4) == 0 ? -CORNER_INSET : CORNER_INSET);
            if (rayReaches(level, origin, target, aim, radius, strength).reached()) return new Result(true, "reached past an edge");
        }
        return first;
    }

    /**
     * After a blast has finished: did it clear a path from its centre to the beacon? Lines to the beacon's centre and
     * near its corners; a line is clear if every block on it is air, liquid or replaceable (plants, fallout layers).
     * A protecting block still standing on every line means the blast was stopped before the beacon.
     */
    public static Result clearedPath(ServerLevel level, Vec3 origin, BlockPos target, double radius) {
        Vec3 centre = Vec3.atCenterOf(target);
        if (centre.distanceTo(origin) > radius + 1) return new Result(false, "out of range (" + Math.round(centre.distanceTo(origin)) + " > " + Math.round(radius) + " blocks)");
        Result first = lineClear(level, origin, target, centre);
        if (first.reached()) return first;
        for (int i = 0; i < 8; i++) {
            Vec3 aim = centre.add((i & 1) == 0 ? -CORNER_INSET : CORNER_INSET,
                    (i & 2) == 0 ? -CORNER_INSET : CORNER_INSET,
                    (i & 4) == 0 ? -CORNER_INSET : CORNER_INSET);
            if (lineClear(level, origin, target, aim).reached()) return new Result(true, "blast cleared a path past an edge");
        }
        return first;
    }

    private static Result lineClear(ServerLevel level, Vec3 origin, BlockPos target, Vec3 aim) {
        Vec3 delta = aim.subtract(origin);
        double distance = delta.length();
        if (distance < 1.0E-6) return new Result(true, "at the blast centre");
        Vec3 dir = delta.scale(1.0 / distance);
        BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
        // Half-block steps so a diagonal line can't slip between two blocks.
        for (double t = 0; t < distance; t += 0.5) {
            cell.set(Mth.floor(origin.x + dir.x * t), Mth.floor(origin.y + dir.y * t), Mth.floor(origin.z + dir.z * t));
            if (cell.equals(target)) break;
            BlockState state = level.getBlockState(cell);
            if (state.isAir() || state.liquid() || state.canBeReplaced()) continue;
            return new Result(false, "protected by " + state.getBlock() + " at " + cell.toShortString() + ", still standing after the blast");
        }
        return new Result(true, "blast cleared a path to it");
    }

    /** Whether the blast reached the beacon, and what stopped it if not (for the log). */
    public record Result(boolean reached, String detail) {
    }

    private static Result rayReaches(ServerLevel level, Vec3 origin, BlockPos target, Vec3 aim, double radius, double strength) {
        Vec3 delta = aim.subtract(origin);
        double distance = delta.length();
        if (distance < 1.0E-6) return new Result(true, "at the blast centre");
        Vec3 dir = delta.scale(1.0 / distance);
        double energy = INITIAL_ENERGY_FACTOR * strength;
        BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
        int steps = Mth.ceil(Math.min(distance, radius));
        for (int r = 0; r < steps; r++) {
            cell.set(Mth.floor(origin.x + dir.x * r), Mth.floor(origin.y + dir.y * r), Mth.floor(origin.z + dir.z * r));
            if (cell.equals(target)) return new Result(true, "line of blast clear");
            BlockState state = level.getBlockState(cell);
            if (state.isAir()) continue;
            if (state.getBlock().getExplosionResistance() >= RESISTANCE_CUTOFF) return new Result(false, "blocked by blast-proof " + state.getBlock() + " at " + cell.toShortString());
            energy -= Math.pow(nukeResistance(state) + 1.0, 3.0 * r / radius) - 1.0;
            if (energy <= 0) return new Result(false, "absorbed by " + state.getBlock() + " at " + cell.toShortString());
        }
        return new Result(distance <= radius + 1, "line of blast clear"); // the last sample sits within a block of the target
    }

    private static float nukeResistance(BlockState state) {
        if (HBM_NUKE_RESISTANCE != null) {
            try {
                return (float) HBM_NUKE_RESISTANCE.invokeExact(state);
            } catch (Throwable ignored) {
                // fall through to vanilla
            }
        }
        return state.liquid() ? 0.1f : state.getBlock().getExplosionResistance();
    }

    private static MethodHandle findHbmResistance() {
        try {
            Class<?> ray = Class.forName("com.hbm.explosion.ExplosionNukeRayBatched");
            return MethodHandles.publicLookup().findStatic(ray, "getNukeResistance", MethodType.methodType(float.class, BlockState.class));
        } catch (ClassNotFoundException ex) {
            return null; // HBM not installed
        } catch (ReflectiveOperationException | LinkageError ex) {
            McwfTeams.LOGGER.warn("Couldn't bind HBM's nuke resistance; using vanilla explosion resistance for beacon shielding", ex);
            return null;
        }
    }
}
