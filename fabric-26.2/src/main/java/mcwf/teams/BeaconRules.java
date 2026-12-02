package mcwf.teams;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import dev.ftb.mods.ftbteams.api.PartyCreationValidator;
import dev.ftb.mods.ftbteams.api.Team;
import dev.ftb.mods.ftbteams.data.PartyTeam;
import mcwf.teams.block.TeamBeaconBlockEntity;
import mcwf.teams.data.BeaconData;
import mcwf.teams.data.BeaconData.BeaconLocation;
import mcwf.teams.menu.TeamSelectMenu;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * All Team Beacon game rules. Hooks (block, mixins, events, commands, HBM) call in here.
 *
 * <p>Model: a party team is "protected" while it has an intact beacon. Once the system is active, members of a party
 * team without one (never had one, or it was destroyed) are moved to independent when they die, and locked out of
 * creating/joining parties until an admin force-adds them to a team ({@code /ftbteams force-add}) or runs
 * {@code /teambeacon unlock}.
 */
public final class BeaconRules {
    /** Set while this mod itself removes a beacon block, so the removal hook doesn't treat it as a second event. */
    private static boolean selfRemoving;

    private BeaconRules() {
    }

    // ---------------------------------------------------------------- lookups

    static @Nullable BeaconData data() {
        return BeaconData.get();
    }

