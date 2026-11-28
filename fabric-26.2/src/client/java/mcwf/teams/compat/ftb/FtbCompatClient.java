package mcwf.teams.compat.ftb;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;

/**
 * 26.2 replacements for client members FTB Library 26.1.2 calls but 26.2 moved (screen/toasts moved from
 * {@code Minecraft} to {@code Minecraft.gui}, chat to {@code Gui.hud}). See {@link FtbCompatPlugin}.
 */
public final class FtbCompatClient {
    private FtbCompatClient() {
    }

    /** Was the field {@code Minecraft.screen}. */
    public static Screen minecraftScreen(Minecraft mc) {
        return mc.gui.screen();
    }

    /** Was {@code Minecraft.setScreen(Screen)}. */
    public static void minecraftSetScreen(Minecraft mc, Screen screen) {
        mc.gui.setScreen(screen);
    }

    /** Was {@code Minecraft.getToastManager()}. */
    public static ToastManager minecraftGetToastManager(Minecraft mc) {
        return mc.gui.toastManager();
    }

    /** Was {@code Gui.getChat()}. */
    public static ChatComponent guiGetChat(Gui gui) {
        return gui.hud.getChat();
    }

    /** Was {@code I18n.exists(String)}. */
    public static boolean i18nExists(String key) {
        return Language.getInstance().has(key);
    }
}
