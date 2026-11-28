package mcwf.teams.compat.ftb;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.TeamColor;

import java.util.Locale;
import java.util.Optional;

/**
 * 26.2 replacements for Minecraft members FTB Library/Teams 26.1.2 call but 26.2 removed (common side).
 * {@link FtbCompatPlugin} rewrites FTB's call sites to these. See {@link FtbCompatPlugin} for the full list.
 */
public final class FtbCompat {
    private FtbCompat() {
    }

    /** Was {@code ChatFormatting.getColor()}: the RGB of a colour code, null for format codes/reset. */
    public static Integer chatFormattingGetColor(ChatFormatting format) {
        TextColor color = TextColor.fromLegacyFormat(format);
        return color == null ? null : color.getValue();
    }

    /** Was {@code ChatFormatting.isColor()}. */
    public static boolean chatFormattingIsColor(ChatFormatting format) {
        return TextColor.fromLegacyFormat(format) != null;
    }

    /** Was {@code PlayerTeam.setColor(ChatFormatting)}; 26.2 takes an {@code Optional<TeamColor>} (same names). */
    public static void playerTeamSetColor(PlayerTeam team, ChatFormatting format) {
        team.setColor(Optional.ofNullable(format == null ? null : TeamColor.byName(format.name().toLowerCase(Locale.ROOT))));
    }
}
