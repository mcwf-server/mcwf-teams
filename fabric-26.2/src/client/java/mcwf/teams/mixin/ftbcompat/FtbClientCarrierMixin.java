package mcwf.teams.mixin.ftbcompat;

import org.spongepowered.asm.mixin.Mixin;

/** Empty: selects FTB Library client classes for {@link mcwf.teams.compat.ftb.FtbCompatPlugin} to rewrite. */
@Mixin(targets = {
        "dev.ftb.mods.ftblibrary.client.FTBLibraryClient",
        "dev.ftb.mods.ftblibrary.client.gui.SimpleToast",
        "dev.ftb.mods.ftblibrary.client.gui.widget.BaseScreen",
        "dev.ftb.mods.ftblibrary.client.gui.widget.ColorSelectorPanel",
        "dev.ftb.mods.ftblibrary.client.util.ClientUtils",
        "dev.ftb.mods.ftblibrary.client.config.EditableConfigGroup",
        "dev.ftb.mods.ftblibrary.client.config.editable.EditableConfigValue",
        "dev.ftb.mods.ftblibrary.client.config.editable.EditableEntityFace",
        "dev.ftb.mods.ftblibrary.client.config.gui.EditConfigScreen$ConfigGroupButton",
        "dev.ftb.mods.ftblibrary.sidebar.RegisteredSidebarButton",
        "dev.ftb.mods.ftblibrary.integration.JEIIntegration", // only loaded when JEI is installed
})
abstract class FtbClientCarrierMixin {
}
