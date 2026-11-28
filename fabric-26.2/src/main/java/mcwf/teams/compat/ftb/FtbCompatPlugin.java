package mcwf.teams.compat.ftb;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Makes FTB Library 26.1.2.x / FTB Teams 26.1.2.x run on Minecraft 26.2. FTB has published no 26.2 build, and its
 * 26.1.2 jars reference 13 Minecraft members that 26.2 removed or moved; the first one crashes the client on its first
 * tick ({@code NoSuchFieldError: Minecraft.screen}).
 *
 * <p>The empty carrier mixins in {@code mcwf.teams.mixin.ftbcompat} select the FTB classes that contain those
 * references; this plugin's {@link #preApply} rewrites each reference to its 26.2 equivalent (a static helper in
 * {@link FtbCompat} / {@code FtbCompatClient}, or the field's new owner). Plain instruction rewriting rather than
 * {@code @Redirect}: many call sites are in static methods and lambdas, which a single redirect handler can't serve.
 *
 * <p>The list was produced by scanning both FTB jars against the 26.2 Minecraft jar for unresolvable member
 * references and stale overrides; nothing else is broken. Delete this package once FTB ships a 26.2+ build.
 */
public final class FtbCompatPlugin implements IMixinConfigPlugin {
    private static final Logger LOG = LoggerFactory.getLogger("mcwf_teams/ftb-compat");

    private static final String COMMON = "mcwf/teams/compat/ftb/FtbCompat";
    private static final String CLIENT = "mcwf/teams/compat/ftb/FtbCompatClient";
    private static final String MINECRAFT = "net/minecraft/client/Minecraft";

    /** One 26.1.2 member reference and what replaces it. A null helper owner means "retarget to newOwner". */
    private record Rewrite(int opcode, String owner, String name, String desc, String helperOwner, String helperName, String newOwner) {
        boolean matches(AbstractInsnNode insn) {
            if (insn.getOpcode() != opcode) return false;
            if (insn instanceof MethodInsnNode m) return m.owner.equals(owner) && m.name.equals(name) && m.desc.equals(desc);
            if (insn instanceof FieldInsnNode f) return f.owner.equals(owner) && (name == null || f.name.equals(name)) && f.desc.equals(desc);
            return false;
        }

        AbstractInsnNode replacement(AbstractInsnNode insn) {
            if (helperOwner == null) {
                FieldInsnNode f = (FieldInsnNode) insn;
                return new FieldInsnNode(f.getOpcode(), newOwner, f.name, f.desc);
            }
            String helperDesc = switch (opcode) {
                case Opcodes.INVOKESTATIC -> desc;                                     // same args
                case Opcodes.GETFIELD -> "(L" + owner + ";)" + desc;                   // receiver -> value
                default -> "(L" + owner + ";" + desc.substring(1);                     // receiver + args
            };
            return new MethodInsnNode(Opcodes.INVOKESTATIC, helperOwner, helperName, helperDesc, false);
        }
    }

    private static final List<Rewrite> REWRITES = List.of(
            // Minecraft.screen / setScreen / getToastManager -> Minecraft.gui.*
            new Rewrite(Opcodes.GETFIELD, MINECRAFT, "screen", "Lnet/minecraft/client/gui/screens/Screen;", CLIENT, "minecraftScreen", null),
            new Rewrite(Opcodes.INVOKEVIRTUAL, MINECRAFT, "setScreen", "(Lnet/minecraft/client/gui/screens/Screen;)V", CLIENT, "minecraftSetScreen", null),
            new Rewrite(Opcodes.INVOKEVIRTUAL, MINECRAFT, "getToastManager", "()Lnet/minecraft/client/gui/components/toasts/ToastManager;", CLIENT, "minecraftGetToastManager", null),
            // Gui.getChat -> Gui.hud.getChat
            new Rewrite(Opcodes.INVOKEVIRTUAL, "net/minecraft/client/gui/Gui", "getChat", "()Lnet/minecraft/client/gui/components/ChatComponent;", CLIENT, "guiGetChat", null),
            // I18n.exists -> Language.has
            new Rewrite(Opcodes.INVOKESTATIC, "net/minecraft/client/resources/language/I18n", "exists", "(Ljava/lang/String;)Z", CLIENT, "i18nExists", null),
            // ChatFormatting colour accessors -> TextColor.fromLegacyFormat
            new Rewrite(Opcodes.INVOKEVIRTUAL, "net/minecraft/ChatFormatting", "getColor", "()Ljava/lang/Integer;", COMMON, "chatFormattingGetColor", null),
            new Rewrite(Opcodes.INVOKEVIRTUAL, "net/minecraft/ChatFormatting", "isColor", "()Z", COMMON, "chatFormattingIsColor", null),
            // PlayerTeam.setColor(ChatFormatting) -> setColor(Optional<TeamColor>)
            new Rewrite(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/scores/PlayerTeam", "setColor", "(Lnet/minecraft/ChatFormatting;)V", COMMON, "playerTeamSetColor", null),
            // EntityType.ZOMBIE etc. -> EntityTypes.ZOMBIE (constants moved class; any EntityType-typed static field)
            new Rewrite(Opcodes.GETSTATIC, "net/minecraft/world/entity/EntityType", null, "Lnet/minecraft/world/entity/EntityType;", null, null, "net/minecraft/world/entity/EntityTypes"));

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        int count = 0;
        for (MethodNode method : targetClass.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                for (Rewrite rewrite : REWRITES) {
                    if (rewrite.matches(insn)) {
                        AbstractInsnNode replacement = rewrite.replacement(insn);
                        method.instructions.set(insn, replacement);
                        insn = replacement;
                        count++;
                        break;
                    }
                }
            }
        }
        if (count == 0) {
            LOG.warn("{}: no 26.1.2-era references found (FTB updated?); this shim may no longer be needed", targetClassName);
        } else {
            LOG.debug("{}: rewrote {} reference(s) for Minecraft 26.2", targetClassName, count);
        }
    }

    // ---- unused plugin hooks

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
