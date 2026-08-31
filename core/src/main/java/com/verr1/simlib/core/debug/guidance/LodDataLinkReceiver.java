package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.radar.DataLinkMessage;

import java.util.Objects;
import java.util.Optional;

/**
 * Data-terminal adapter bound to one LOD world's shared fire-control data link: polls
 * the freshest uplink report for the designated target (or any target when the
 * designation is null/blank), mirroring how {@link LodRadarSeeker} adapts its
 * controller port.
 */
public final class LodDataLinkReceiver implements DataLinkReceiverPort {
    /** One receiver poll against the bound world's information platform. */
    @FunctionalInterface
    public interface WorldAccess {
        Optional<DataLinkMessage> latest(String targetId, long nowNanos);

        /** Freshest report across all targets, used when nothing is designated. */
        default Optional<DataLinkMessage> latestAny(long nowNanos) {
            return Optional.empty();
        }
    }

    private final String receiverId;
    private final WorldAccess world;

    public LodDataLinkReceiver(String receiverId, WorldAccess world) {
        if (receiverId == null || receiverId.isBlank()) {
            throw new IllegalArgumentException("receiverId must not be blank");
        }
        this.receiverId = receiverId;
        this.world = Objects.requireNonNull(world, "world");
    }

    @Override
    public String receiverId() {
        return receiverId;
    }

    @Override
    public DataLinkReceiverOutput update(String preferredTargetId, long nowNanos) {
        boolean designated = preferredTargetId != null && !preferredTargetId.isBlank();
        Optional<DataLinkMessage> message = designated
                ? world.latest(preferredTargetId, nowNanos)
                : world.latestAny(nowNanos);
        if (message.isEmpty()) {
            return DataLinkReceiverOutput.empty(
                    designated ? "NO_DATALINK" : "NO_DATALINK_ANY");
        }
        return new DataLinkReceiverOutput(
                true, message.get(),
                designated ? "DATALINK" : "DATALINK_ANY");
    }
}
