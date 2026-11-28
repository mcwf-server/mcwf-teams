package mcwf.teams;

import mcwf.teams.block.TeamBeaconBlock;
import mcwf.teams.block.TeamBeaconBlockEntity;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

import java.util.Set;

public final class ModContent {
    public static final Identifier TEAM_BEACON_ID = Identifier.fromNamespaceAndPath(McwfTeams.MOD_ID, "team_beacon");

    public static final Block TEAM_BEACON = Registry.register(BuiltInRegistries.BLOCK, TEAM_BEACON_ID,
            new TeamBeaconBlock(BlockBehaviour.Properties.of()
                    .setId(ResourceKey.create(Registries.BLOCK, TEAM_BEACON_ID))
                    .mapColor(MapColor.DIAMOND)
                    .sound(SoundType.METAL)
                    .lightLevel(state -> 15)
                    // Bedrock-tier: unbreakable by hand, and vanilla + HBM explosions (which both honour explosion
                    // resistance) stop at it. Only a qualifying nuke destroys it, via BeaconRules#onNukeDetonated.
                    .strength(-1.0F, 3600000.0F)
                    .noLootTable()
                    .pushReaction(PushReaction.BLOCK)
                    .isValidSpawn((state, level, pos, type) -> false)));

    // Deliberately not added to any creative tab: obtainable only via /give.
    public static final Item TEAM_BEACON_ITEM = Registry.register(BuiltInRegistries.ITEM, TEAM_BEACON_ID,
            new BlockItem(TEAM_BEACON, new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, TEAM_BEACON_ID))
                    .useBlockDescriptionPrefix()
                    .rarity(Rarity.EPIC)
                    .stacksTo(1)));

    public static final BlockEntityType<TeamBeaconBlockEntity> TEAM_BEACON_BE = Registry.register(
            BuiltInRegistries.BLOCK_ENTITY_TYPE, TEAM_BEACON_ID,
            new BlockEntityType<>(TeamBeaconBlockEntity::new, Set.of(TEAM_BEACON)));

    public static void init() {
        // Class-loading this class performs the registrations above.
    }

    private ModContent() {
    }
}
