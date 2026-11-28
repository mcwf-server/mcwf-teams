package mcwf.teams.block;

import mcwf.teams.BeaconRules;
import mcwf.teams.ModContent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

public final class TeamBeaconBlockEntity extends BlockEntity {
    private @Nullable UUID teamId;

    public TeamBeaconBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.TEAM_BEACON_BE, pos, state);
    }

    public @Nullable UUID getTeamId() {
        return teamId;
    }

    public void setTeamId(@Nullable UUID teamId) {
        this.teamId = teamId;
        setChanged();
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        teamId = input.read("team", UUIDUtil.CODEC).orElse(null);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.storeNullable("team", UUIDUtil.CODEC, teamId);
    }

    /** Runs whenever the block is replaced by anything (explosion, /setblock, another mod...). */
    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (teamId != null && level instanceof ServerLevel serverLevel) {
            BeaconRules.onBeaconBlockRemoved(serverLevel, pos, teamId);
        }
    }
}
