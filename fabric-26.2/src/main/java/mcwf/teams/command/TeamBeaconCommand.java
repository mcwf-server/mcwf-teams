package mcwf.teams.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import dev.ftb.mods.ftbteams.api.Team;
import dev.ftb.mods.ftbteams.data.PartyTeam;
import mcwf.teams.BeaconRules;
import mcwf.teams.data.BeaconData;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * /teambeacon (ops only):
 * <pre>
 *   activate | deactivate | status | list
 *   remove &lt;team&gt;     remove a team's beacon (team becomes beaconless)
 *   destroy &lt;team&gt;    destroy a team's beacon as a nuke would (for testing)
 *   unlock &lt;player&gt;   let a player cast out to independent create/join parties again
 * </pre>
 */
public final class TeamBeaconCommand {
    private static final SimpleCommandExceptionType NOT_READY =
            new SimpleCommandExceptionType(Component.literal("FTB Teams isn't loaded yet"));
    private static final DynamicCommandExceptionType NO_TEAM =
            new DynamicCommandExceptionType(name -> Component.literal("No party team named '" + name + "'"));
    private static final DynamicCommandExceptionType NO_BEACON =
            new DynamicCommandExceptionType(name -> Component.literal("Team '" + name + "' has no Team Beacon"));

    private TeamBeaconCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("teambeacon")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("activate").executes(ctx -> setActive(ctx, true)))
                .then(Commands.literal("deactivate").executes(ctx -> setActive(ctx, false)))
                .then(Commands.literal("status").executes(TeamBeaconCommand::status))
                .then(Commands.literal("list").executes(TeamBeaconCommand::list))
                .then(Commands.literal("remove").then(teamArg().executes(ctx -> {
                    Team team = team(ctx);
                    if (!BeaconRules.adminRemove(ctx.getSource().getServer(), team.getId())) throw NO_BEACON.create(team.getShortName());
                    return 1;
                })))
                .then(Commands.literal("destroy").then(teamArg().executes(ctx -> {
                    Team team = team(ctx);
                    if (!BeaconRules.adminDestroy(ctx.getSource().getServer(), team.getId())) throw NO_BEACON.create(team.getShortName());
                    return 1;
                })))
                .then(Commands.literal("unlock").then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer player = EntityArgument.getPlayer(ctx, "player");
                    BeaconData data = data();
                    boolean was = data.isLocked(player.getUUID());
                    data.setLocked(player.getUUID(), false);
                    ctx.getSource().sendSuccess(() -> Component.literal(was
                            ? player.getScoreboardName() + " can create and join parties again."
                            : player.getScoreboardName() + " wasn't locked."), true);
                    return was ? 1 : 0;
                }))));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> teamArg() {
        // greedyString: FTB short names contain '#' ("gremlins#14aaf677"), which word() rejects.
        return Commands.argument("team", StringArgumentType.greedyString()).suggests((ctx, builder) ->
                SharedSuggestionProvider.suggest(BeaconRules.partyTeams().stream().map(Team::getShortName), builder));
    }

    private static Team team(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        if (!BeaconRules.ftbReady()) throw NOT_READY.create();
        String name = StringArgumentType.getString(ctx, "team").trim();
        return resolveTeam(name).orElseThrow(() -> NO_TEAM.create(name));
    }

    /**
     * A party team by FTB short name ("gremlins#14aaf677"), by UUID, or by display name ("gremlins", case-insensitive,
     * only when exactly one party has that name).
     */
    public static Optional<PartyTeam> resolveTeam(String name) {
        List<PartyTeam> parties = BeaconRules.partyTeams();
        for (PartyTeam t : parties) {
            if (t.getShortName().equalsIgnoreCase(name) || t.getId().toString().equalsIgnoreCase(name)) return Optional.of(t);
        }
        List<PartyTeam> byName = parties.stream().filter(t -> t.getName().getString().equalsIgnoreCase(name)).toList();
        return byName.size() == 1 ? Optional.of(byName.getFirst()) : Optional.empty();
    }

    private static BeaconData data() throws CommandSyntaxException {
        BeaconData data = BeaconData.get();
        if (data == null) throw NOT_READY.create();
        return data;
    }

    private static int setActive(CommandContext<CommandSourceStack> ctx, boolean active) throws CommandSyntaxException {
        if (data().isActive() == active) {
            ctx.getSource().sendFailure(Component.literal("Team Beacons are already " + (active ? "active" : "inactive") + "."));
            return 0;
        }
        BeaconRules.setActive(ctx.getSource().getServer(), active);
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        BeaconData data = data();
        MinecraftServer server = ctx.getSource().getServer();
        List<PartyTeam> beaconless = BeaconRules.beaconlessTeams(server);
        MutableComponent msg = Component.literal("Team Beacons: ")
                .append(data.isActive() ? Component.literal("ACTIVE").withStyle(ChatFormatting.GREEN)
                        : Component.literal("inactive").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal("\nBeacons placed: " + data.beacons().size()))
                .append(Component.literal("\nParty teams without a beacon: " + beaconless.size()))
                .append(Component.literal("\nPlayers locked as independent: " + data.lockedPlayers().size()));
        ctx.getSource().sendSuccess(() -> msg, false);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        BeaconData data = data();
        MinecraftServer server = ctx.getSource().getServer();
        MutableComponent msg = Component.literal("Party teams:");
        for (PartyTeam team : BeaconRules.partyTeams()) {
            msg.append("\n - ").append(team.getColoredName()).append(": ");
            msg.append(BeaconRules.intactBeacon(server, team.getId())
                    .<Component>map(loc -> Component.literal(loc.describe()).withStyle(ChatFormatting.GREEN))
                    .orElse(Component.literal("no beacon").withStyle(ChatFormatting.RED)));
        }
        if (!data.lockedPlayers().isEmpty()) {
            msg.append("\nLocked as independent:");
            for (UUID id : data.lockedPlayers()) {
                ServerPlayer online = server.getPlayerList().getPlayer(id);
                msg.append("\n - " + (online != null ? online.getScoreboardName() : id.toString()));
            }
        }
        ctx.getSource().sendSuccess(() -> msg, false);
        return 1;
    }
}
