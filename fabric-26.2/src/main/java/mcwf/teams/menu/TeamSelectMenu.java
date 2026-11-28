package mcwf.teams.menu;

import dev.ftb.mods.ftbteams.api.property.TeamProperties;
import dev.ftb.mods.ftbteams.data.PartyTeam;
import mcwf.teams.BeaconRules;
import mcwf.teams.ModContent;
import mcwf.teams.block.TeamBeaconBlockEntity;
import mcwf.teams.data.BeaconData;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Server-side team picker shown with the vanilla 6-row chest screen, so no client code or networking is needed.
 * Ops see every party team; a party owner sees only their own.
 */
public final class TeamSelectMenu extends ChestMenu {
    private static final int ROWS = 6;
    private static final int PAGE_SIZE = 45; // top five rows; bottom row is controls
    private static final int SLOT_PREV = 45, SLOT_INFO = 49, SLOT_UNASSIGN = 50, SLOT_NEXT = 53;

    private final SimpleContainer display;
    private final ServerLevel level;
    private final BlockPos pos;
    private final boolean admin;
    private final List<PartyTeam> options = new ArrayList<>();
    private int page;

    public TeamSelectMenu(int containerId, Inventory inventory, ServerLevel level, BlockPos pos, boolean admin) {
        this(containerId, inventory, new SimpleContainer(ROWS * 9), level, pos, admin);
    }

    private TeamSelectMenu(int containerId, Inventory inventory, SimpleContainer display, ServerLevel level, BlockPos pos, boolean admin) {
        super(MenuType.GENERIC_9x6, containerId, inventory, display, ROWS);
        this.display = display;
        this.level = level;
        this.pos = pos;
        this.admin = admin;
        UUID viewer = inventory.player.getUUID();
        if (admin) {
            options.addAll(BeaconRules.partyTeams());
        } else {
            BeaconRules.partyTeam(viewer).filter(t -> t.isOwner(viewer)).ifPresent(options::add);
        }
        refresh();
    }

    private UUID currentTeam() {
        return level.getBlockEntity(pos) instanceof TeamBeaconBlockEntity be ? be.getTeamId() : null;
    }

    private void refresh() {
        display.clearContent();
        UUID current = currentTeam();
        BeaconData data = BeaconData.get();
        int start = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE && start + i < options.size(); i++) {
            PartyTeam team = options.get(start + i);
            ItemStack stack = new ItemStack(woolFor(team));
            stack.set(DataComponents.CUSTOM_NAME, plain(team.getColoredName()));
            List<Component> lore = new ArrayList<>();
            lore.add(grey("Members: " + team.getMembers().size()));
            if (team.getId().equals(current)) {
                lore.add(Component.literal("✔ Assigned to this beacon").withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GREEN)));
                stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            } else if (data != null && data.beacon(team.getId()).isPresent()) {
                lore.add(Component.literal("Has a beacon at " + data.beacon(team.getId()).get().describe())
                        .withStyle(s -> s.withItalic(false).withColor(ChatFormatting.RED)));
            } else {
                lore.add(Component.literal("Click to assign").withStyle(s -> s.withItalic(false).withColor(ChatFormatting.YELLOW)));
            }
            stack.set(DataComponents.LORE, new ItemLore(lore));
            display.setItem(i, stack);
        }

        ItemStack info = new ItemStack(ModContent.TEAM_BEACON_ITEM);
        info.set(DataComponents.CUSTOM_NAME, plain(Component.literal("Team Beacon")));
        info.set(DataComponents.LORE, new ItemLore(List.of(
                grey("Assigned to: ").copy().append(current == null ? Component.literal("nobody") : BeaconRules.teamName(current)),
                grey(pos.getX() + " " + pos.getY() + " " + pos.getZ()))));
        display.setItem(SLOT_INFO, info);

        if (admin && current != null) display.setItem(SLOT_UNASSIGN, named(Items.BARRIER, "Unassign"));
        if (page > 0) display.setItem(SLOT_PREV, named(Items.ARROW, "Previous page"));
        if ((page + 1) * PAGE_SIZE < options.size()) display.setItem(SLOT_NEXT, named(Items.ARROW, "Next page"));
        if (options.isEmpty()) display.setItem(22, named(Items.PAPER, "No party teams to assign"));
    }

    @Override
    public void clicked(int slotIndex, int buttonNum, ContainerInput input, Player player) {
        // Never let items move; every click on our rows is a button press.
        if (player instanceof ServerPlayer sp && slotIndex >= 0 && slotIndex < ROWS * 9) {
            handleClick(slotIndex, sp);
        }
        setCarried(ItemStack.EMPTY);
        broadcastFullState();
    }

    private void handleClick(int slot, ServerPlayer player) {
        if (slot == SLOT_PREV && page > 0) {
            page--;
            refresh();
        } else if (slot == SLOT_NEXT && (page + 1) * PAGE_SIZE < options.size()) {
            page++;
            refresh();
        } else if (slot == SLOT_UNASSIGN && admin && currentTeam() != null) {
            BeaconRules.unassign(level, pos, player);
            player.closeContainer();
        } else if (slot < PAGE_SIZE && page * PAGE_SIZE + slot < options.size()) {
            PartyTeam team = options.get(page * PAGE_SIZE + slot);
            if (!team.getId().equals(currentTeam()) && BeaconRules.assign(level, pos, team, player)) {
                player.closeContainer();
            } else {
                refresh();
            }
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return level.getBlockState(pos).is(ModContent.TEAM_BEACON) && player.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos)) <= 64.0;
    }

    @Override
    public void removed(Player player) {
        display.clearContent(); // display-only items must never drop
        super.removed(player);
    }

    private static Item woolFor(PartyTeam team) {
        int rgb = team.getProperty(TeamProperties.COLOR).rgb();
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        DyeColor best = DyeColor.WHITE;
        long bestDist = Long.MAX_VALUE;
        for (DyeColor dye : DyeColor.values()) {
            int c = dye.getTextureDiffuseColor();
            long dr = ((c >> 16) & 0xFF) - r, dg = ((c >> 8) & 0xFF) - g, db = (c & 0xFF) - b;
            long dist = dr * dr + dg * dg + db * db;
            if (dist < bestDist) {
                bestDist = dist;
                best = dye;
            }
        }
        return Items.WOOL.pick(best);
    }

    private static Component plain(Component c) {
        return Component.empty().append(c).withStyle(s -> s.withItalic(false));
    }

    private static Component grey(String text) {
        return Component.literal(text).withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY));
    }

    private static ItemStack named(Item item, String name) {
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, plain(Component.literal(name)));
        return stack;
    }
}