    public static boolean isAdmin(ServerPlayer player) {
        return player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static boolean ftbReady() {
        return FTBTeamsAPI.api().isManagerLoaded();
    }

    public static Optional<Team> team(UUID teamId) {
        return ftbReady() ? FTBTeamsAPI.api().getManager().getTeamByID(teamId) : Optional.empty();
    }

    /** The player's party team, if they're in one (independent players have only their personal team). */
    public static Optional<PartyTeam> partyTeam(UUID playerId) {
        if (!ftbReady()) return Optional.empty();
        return FTBTeamsAPI.api().getManager().getTeamForPlayerID(playerId)
                .filter(t -> t instanceof PartyTeam).map(t -> (PartyTeam) t);
    }

    public static List<PartyTeam> partyTeams() {
        if (!ftbReady()) return List.of();
        return FTBTeamsAPI.api().getManager().getTeams().stream()
                .filter(t -> t instanceof PartyTeam && t.isValid()).map(t -> (PartyTeam) t)
                .sorted(Comparator.comparing(t -> t.getName().getString().toLowerCase()))
                .toList();
    }

    public static Component teamName(UUID teamId) {
        return team(teamId).map(Team::getColoredName).orElse(Component.literal("an unknown team"));
    }

    /**
     * The team's beacon, verified against the world (this loads the chunk). A record whose block is gone is treated
     * as destroyed on the spot, so beacons removed without triggering our hooks are still noticed.
     */
    public static Optional<BeaconLocation> intactBeacon(MinecraftServer server, UUID teamId) {
        BeaconData data = data();
        if (data == null) return Optional.empty();
        Optional<BeaconLocation> loc = data.beacon(teamId);
        if (loc.isEmpty()) return loc;
        ServerLevel level = server.getLevel(loc.get().dimension());
        if (level != null && level.getBlockEntity(loc.get().pos()) instanceof TeamBeaconBlockEntity be
                && teamId.equals(be.getTeamId())) {
            return loc;
        }
        McwfTeams.LOGGER.warn("Team Beacon for team {} is missing from {}", teamId, loc.get().describe());
        destroyed(server, teamId, Component.literal("has been destroyed"));
        return Optional.empty();
    }

    /** Whether the system is active and this player's spawn is bound to an intact team beacon. */
    public static Optional<BeaconLocation> governingBeacon(ServerPlayer player) {
        BeaconData data = data();
        if (data == null || !data.isActive()) return Optional.empty();
        return partyTeam(player.getUUID()).flatMap(t -> intactBeacon(player.level().getServer(), t.getId()));
    }

    public static boolean isLocked(UUID playerId) {
        BeaconData data = data();
        return data != null && data.isLocked(playerId);
    }

    // ---------------------------------------------------------------- messages

    static MutableComponent prefix() {
        return Component.literal("[Team Beacon] ").withStyle(ChatFormatting.GOLD);
    }

    static void broadcast(MinecraftServer server, Component message) {
        server.getPlayerList().broadcastSystemMessage(prefix().append(message), false);
    }

    static void tell(ServerPlayer player, Component message) {
        player.sendSystemMessage(prefix().append(message));
    }

    private static Component lockedMessage() {
        return Component.literal("You lost your team when its Team Beacon fell. An admin must assign you to a new team.")
                .withStyle(ChatFormatting.RED);
    }

    // ---------------------------------------------------------------- assignment

    public static void onPlaced(ServerLevel level, BlockPos pos, ServerPlayer player) {
        Optional<PartyTeam> team = partyTeam(player.getUUID());
        if (team.isPresent()) {
            assign(level, pos, team.get(), player);
        } else {
            tell(player, Component.literal("You're not in a party team, so this beacon is unassigned. "
                    + "An op can right-click it to assign a team.").withStyle(ChatFormatting.YELLOW));
        }
    }

    /** Assigns the beacon at pos to the team. Reports the outcome to the actor; returns whether it succeeded. */
    public static boolean assign(ServerLevel level, BlockPos pos, Team team, ServerPlayer actor) {
        BeaconData data = data();
        if (data == null || !(level.getBlockEntity(pos) instanceof TeamBeaconBlockEntity be)) return false;
        Optional<BeaconLocation> existing = intactBeacon(level.getServer(), team.getId());
        if (existing.isPresent() && !existing.get().is(level.dimension(), pos)) {
            tell(actor, Component.empty().append(team.getColoredName())
                    .append(Component.literal(" already has a Team Beacon at " + existing.get().describe()
                            + ". Remove it first with /teambeacon remove.").withStyle(ChatFormatting.RED)));
            return false;
        }
        UUID previous = be.getTeamId();
        if (previous != null && !previous.equals(team.getId())) {
            data.removeBeacon(previous);
            broadcast(level.getServer(), Component.empty().append(teamName(previous))
                    .append(Component.literal(" no longer has a Team Beacon (reassigned).").withStyle(ChatFormatting.YELLOW)));
        }
        be.setTeamId(team.getId());
        data.putBeacon(team.getId(), new BeaconLocation(level.dimension(), pos.immutable()));
        broadcast(level.getServer(), Component.empty().append(team.getColoredName())
                .append(Component.literal(" now has a Team Beacon. Its members will respawn there.").withStyle(ChatFormatting.GREEN)));
        return true;
    }

    public static void unassign(ServerLevel level, BlockPos pos, ServerPlayer actor) {
        BeaconData data = data();
        if (data == null || !(level.getBlockEntity(pos) instanceof TeamBeaconBlockEntity be) || be.getTeamId() == null) return;
        UUID previous = be.getTeamId();
        be.setTeamId(null);
        data.removeBeacon(previous);
        broadcast(level.getServer(), Component.empty().append(teamName(previous))
                .append(Component.literal(" no longer has a Team Beacon (unassigned by an admin).").withStyle(ChatFormatting.YELLOW)));
    }

    public static void openMenu(ServerLevel level, BlockPos pos, ServerPlayer player) {
        if (!(level.getBlockEntity(pos) instanceof TeamBeaconBlockEntity be)) return;
        UUID current = be.getTeamId();
        boolean admin = isAdmin(player);
        if (!admin) {
            Optional<PartyTeam> own = partyTeam(player.getUUID()).filter(t -> t.isOwner(player.getUUID()));
            if (own.isEmpty() || (current != null && !current.equals(own.get().getId()))) {
                Component owner = current == null ? Component.literal("no team") : teamName(current);
                tell(player, Component.literal("This Team Beacon belongs to ").append(owner)
                        .append(". Only ops and the owning party's owner can change it."));
                return;
            }
        }
        player.openMenu(new SimpleMenuProvider(
                (id, inventory, p) -> new TeamSelectMenu(id, inventory, level, pos.immutable(), admin),
                Component.literal("Assign Team Beacon")));
    }

    // ---------------------------------------------------------------- destruction

    /** Called from the block entity whenever a beacon block is removed by anything other than this mod. */
    public static void onBeaconBlockRemoved(ServerLevel level, BlockPos pos, UUID teamId) {
        BeaconData data = data();
        if (selfRemoving || data == null) return;
        if (data.beacon(teamId).filter(l -> l.is(level.dimension(), pos)).isPresent()) {
            destroyed(level.getServer(), teamId, Component.literal("has been destroyed"));
        }
    }

    /** HBM {@code NukeDetonations} hook: (x, z) is the blast centre, radius its blast radius. */
    /** A full nuke whose blast is still carving (HBM's MK5 entity is alive); beacons are judged once it finishes. */
    private record PendingNuke(ResourceKey<Level> dimension, Vec3 origin, float radius, UUID blastEntity, long deadline) {
    }

    private static final List<PendingNuke> PENDING_NUKES = new ArrayList<>();
    /** Judge anyway if an explosion entity outlives this (game ticks): 30 minutes. */
    private static final long NUKE_TIMEOUT_TICKS = 20L * 60 * 30;

    /**
     * A full nuke destroys every beacon its blast actually reaches. With HBM's MK5 explosion entity (every real full
     * nuke), that's judged after the blast has finished carving: the beacon falls if the blast cleared a path to it,
     * and survives if the blocks protecting it are still standing. Without an entity, the reach is predicted with
     * HBM's ray model instead (see {@link mcwf.teams.compat.NukeShielding}).
     *
     * @param blast the HBM explosion entity, or null
     */
    public static void onNukeDetonated(ServerLevel level, double x, double z, float radius, @Nullable Entity blast) {
        if (data() == null || radius < McwfConfig.get().nukeMinRadius) return;
        if (blast != null) {
            PENDING_NUKES.add(new PendingNuke(level.dimension(), blast.position(), radius, blast.getUUID(),
                    level.getGameTime() + NUKE_TIMEOUT_TICKS));
            McwfTeams.LOGGER.info("Nuke (radius {}) at {}: Team Beacons will be judged when the blast finishes", radius, blast.position());
            return;
        }
        resolveNuke(level, x, Double.NaN, z, radius, false);
    }

    /** Server tick: judge beacons for nukes whose blast has finished. */
    public static void tickPendingNukes(MinecraftServer server) {
        if (PENDING_NUKES.isEmpty()) return;
        for (PendingNuke nuke : List.copyOf(PENDING_NUKES)) {
            ServerLevel level = server.getLevel(nuke.dimension());
            if (level == null) {
                PENDING_NUKES.remove(nuke);
                continue;
            }
            Entity blast = level.getEntity(nuke.blastEntity());
            if (blast != null && !blast.isRemoved() && level.getGameTime() < nuke.deadline()) continue;
            PENDING_NUKES.remove(nuke);
            McwfTeams.LOGGER.info("Nuke blast at {} finished after {} ticks ({}); judging Team Beacons", nuke.origin(),
                    level.getGameTime() - (nuke.deadline() - NUKE_TIMEOUT_TICKS),
                    blast == null ? "explosion entity gone" : blast.isRemoved() ? "explosion entity removed" : "timed out");
            resolveNuke(level, nuke.origin().x, nuke.origin().y, nuke.origin().z, nuke.radius(), true);
        }
    }

    public static void clearPendingNukes() {
        PENDING_NUKES.clear();
    }

    /**
     * @param y          blast height, or NaN if unknown (then the blast is taken as level with each beacon)
     * @param afterBlast true: the blast has finished, so look for a cleared path; false: predict with HBM's ray model
     */
    private static void resolveNuke(ServerLevel level, double x, double y, double z, float radius, boolean afterBlast) {
        BeaconData data = data();
        if (data == null) return;
        double reach = radius * McwfConfig.get().nukeRadiusScale;
        for (Map.Entry<UUID, BeaconLocation> e : List.copyOf(data.beacons().entrySet())) {
            BeaconLocation loc = e.getValue();
            if (!loc.dimension().equals(level.dimension())) continue;
            Vec3 origin = new Vec3(x, Double.isNaN(y) ? loc.pos().getY() + 0.5 : y, z);
            var result = afterBlast
                    ? mcwf.teams.compat.NukeShielding.clearedPath(level, origin, loc.pos(), reach)
                    : mcwf.teams.compat.NukeShielding.reaches(level, origin, loc.pos(), reach, 2.0 * reach);
            boolean hit = result.reached();
            McwfTeams.LOGGER.info("Nuke (radius {}) at {} vs {}'s beacon at {}: {} ({})", radius, origin, teamName(e.getKey()).getString(),
                    loc.describe(), hit ? "destroyed" : "survives", result.detail());
            if (hit) {
                destroyed(level.getServer(), e.getKey(), Component.literal("was obliterated by a nuclear detonation"));
                removeBlock(level, loc.pos());
            }
        }
    }

    /** Admin removal (no "destroyed" flavour, but the team is beaconless afterwards all the same). */
    public static boolean adminRemove(MinecraftServer server, UUID teamId) {
        BeaconData data = data();
        if (data == null) return false;
        Optional<BeaconLocation> loc = data.beacon(teamId);
        if (loc.isEmpty()) return false;
        data.removeBeacon(teamId);
        ServerLevel level = server.getLevel(loc.get().dimension());
        if (level != null) removeBlock(level, loc.get().pos());
        broadcast(server, Component.empty().append(teamName(teamId))
                .append(Component.literal("'s Team Beacon was removed by an admin.").withStyle(ChatFormatting.YELLOW)));
        warnIfActive(server, teamId);
        return true;
    }

    /** Admin "destroy" (same outcome as a nuke). Used for testing without HBM. */
    public static boolean adminDestroy(MinecraftServer server, UUID teamId) {
        BeaconData data = data();
        if (data == null) return false;
        Optional<BeaconLocation> loc = data.beacon(teamId);
        if (loc.isEmpty()) return false;
        destroyed(server, teamId, Component.literal("has been destroyed"));
        ServerLevel level = server.getLevel(loc.get().dimension());
        if (level != null) removeBlock(level, loc.get().pos());
        return true;
    }

    private static void removeBlock(ServerLevel level, BlockPos pos) {
        if (!level.getBlockState(pos).is(ModContent.TEAM_BEACON)) return;
        selfRemoving = true;
        try {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        } finally {
            selfRemoving = false;
        }
    }

    private static void destroyed(MinecraftServer server, UUID teamId, Component how) {
        BeaconData data = data();
        if (data == null || !data.removeBeacon(teamId)) return;
        broadcast(server, Component.literal("☢ ").withStyle(ChatFormatting.RED)
                .append(teamName(teamId)).append(Component.literal("'s Team Beacon ").withStyle(ChatFormatting.RED))
                .append(how.copy().withStyle(ChatFormatting.RED))
                .append(Component.literal("! Its members will become independent when they die.").withStyle(ChatFormatting.RED)));
    }

    // ---------------------------------------------------------------- spawning

    /** Mixin hook for ServerPlayer#findRespawnPositionAndUseSpawnBlock; null means "use vanilla behaviour". */
    public static @Nullable TeleportTransition beaconRespawn(ServerPlayer player, TeleportTransition.PostTeleportTransition post) {
        Optional<BeaconLocation> loc = governingBeacon(player);
        if (loc.isEmpty()) return null;
        ServerLevel level = player.level().getServer().getLevel(loc.get().dimension());
        if (level == null) return null;
        BlockPos pos = loc.get().pos();
        Vec3 spot = net.minecraft.world.level.block.RespawnAnchorBlock.findStandUpPosition(EntityTypes.PLAYER, level, pos)
                .orElse(Vec3.atBottomCenterOf(pos.above()));
        return new TeleportTransition(level, spot, Vec3.ZERO, player.getYRot(), 0.0F, post);
    }

    /** Mixin hook for ServerPlayer#setRespawnPosition (bed/anchor use). Returns true to block the change. */
    public static boolean blockSpawnChange(ServerPlayer player) {
        if (governingBeacon(player).isEmpty()) return false;
        tell(player, Component.literal("Your spawn point is bound to your Team Beacon.").withStyle(ChatFormatting.YELLOW));
        return true;
    }

    // ---------------------------------------------------------------- death / team membership

    public static void onPlayerDeath(ServerPlayer player) {
        BeaconData data = data();
        if (data == null || !data.isActive()) return;
        Optional<PartyTeam> team = partyTeam(player.getUUID());
        if (team.isEmpty() || intactBeacon(player.level().getServer(), team.get().getId()).isPresent()) return;

        PartyTeam party = team.get();
        Component name = party.getColoredName();
        try {
            party.kickPlayerForcibly(player); // transfers ownership / disbands as needed
        } catch (CommandSyntaxException ex) {
            McwfTeams.LOGGER.error("Failed to move {} out of team {}", player.getScoreboardName(), party.getShortName(), ex);
            return;
        }
        data.setLocked(player.getUUID(), true);
        broadcast(player.level().getServer(), Component.literal("☠ ").withStyle(ChatFormatting.DARK_RED)
                .append(player.getDisplayName())
                .append(Component.literal(" fell without a Team Beacon and has been cast out of ").withStyle(ChatFormatting.GRAY))
                .append(name)
                .append(Component.literal(". They are now independent.").withStyle(ChatFormatting.GRAY)));
        tell(player, lockedMessage());
    }

    public static PartyCreationValidator.CreationResult validatePartyCreation(ServerPlayer player) {
        return isLocked(player.getUUID()) ? PartyCreationValidator.CreationResult.fail(lockedMessage()) : PartyCreationValidator.PASS;
    }

    /** Mixin hook for PartyTeam#join(ServerPlayer), i.e. a player accepting an invite. Null means allowed. */
    public static @Nullable Component blockJoin(ServerPlayer player) {
        return isLocked(player.getUUID()) ? lockedMessage() : null;
    }

    /** Players can't join while locked, so a locked player ending up in a party means an admin put them there. */
    public static void onJoinedParty(UUID playerId, @Nullable ServerPlayer player, Team team) {
        BeaconData data = data();
        if (data != null && data.isLocked(playerId)) {
            data.setLocked(playerId, false);
            if (player != null) tell(player, Component.literal("You've been assigned to ").append(team.getColoredName()).append("."));
        }
        if (player != null && data != null && data.isActive()) warnPlayerIfBeaconless(player);
    }

    public static void onTeamDeleted(Team team) {
        BeaconData data = data();
        if (data == null) return;
        Optional<BeaconLocation> loc = data.beacon(team.getId());
        if (loc.isEmpty()) return;
        data.removeBeacon(team.getId());
        ServerLevel level = FTBTeamsAPI.api().getManager().getServer().getLevel(loc.get().dimension());
        if (level != null && level.getBlockEntity(loc.get().pos()) instanceof TeamBeaconBlockEntity be) {
            be.setTeamId(null);
        }
    }

    // ---------------------------------------------------------------- activation & warnings

    public static void setActive(MinecraftServer server, boolean active) {
        BeaconData data = data();
        if (data == null) return;
        data.setActive(active);
        if (active) {
            broadcast(server, Component.literal("Team Beacons are now ACTIVE. Party members respawn only at their team's beacon.")
                    .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
            for (PartyTeam team : partyTeams()) warnIfActive(server, team.getId());
        } else {
            broadcast(server, Component.literal("Team Beacons are now inactive.").withStyle(ChatFormatting.YELLOW));
        }
    }

    public static List<PartyTeam> beaconlessTeams(MinecraftServer server) {
        return partyTeams().stream().filter(t -> intactBeacon(server, t.getId()).isEmpty()).toList();
    }

    private static void warnIfActive(MinecraftServer server, UUID teamId) {
        BeaconData data = data();
        if (data == null || !data.isActive() || team(teamId).filter(Team::isPartyTeam).isEmpty()) return;
        if (intactBeacon(server, teamId).isPresent()) return; // only warn teams that really have no beacon
        broadcast(server, Component.literal("⚠ Warning: ").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                .append(teamName(teamId))
                .append(Component.literal(" has no Team Beacon! Its members will become independent when they die.")
                        .withStyle(ChatFormatting.RED)));
    }

    public static void onPlayerLogin(ServerPlayer player) {
        BeaconData data = data();
        if (data != null && data.isActive()) warnPlayerIfBeaconless(player);
    }

    private static void warnPlayerIfBeaconless(ServerPlayer player) {
        partyTeam(player.getUUID())
                .filter(t -> intactBeacon(player.level().getServer(), t.getId()).isEmpty())
                .ifPresent(t -> tell(player, Component.literal("⚠ Your team has no Team Beacon! You will become independent when you die.")
                        .withStyle(ChatFormatting.RED)));
    }
}
