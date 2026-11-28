package mcwf.teams.mixin.ftbcompat;

import org.spongepowered.asm.mixin.Mixin;

/**
 * Empty: like {@link FtbClientCarrierMixin}, for FTB targets that are interfaces (Mixin requires an interface mixin
 * for those).
 */
@Mixin(targets = {
        "dev.ftb.mods.ftblibrary.client.config.gui.resource.ResourceSearchMode",
})
interface FtbClientInterfaceCarrierMixin {
}
