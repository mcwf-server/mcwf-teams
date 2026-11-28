package mcwf.teams.mixin;

import mcwf.teams.BeaconRules;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
    /** Party members respawn at their team's beacon while the system is active. */
    @Inject(method = "findRespawnPositionAndUseSpawnBlock", at = @At("HEAD"), cancellable = true)
    private void mcwfTeams$respawnAtBeacon(boolean consumeSpawnBlock, TeleportTransition.PostTeleportTransition post,
                                           CallbackInfoReturnable<TeleportTransition> cir) {
        TeleportTransition transition = BeaconRules.beaconRespawn((ServerPlayer) (Object) this, post);
        if (transition != null) cir.setReturnValue(transition);
    }

    /**
     * Blocks player-driven spawn changes (beds and respawn anchors pass showMessage=true). /spawnpoint and the
     * copy made on respawn pass false and go through, though the beacon still takes priority on respawn.
     */
    @Inject(method = "setRespawnPosition", at = @At("HEAD"), cancellable = true)
    private void mcwfTeams$restrictSpawnChange(ServerPlayer.RespawnConfig respawnConfig, boolean showMessage, CallbackInfo ci) {
        if (showMessage && respawnConfig != null && BeaconRules.blockSpawnChange((ServerPlayer) (Object) this)) {
            ci.cancel();
        }
    }
}
