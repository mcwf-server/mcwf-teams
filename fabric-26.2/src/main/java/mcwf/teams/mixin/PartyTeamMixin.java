package mcwf.teams.mixin;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.ftb.mods.ftbteams.data.PartyTeam;
import mcwf.teams.BeaconRules;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Stops locked players accepting party invites. Only the one-arg join (the player's own /ftbteams party join) is
 * blocked; admin {@code /ftbteams force-add} uses join(ServerPlayer, NameAndId) and still works.
 */
@Mixin(PartyTeam.class)
abstract class PartyTeamMixin {
    @Inject(method = "join(Lnet/minecraft/server/level/ServerPlayer;)I", at = @At("HEAD"))
    private void mcwfTeams$blockLockedJoin(ServerPlayer player, CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
        Component reason = BeaconRules.blockJoin(player);
        if (reason != null) throw new SimpleCommandExceptionType(reason).create();
    }
}
