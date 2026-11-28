package mcwf.teams.block;

import com.mojang.serialization.MapCodec;
import mcwf.teams.BeaconRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;

public final class TeamBeaconBlock extends BaseEntityBlock {
    public static final MapCodec<TeamBeaconBlock> CODEC = simpleCodec(TeamBeaconBlock::new);

    public TeamBeaconBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TeamBeaconBlockEntity(pos, state);
    }

    /** Placing a beacon assigns it to the placer's party team. */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity by, ItemStack stack) {
        super.setPlacedBy(level, pos, state, by, stack);
        if (level instanceof ServerLevel serverLevel && by instanceof ServerPlayer player) {
            BeaconRules.onPlaced(serverLevel, pos, player);
        }
    }

    /** Right-click opens the team assignment menu (ops: any team; party owners: their own team). */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
            BeaconRules.openMenu(serverLevel, pos, serverPlayer);
        }
        return InteractionResult.SUCCESS;
    }
}
