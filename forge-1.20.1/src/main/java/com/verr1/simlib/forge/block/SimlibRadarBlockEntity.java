package com.verr1.simlib.forge.block;

import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarRwrReceiverMarker;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.forge.SimlibWorldIds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Persistent identity of one radar device. {@code radarId} is stable across saves so core
 * controllers, RWR receivers and emissions keep indexing the same device after a reload;
 * scan phase and track memory are intentionally transient (rebuilt from zero on load).
 * RWR antennas re-register their world-anchored receiver marker on load and drop it on
 * unload/break, so the marker lifecycle follows the block itself.
 */
public class SimlibRadarBlockEntity extends BlockEntity {
    public static final String DEFAULT_PROFILE_ID = "naval-search";

    private String radarId = "";
    private String profileId = DEFAULT_PROFILE_ID;
    private boolean powered = true;
    private String operatingMode = "SRC";

    public SimlibRadarBlockEntity(BlockPos pos, BlockState state) {
        super(SimlibRadarBlocks.RADAR_DEVICE_BE.get(), pos, state);
    }

    public RadarDeviceKind kind() {
        return getBlockState().getBlock() instanceof RadarDeviceBlock block
                ? block.kind()
                : RadarDeviceKind.SEARCH;
    }

    public String radarId() {
        return radarId;
    }

    public String profileId() {
        return profileId;
    }

    public boolean powered() {
        return powered;
    }

    public String operatingMode() {
        return operatingMode;
    }

    /** Platform state for core queries: block center plus its facing, core stays unchanged. */
    public RadarPlatformState radarPlatformState(String sourceEntityId, long nowNanos, long noiseEpoch) {
        Direction facing = getBlockState().getValue(RadarDeviceBlock.FACING);
        Vec3d origin = new Vec3d(
                worldPosition.getX() + 0.5,
                worldPosition.getY() + 0.5,
                worldPosition.getZ() + 0.5
        );
        Vec3d forward = switch (facing) {
            case NORTH -> new Vec3d(0.0, 0.0, -1.0);
            case SOUTH -> new Vec3d(0.0, 0.0, 1.0);
            case WEST -> new Vec3d(-1.0, 0.0, 0.0);
            default -> new Vec3d(1.0, 0.0, 0.0);
        };
        return new RadarPlatformState(
                radarId, sourceEntityId, origin, forward,
                new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO, nowNanos, noiseEpoch
        );
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel serverLevel && kind() == RadarDeviceKind.RWR) {
            registerRwrMarker(serverLevel);
        }
    }

    @Override
    public void onChunkUnloaded() {
        super.onChunkUnloaded();
        if (level instanceof ServerLevel serverLevel && kind() == RadarDeviceKind.RWR) {
            unregisterRwrMarker(serverLevel);
        }
    }

    @Override
    public void setRemoved() {
        if (level instanceof ServerLevel serverLevel && kind() == RadarDeviceKind.RWR) {
            unregisterRwrMarker(serverLevel);
        }
        super.setRemoved();
    }

    private void registerRwrMarker(ServerLevel level) {
        String worldId = SimlibWorldIds.of(level);
        String receiverId = receiverId(worldId);
        RadarRwrReceiverMarker marker = RadarRwrReceiverMarker.atWorldPosition(
                receiverId,
                new Vec3d(
                        worldPosition.getX() + 0.5,
                        worldPosition.getY() + 0.5,
                        worldPosition.getZ() + 0.5
                ),
                TargetFaction.UNKNOWN,
                System.nanoTime()
        );
        SimlibCore.lodServer().putRadarRwrReceiverMarker(worldId, marker);
    }

    private void unregisterRwrMarker(ServerLevel level) {
        String worldId = SimlibWorldIds.of(level);
        SimlibCore.lodServer().removeRadarRwrReceiverMarker(worldId, receiverId(worldId));
    }

    private String receiverId(String worldId) {
        return "block:" + worldId + ":" + worldPosition.getX() + "," + worldPosition.getY() + "," + worldPosition.getZ();
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putString("SimlibRadarId", radarId);
        tag.putString("SimlibProfileId", profileId);
        tag.putBoolean("SimlibPowered", powered);
        tag.putString("SimlibOperatingMode", operatingMode);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        radarId = tag.getString("SimlibRadarId");
        profileId = tag.getString("SimlibProfileId");
        if (profileId.isBlank()) {
            profileId = DEFAULT_PROFILE_ID;
        }
        powered = tag.getBoolean("SimlibPowered");
        operatingMode = tag.getString("SimlibOperatingMode");
        if (operatingMode.isBlank()) {
            operatingMode = "SRC";
        }
        if (radarId.isBlank() && level instanceof ServerLevel serverLevel) {
            radarId = defaultRadarId(SimlibWorldIds.of(serverLevel));
        }
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag);
        return tag;
    }

    private String defaultRadarId(String worldId) {
        return "block:" + worldId + ":" + worldPosition.getX() + "," + worldPosition.getY() + "," + worldPosition.getZ();
    }
}
