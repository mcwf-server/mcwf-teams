package mcwf.teams.gametest;

import dev.ftb.mods.ftblibrary.icon.Color4I;
import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import dev.ftb.mods.ftbteams.api.Team;
import mcwf.teams.BeaconRules;
import mcwf.teams.McwfConfig;
import mcwf.teams.ModContent;
import mcwf.teams.block.TeamBeaconBlockEntity;
import mcwf.teams.data.BeaconData;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * The Team Beacon through a real client: placing the item, trying to break it in creative, the assignment menu
 * (op and party-owner views, unassign/assign clicks), a real bed click, real death and respawn at the beacon, real HBM
 * mini-nuke and full nuke, then death after the beacon fell (cast out, locked) and the admin unlock.
 *
 * <p>Runs on a dedicated server (every packet encoded, real op/deop) and in singleplayer. Screenshots land in
 * build/run/clientGameTest/screenshots.
 */
public class TeamBeaconClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("mcwf-teams-gametest");
    private static final int SLOT_UNASSIGN = 50;
    /** System chat the client received (filled on the client thread, read on the test thread). */
    private static final java.util.List<String> CHAT = new java.util.concurrent.CopyOnWriteArrayList<>();

    @Override
    public void runTest(ClientGameTestContext ctx) {
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) CHAT.add(message.getString());
        });
        try {
            try (TestDedicatedServerContext server = ctx.worldBuilder().createServer();
                 TestDedicatedServerConnection connection = server.connect()) {
                connection.waitForChunksRender();
                run(ctx, server, "dedicated", true);
            }
            // Cheats on, so the host is an op (vanilla /op only exists on dedicated servers).
            try (TestSingleplayerContext sp = ctx.worldBuilder().adjustSettings(s -> s.setAllowCommands(true)).create()) {
                sp.getConnection().waitForChunksRender();
                run(ctx, sp.getServer(), "singleplayer", false);
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void run(ClientGameTestContext ctx, TestServerContext server, String label, boolean dedicated) throws Exception {
        String name = server.computeOnServer(s -> player(s).getScoreboardName());
        if (dedicated) server.runCommand("op " + name);
        server.runCommand("gamemode creative " + name);
        server.runCommand("gamerule immediate_respawn false");
        server.runCommand("gamerule respawn_radius 0");
        server.runCommand("time set day");
        ctx.waitTicks(5);
        check(server.computeOnServer(s -> BeaconRules.isAdmin(player(s))), "test player should be an op");

        UUID teamId = server.computeOnServer(s -> FTBTeamsAPI.api().getManager()
                .createPartyTeam(player(s), "alpha", "", Color4I.rgb(0xE03030)).getId());

        // Beacon 20 blocks east of spawn, so a world-spawn respawn is clearly distinguishable from a beacon one.
        BlockPos beacon = server.computeOnServer(s -> {
            ServerPlayer p = player(s);
            int x = p.getBlockX() + 20, z = p.getBlockZ();
            return new BlockPos(x, p.level().getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z);
        });
        teleport(ctx, server, name, beacon.offset(-3, 0, 0), beacon);

        // ---- 1. Place the real item: assigned to the placer's party.
        server.runCommand("give " + name + " mcwf_teams:team_beacon");
        ctx.waitTicks(5);
        selectSlot(ctx, 0);
        use(ctx, beacon.below(), Direction.UP);
        ctx.waitTicks(10);
        check(server.computeOnServer(s -> level(s).getBlockState(beacon).is(ModContent.TEAM_BEACON)), "beacon was not placed");
        check(assignedTo(server, beacon, teamId), "placing should assign the beacon to the placer's team");
        ctx.takeScreenshot("mcwf-beacon-" + label + "-01-placed");
        step(label, "placed + auto-assigned");

        // ---- 2. Creative break attempt from the client: refused, block resyncs.
        ctx.runOnClient(mc -> mc.gameMode.startDestroyBlock(beacon, Direction.UP));
        ctx.waitTicks(10);
        check(server.computeOnServer(s -> level(s).getBlockState(beacon).is(ModContent.TEAM_BEACON)), "creative player broke the beacon");
        check(ctx.computeOnClient(mc -> mc.level.getBlockState(beacon).is(ModContent.TEAM_BEACON)), "client still shows the beacon broken");
        step(label, "creative break refused");

        // ---- 3. Op menu: shows the team (assigned, glinting) and an Unassign button; unassign, then reassign.
        selectSlot(ctx, 1); // empty hand
        openMenu(ctx, beacon);
        ItemStack teamIcon = menuItem(ctx, 0);
        check(teamIcon.getHoverName().getString().contains("alpha"), "menu slot 0 should be alpha, was " + teamIcon.getHoverName().getString());
        check(Boolean.TRUE.equals(teamIcon.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)), "assigned team should glint");
        check(menuItem(ctx, SLOT_UNASSIGN).is(Items.BARRIER), "op should see the Unassign button");
        ctx.takeScreenshot("mcwf-beacon-" + label + "-02-menu-op");
        click(ctx, SLOT_UNASSIGN);
        check(!assignedTo(server, beacon, teamId), "Unassign should clear the beacon");
        openMenu(ctx, beacon);
        click(ctx, 0);
        check(assignedTo(server, beacon, teamId), "clicking alpha should assign the beacon");
        step(label, "op menu unassign + assign");

        // ---- 4. Party owner without op: sees only their own team, no Unassign.
        if (dedicated) {
            server.runCommand("deop " + name);
            ctx.waitTicks(10);
            openMenu(ctx, beacon);
            check(menuItem(ctx, 0).getHoverName().getString().contains("alpha"), "owner should see their team");
            check(menuItem(ctx, SLOT_UNASSIGN).isEmpty(), "non-op owner must not get Unassign");
            ctx.takeScreenshot("mcwf-beacon-" + label + "-03-menu-owner");
            ctx.setScreen(() -> null);
            ctx.waitTicks(5);
            server.runCommand("op " + name);
            ctx.waitTicks(10);
            step(label, "owner menu");
        }

        // ---- 5. Activate. alpha has a beacon, so no "has no Team Beacon" warning. A real bed click must not move the spawn.
        CHAT.clear();
        server.runCommand("teambeacon activate");
        ctx.waitTicks(5);
        check(CHAT.stream().anyMatch(m -> m.contains("Team Beacons are now ACTIVE")), "activation message missing; chat: " + CHAT);
        check(CHAT.stream().noneMatch(m -> m.contains("has no Team Beacon")), "false beaconless warning on activate; chat: " + CHAT);
        server.runCommand("gamemode survival " + name);
        server.runCommand("give " + name + " minecraft:red_bed");
        ctx.waitTicks(5);
        BlockPos bedFoot = beacon.offset(-2, 0, 2);
        selectSlot(ctx, 1);
        use(ctx, bedFoot.below(), Direction.UP);
        ctx.waitTicks(5);
        check(server.computeOnServer(s -> level(s).getBlockState(bedFoot).is(net.minecraft.tags.BlockTags.BEDS)), "bed was not placed");
        selectSlot(ctx, 2);
        use(ctx, bedFoot, Direction.UP);
        ctx.waitTicks(5);
        check(server.computeOnServer(s -> player(s).getRespawnConfig() == null), "a bed set the spawn of a beacon-bound player");
        step(label, "bed spawn blocked");

        // ---- 6. Real death far from the beacon: respawn at the beacon.
        teleport(ctx, server, name, beacon.offset(-40, 0, 0), beacon);
        server.runCommand("kill " + name);
        ctx.waitTicks(30);
        respawn(ctx);
        Vec3 at = ctx.computeOnClient(mc -> mc.player.position());
        check(at.distanceTo(Vec3.atCenterOf(beacon)) < 3.5, "should respawn at the beacon " + beacon + ", got " + at);
        check(server.computeOnServer(s -> BeaconRules.partyTeam(player(s).getUUID()).isPresent()), "still in the team after a protected death");
        look(ctx, beacon);
        ctx.takeScreenshot("mcwf-beacon-" + label + "-04-respawned-at-beacon");
        step(label, "respawn at beacon");

        // ---- 7. Nukes. Watch from 60 blocks away in creative.
        server.runCommand("gamemode creative " + name);
        teleport(ctx, server, name, beacon.offset(-60, 10, 0), beacon);
        if (FabricLoader.getInstance().isModLoaded("hbm")) {
            // Real HBM high-yield mini-nuke (the biggest: spawns an MK5 blast of radius 35, 6 blocks off): below the
            // default threshold, beacon survives. Proper nukes only. Pin the shipped default: an old
            // config/mcwf_teams.json in the run dir would otherwise override it.
            float threshold = new McwfConfig().nukeMinRadius;
            server.runOnServer(s -> McwfConfig.get().nukeMinRadius = threshold);
            server.runOnServer(s -> hbm(s, "com.hbm.explosion.ExplosionNukeSmall", beacon, null));
            ctx.waitTicks(20);
            server.waitFor(s -> !mk5Running(s), 1200);
            ctx.waitTicks(20);
            check(assignedTo(server, beacon, teamId), "a high-yield mini-nuke must not destroy the beacon");
            ctx.takeScreenshot("mcwf-beacon-" + label + "-05-after-mini-nuke");
            step(label, "real mini-nuke: survived");

            // The MK5 scenarios below use radius 40 to keep the blasts quick, which is under the default threshold
            // (proper nukes are 100+), so lower it for them.
            server.runOnServer(s -> McwfConfig.get().nukeMinRadius = 40.0F);

            // Real HBM full nuke (MK5, radius 40) 25 blocks from a beacon in a 2-thick crying-obsidian shell. Judged after
            // the blast: the inner shell holds, so the beacon must survive.
            server.runOnServer(s -> shell(s, beacon, 2, Blocks.CRYING_OBSIDIAN));
            server.runOnServer(s -> hbm(s, "com.hbm.entity.logic.EntityNukeExplosionMK5", beacon.offset(25, 0, 0), 40));
            server.waitFor(s -> !mk5Running(s), 1200);
            ctx.waitTicks(20);
            check(assignedTo(server, beacon, teamId), "a beacon shielded from the MK5 blast must survive");
            // The blast may eat the outer layer; what matters is that a protecting block between it and the beacon
            // still stands once HBM's explosion entity is gone (so the beacon wasn't judged before the blast ended).
            var inner = server.computeOnServer(s -> level(s).getBlockState(beacon.east()));
            check(!inner.isAir() && !inner.liquid() && !inner.canBeReplaced(),
                    "the inner shell facing the blast should still stand after the blast finished, found " + inner);
            LOG.info("[GAMETEST-BEACON-CLIENT] inner shell after blast: {}, outer: {}", inner,
                    server.computeOnServer(s -> level(s).getBlockState(beacon.east(2))));
            ctx.takeScreenshot("mcwf-beacon-" + label + "-05b-shielded-nuke");
            server.runOnServer(s -> shell(s, beacon, 2, Blocks.AIR));
            step(label, "real MK5 nuke: shielded beacon survived");

            // Real HBM full nuke (MK5, radius 40), right at the beacon.
            server.runOnServer(s -> hbm(s, "com.hbm.entity.logic.EntityNukeExplosionMK5", beacon, 40));
            server.waitFor(s -> BeaconData.get().beacon(teamId).isEmpty(), 1200);
            ctx.waitTicks(40);
            ctx.takeScreenshot("mcwf-beacon-" + label + "-06-after-nuke");
            step(label, "real MK5 nuke: destroyed");
            server.runOnServer(s -> McwfConfig.get().nukeMinRadius = threshold);
        } else {
            LOG.warn("[GAMETEST-BEACON-CLIENT] HBM not loaded; destroying via /teambeacon destroy instead");
            server.runCommand("teambeacon destroy alpha");
            ctx.waitTicks(5);
        }
        check(server.computeOnServer(s -> !level(s).getBlockState(beacon).is(ModContent.TEAM_BEACON)), "beacon block should be gone");
        check(server.computeOnServer(s -> BeaconData.get().beacon(teamId).isEmpty()), "beacon record should be gone");

        // ---- 8. Death without a beacon: cast out to independent, locked, normal respawn.
        server.runCommand("gamemode survival " + name);
        teleport(ctx, server, name, beacon.offset(-40, 0, 0), beacon);
        server.runCommand("kill " + name);
        ctx.waitTicks(30);
        check(server.computeOnServer(s -> BeaconRules.partyTeam(player(s).getUUID()).isEmpty()), "should be independent after dying");
        check(server.computeOnServer(s -> BeaconData.get().isLocked(player(s).getUUID())), "should be locked");
        check(server.computeOnServer(s -> FTBTeamsAPI.api().getManager().getTeamByID(teamId).map(t -> !t.isValid()).orElse(true)),
                "alpha (single member) should be disbanded");
        respawn(ctx);
        Vec3 spawn = ctx.computeOnClient(mc -> mc.player.position());
        check(spawn.distanceTo(Vec3.atCenterOf(beacon)) > 10, "independent player should respawn normally, got " + spawn);
        ctx.takeScreenshot("mcwf-beacon-" + label + "-07-independent");
        step(label, "cast out + locked");

        // ---- 9. Locked: the real /ftbteams party create, typed by the player, is refused. Admin unlock lets it through.
        // (Sent from the client: with `execute as`, Brigadier checks FTB's requires(hasNoParty) against the console.)
        playerCommand(ctx, "ftbteams party create beta");
        ctx.waitTicks(5);
        check(server.computeOnServer(s -> BeaconRules.partyTeam(player(s).getUUID()).isEmpty()), "a locked player created a party");
        server.runCommand("teambeacon unlock " + name);
        playerCommand(ctx, "ftbteams party create beta");
        ctx.waitTicks(5);
        check(server.computeOnServer(s -> BeaconRules.partyTeam(player(s).getUUID()).map(t -> t.getName().getString()).orElse("").equals("beta")),
                "after unlock the player should be able to create a party");
        step(label, "locked create refused, unlock works");

        server.runCommand("teambeacon deactivate");
        LOG.info("[GAMETEST-BEACON-CLIENT] {} PASS", label);
    }

    // ------------------------------------------------------------------ helpers

    private static void hbm(MinecraftServer s, String cls, BlockPos at, Integer mk5Radius) throws ReflectiveOperationException {
        ServerLevel level = level(s);
        double x = at.getX() + 0.5, y = at.getY(), z = at.getZ() + 0.5;
        Class<?> c = Class.forName(cls);
        if (mk5Radius == null) {
            Class<?> params = Class.forName("com.hbm.explosion.ExplosionNukeSmall$MukeParams");
            Object high = c.getField("PARAMS_HIGH").get(null);
            c.getMethod("explode", net.minecraft.world.level.Level.class, double.class, double.class, double.class, params)
                    .invoke(null, level, x + 6, y, z, high);
        } else {
            Entity nuke = (Entity) c.getMethod("statFac", net.minecraft.world.level.Level.class, int.class, double.class, double.class, double.class)
                    .invoke(null, level, mk5Radius, x, y, z);
            level.addFreshEntity(nuke);
        }
    }

    /** Fills the cube of the given thickness around the beacon (not the beacon itself) with a block. */
    private static void shell(MinecraftServer s, BlockPos beacon, int thickness, net.minecraft.world.level.block.Block block) {
        BlockPos.betweenClosed(beacon.offset(-thickness, -thickness, -thickness), beacon.offset(thickness, thickness, thickness)).forEach(p -> {
            if (!p.equals(beacon)) level(s).setBlockAndUpdate(p, block.defaultBlockState());
        });
    }

    private static boolean mk5Running(MinecraftServer s) {
        for (Entity e : level(s).getAllEntities()) {
            if (e.getClass().getName().equals("com.hbm.entity.logic.EntityNukeExplosionMK5")) return true;
        }
        return false;
    }

    private static boolean assignedTo(TestServerContext server, BlockPos pos, UUID teamId) {
        return server.computeOnServer(s -> level(s).getBlockEntity(pos) instanceof TeamBeaconBlockEntity be
                && teamId.equals(be.getTeamId())
                && BeaconData.get().beacon(teamId).filter(l -> l.pos().equals(pos)).isPresent());
    }

    private static void openMenu(ClientGameTestContext ctx, BlockPos beacon) {
        use(ctx, beacon, Direction.UP);
        ctx.waitForScreen(ContainerScreen.class);
        ctx.waitTicks(3);
    }

    private static ItemStack menuItem(ClientGameTestContext ctx, int slot) {
        return ctx.computeOnClient(mc -> mc.gui.screen() instanceof ContainerScreen cs ? cs.getMenu().getSlot(slot).getItem().copy() : ItemStack.EMPTY);
    }

    private static void click(ClientGameTestContext ctx, int slot) {
        ctx.runOnClient(mc -> {
            ChestMenu menu = ((ContainerScreen) mc.gui.screen()).getMenu();
            mc.gameMode.handleContainerInput(menu.containerId, slot, 0, ContainerInput.PICKUP, mc.player);
        });
        ctx.waitTicks(10);
        ctx.setScreen(() -> null);
        ctx.waitTicks(3);
    }

    private static void use(ClientGameTestContext ctx, BlockPos pos, Direction face) {
        look(ctx, pos);
        ctx.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(pos).relative(face, 0.5), face, pos, false)));
    }

    private static void look(ClientGameTestContext ctx, BlockPos pos) {
        ctx.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(pos)));
        ctx.waitTicks(2);
    }

    private static void playerCommand(ClientGameTestContext ctx, String command) {
        ctx.runOnClient(mc -> mc.player.connection.sendCommand(command));
        ctx.waitTicks(10);
    }

    private static void selectSlot(ClientGameTestContext ctx, int slot) {
        ctx.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(slot));
        ctx.waitTicks(3);
    }

    private static void teleport(ClientGameTestContext ctx, TestServerContext server, String name, BlockPos to, BlockPos facing) {
        int y = server.computeOnServer(s -> level(s).getHeight(Heightmap.Types.MOTION_BLOCKING, to.getX(), to.getZ()));
        server.runCommand("tp " + name + " " + (to.getX() + 0.5) + " " + Math.max(y, to.getY()) + " " + (to.getZ() + 0.5)
                + " facing " + facing.getX() + " " + facing.getY() + " " + facing.getZ());
        ctx.waitTicks(20);
    }

    private static void respawn(ClientGameTestContext ctx) {
        ctx.waitFor(mc -> mc.player != null && mc.player.isDeadOrDying(), 100);
        ctx.runOnClient(mc -> mc.player.respawn());
        ctx.waitFor((Minecraft mc) -> mc.player != null && mc.player.isAlive(), 200);
        ctx.setScreen(() -> null);
        ctx.waitTicks(20);
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().get(0);
    }

    private static ServerLevel level(MinecraftServer server) {
        return server.overworld();
    }

    private static void step(String label, String what) {
        LOG.info("[GAMETEST-BEACON-CLIENT] {}: ok: {}", label, what);
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
