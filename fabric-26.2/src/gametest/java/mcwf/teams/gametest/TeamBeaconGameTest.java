package mcwf.teams.gametest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.ftb.mods.ftblibrary.icon.Color4I;
import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import dev.ftb.mods.ftbteams.api.Team;
import dev.ftb.mods.ftbteams.api.TeamManager;
import dev.ftb.mods.ftbteams.data.PartyTeam;
import mcwf.teams.BeaconRules;
import mcwf.teams.McwfConfig;
import mcwf.teams.ModContent;
import mcwf.teams.command.TeamBeaconCommand;
import mcwf.teams.data.BeaconData;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;

/** End-to-end run of the Team Beacon rules: placement, spawning, indestructibility, nukes, death, locking. */
public class TeamBeaconGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("mcwf-teams-gametest");

    @GameTest(maxTicks = 100)
    public void fullFlow(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        MinecraftServer server = level.getServer();
        BeaconData data = Objects.requireNonNull(BeaconData.get(), "BeaconData not loaded");
        TeamManager manager = FTBTeamsAPI.api().getManager();
        ServerPlayer alice = h.makeMockServerPlayerInLevel();
        ServerPlayer bob = h.makeMockServerPlayerInLevel();
        BlockPos rel = new BlockPos(1, 1, 1);
        BlockPos pos = h.absolutePos(rel);

        try {
            Team alpha = manager.createPartyTeam(alice, "alpha", "", Color4I.rgb(0xFF3030));
            BeaconRules.setActive(server, true);

            // Placement assigns the beacon to the placer's team.
            h.setBlock(rel, ModContent.TEAM_BEACON);
            BeaconRules.onPlaced(level, pos, alice);
            h.assertTrue(data.beacon(alpha.getId()).isPresent(), "placed beacon should be assigned to the placer's team");
            step("placement assigns team");

            // Respawn goes to the beacon (ServerPlayerMixin#findRespawnPositionAndUseSpawnBlock).
            TeleportTransition respawn = alice.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.DO_NOTHING);
            h.assertTrue(respawn.newLevel() == level && respawn.position().distanceTo(Vec3.atCenterOf(pos)) < 3.0,
                    "respawn should be at the beacon, got " + respawn.position());
            step("respawn at beacon");

            // Bed/anchor spawn changes are blocked (ServerPlayerMixin#setRespawnPosition).
            ServerPlayer.RespawnConfig before = alice.getRespawnConfig();
            alice.setRespawnPosition(new ServerPlayer.RespawnConfig(
                    LevelData.RespawnData.of(level.dimension(), pos.offset(5, 0, 5), 0, 0), false), true);
            h.assertTrue(Objects.equals(before, alice.getRespawnConfig()), "bed spawn change should be blocked");
            step("spawn change blocked");

            // Unmineable, even in creative (mock players are creative).
            alice.gameMode.destroyBlock(pos);
            h.assertBlockPresent(ModContent.TEAM_BEACON, rel);
            step("unmineable");

            // Huge vanilla explosion right next to it.
            level.explode(null, pos.getX() + 1.5, pos.getY() + 0.5, pos.getZ() + 0.5, 50.0F, Level.ExplosionInteraction.TNT);
            h.assertBlockPresent(ModContent.TEAM_BEACON, rel);
            h.assertTrue(data.beacon(alpha.getId()).isPresent(), "vanilla explosion must not destroy the beacon");
            step("survives vanilla explosion");

            // Shielded: a nuke whose rays die in a crying-obsidian shell must leave the beacon standing (radius 25,
            // 5 blocks away: 15 energy per ray, ~30 to get through crying obsidian that far out). A blast that size is
            // below the default threshold, so lower it just for this physics check. Blasts stay inside the test
            // structure: its barrier walls are blast-proof and would shield everything.
            // The shipped default, not whatever an old config/mcwf_teams.json in the run dir says; restored to it below.
            float threshold = new McwfConfig().nukeMinRadius;
            McwfConfig.get().nukeMinRadius = 25.0F;
            try {
                BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1)).forEach(p -> {
                    if (!p.equals(pos)) level.setBlockAndUpdate(p, net.minecraft.world.level.block.Blocks.CRYING_OBSIDIAN.defaultBlockState());
                });
                nuke(level, pos, 25.0F, 5);
                h.assertBlockPresent(ModContent.TEAM_BEACON, rel);
                h.assertTrue(data.beacon(alpha.getId()).isPresent(), "a beacon shielded from the blast must survive");
                BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1)).forEach(p -> {
                    if (!p.equals(pos)) level.setBlockAndUpdate(p, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                });
            } finally {
                McwfConfig.get().nukeMinRadius = threshold;
            }
            step("shielded beacon survives a full nuke");

            // Default threshold, unshielded. Mini-nukes (HBM's biggest, the high-yield Fat Man round, is 35): survive.
            // Smallest proper nuke (nuclear charge / missile, 100): destroys.
            nuke(level, pos, 15.0F, 5);
            h.assertBlockPresent(ModContent.TEAM_BEACON, rel);
            nuke(level, pos, 35.0F, 5);
            h.assertBlockPresent(ModContent.TEAM_BEACON, rel);
            h.assertTrue(data.beacon(alpha.getId()).isPresent(), "a high-yield mini-nuke must not destroy the beacon");
            nuke(level, pos, 100.0F, 5);
            h.assertTrue(!level.getBlockState(pos).is(ModContent.TEAM_BEACON), "full nuke should destroy the beacon");
            h.assertTrue(data.beacon(alpha.getId()).isEmpty(), "destroyed beacon's record should be gone");
            step("nukes: mini survives, full destroys");

            // Death without a beacon: moved to independent and locked.
            // Mock players never report "client loaded", so they ignore damage; die() is the real death path past that.
            alice.die(level.damageSources().genericKill());
            h.assertTrue(BeaconRules.partyTeam(alice.getUUID()).isEmpty(), "alice should be independent after dying");
            h.assertTrue(data.isLocked(alice.getUUID()), "alice should be locked");
            h.assertTrue(!alpha.isValid(), "alpha (alice was its only member) should be disbanded");
            step("death -> independent + locked");

            // Locked: can't create a party, can't accept an invite.
            h.assertTrue(!BeaconRules.validatePartyCreation(alice).isSuccess()
                    && BeaconRules.validatePartyCreation(alice) != dev.ftb.mods.ftbteams.api.PartyCreationValidator.PASS,
                    "locked player must fail party creation validation");
            PartyTeam bravo = (PartyTeam) manager.createPartyTeam(bob, "bravo", "", Color4I.rgb(0x3030FF));
            boolean joinBlocked = false;
            try {
                bravo.join(alice);
            } catch (CommandSyntaxException expected) {
                joinBlocked = true;
            }
            h.assertTrue(joinBlocked && BeaconRules.partyTeam(alice.getUUID()).isEmpty(), "locked player must not join a party");
            step("locked: create + join blocked");

            // Admin force-add (join with null source, as /ftbteams force-add does) works and lifts the lock.
            bravo.join(null, alice.nameAndId());
            h.assertTrue(BeaconRules.partyTeam(alice.getUUID()).map(t -> t.getId().equals(bravo.getId())).orElse(false),
                    "force-add should put alice in bravo");
            h.assertTrue(!data.isLocked(alice.getUUID()), "force-add should lift the lock");
            step("admin force-add unlocks");

            // /teambeacon <remove|destroy> <team> must accept the '#' short names its own tab-completion suggests,
            // and the plain display name.
            var source = level.getServer().createCommandSourceStack();
            for (String arg : List.of(bravo.getShortName(), "bravo", "BRAVO", bravo.getId().toString())) {
                var parse = level.getServer().getCommands().getDispatcher().parse("teambeacon destroy " + arg, source);
                h.assertTrue(parse.getReader().getRemainingLength() == 0 && parse.getExceptions().isEmpty(),
                        "'/teambeacon destroy " + arg + "' should parse");
                // FTB team data outlives the test world, so earlier runs leave other parties named "bravo": a bare
                // display name must then be refused as ambiguous rather than picking one.
                boolean byDisplayName = arg.equalsIgnoreCase("bravo");
                boolean unique = BeaconRules.partyTeams().stream().filter(t -> t.getName().getString().equalsIgnoreCase("bravo")).count() == 1;
                var resolved = TeamBeaconCommand.resolveTeam(arg);
                h.assertTrue(byDisplayName && !unique
                                ? resolved.isEmpty()
                                : resolved.map(t -> t.getId().equals(bravo.getId())).orElse(false),
                        "'" + arg + "' resolved to " + resolved.map(Team::getShortName).orElse("nothing"));
            }
            step("team argument accepts short name, display name, uuid");

            h.succeed();
        } catch (CommandSyntaxException ex) {
            h.fail("FTB command failed: " + ex.getMessage());
        } finally {
            data.setActive(false);
            data.setLocked(alice.getUUID(), false);
        }
    }

    private static void step(String name) {
        LOG.info("[GAMETEST-BEACON] ok: {}", name);
    }

    /** Fires HBM's real NukeDetonations hook when HBM is present, else calls our handler directly. */
    private static void nuke(ServerLevel level, BlockPos pos, float radius, int blocksAway) {
        double x = pos.getX() + 0.5 + blocksAway, z = pos.getZ() + 0.5;
        if (FabricLoader.getInstance().isModLoaded("hbm")) {
            try {
                Class.forName("com.hbm.api.explosion.NukeDetonations")
                        .getMethod("detonated", ServerLevel.class, double.class, double.class, float.class)
                        .invoke(null, level, x, z, radius);
                return;
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }
        BeaconRules.onNukeDetonated(level, x, z, radius, null);
    }
}
