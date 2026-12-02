package mcwf.teams;

import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import dev.ftb.mods.ftbteams.api.fabric.FTBTeamsEvents;
import mcwf.teams.command.TeamBeaconCommand;
import mcwf.teams.compat.HbmCompat;
import mcwf.teams.data.BeaconData;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class McwfTeams implements ModInitializer {
    public static final String MOD_ID = "mcwf_teams";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static boolean ftbHooksRegistered;

    @Override
    public void onInitialize() {
        McwfConfig.load();
        ModContent.init();

        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> TeamBeaconCommand.register(dispatcher));

        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            BeaconData.load(server);
            // FTB's API object is set up during its own init, which may run after ours; register lazily, once.
            if (!ftbHooksRegistered) {
                ftbHooksRegistered = true;
                FTBTeamsAPI.api().addPartyCreationValidator(BeaconRules::validatePartyCreation);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            BeaconRules.clearPendingNukes();
            BeaconData.unload();
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(BeaconRules::tickPendingNukes);

        // Unmineable: cancels breaking for everyone, creative included. Admins use /teambeacon remove.
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> !state.is(ModContent.TEAM_BEACON));

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) BeaconRules.onPlayerDeath(player);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> BeaconRules.onPlayerLogin(handler.player));

        // PLAYER_CHANGED_TEAM rather than PLAYER_JOINED_PARTY_TEAM: FTB only fires the latter when the player is online,
        // and admin force-adds (the way locked players get reassigned) are often for offline players.
        FTBTeamsEvents.PLAYER_CHANGED_TEAM.register(data -> {
            if (data.team() != null && data.team().isPartyTeam()) {
                BeaconRules.onJoinedParty(data.playerId(), data.player(), data.team());
            }
        });
        FTBTeamsEvents.TEAM_DELETED.register(data -> BeaconRules.onTeamDeleted(data.team()));

        if (FabricLoader.getInstance().isModLoaded("hbm")) HbmCompat.register();
    }
}
