package mcwf.teams.mixin.ftbcompat;

import org.spongepowered.asm.mixin.Mixin;

/** Empty: selects FTB classes (common side) for {@link mcwf.teams.compat.ftb.FtbCompatPlugin} to rewrite. */
@Mixin(targets = {
        "dev.ftb.mods.ftbteams.ScoreboardTeamHelper",
})
abstract class FtbCommonCarrierMixin {
}
