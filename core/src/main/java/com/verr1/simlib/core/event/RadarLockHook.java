package com.verr1.simlib.core.event;

import com.verr1.simlib.core.radar.RadarTrack;

import java.util.Objects;

/**
 * Mutable, cancellable pre-commit hook fired synchronously before a fire-control radar or
 * active seeker lock transition ({@link RadarLockEvent.Phase#ACQUIRED} /
 * {@link RadarLockEvent.Phase#SWITCHED}) is committed to the world. Listeners run on the
 * <b>caller's thread</b> (for platform callers this is the game main thread), must be fast,
 * and must not call back into core write paths or sensor queries.
 *
 * <p>{@link #setCanceled(true)} vetoes the commit: the controller's internal lock is
 * dropped, no {@link RadarLockEvent} is emitted, no fire-control data-link uplink happens,
 * the radar emission is recorded as non-locking, and the caller receives a lock-free
 * result. A veto does not prevent re-acquisition — the hook re-fires on every update where
 * the controller acquires the target again, so listeners should key their verdict on
 * (radarId, targetId) rather than on invocation counts. LOST transitions are not vetoable
 * and never fire this hook.</p>
 */
public final class RadarLockHook {
    private final String worldId;
    private final String radarId;
    private final String targetId;
    private final String previousTargetId;
    private final RadarLockEvent.Phase phase;
    private final RadarTrack track;
    private final long timestampNanos;
    private boolean canceled;

    public RadarLockHook(
            String worldId,
            String radarId,
            String targetId,
            String previousTargetId,
            RadarLockEvent.Phase phase,
            RadarTrack track,
            long timestampNanos
    ) {
        this.worldId = Objects.requireNonNull(worldId, "worldId");
        this.radarId = Objects.requireNonNull(radarId, "radarId");
        this.targetId = Objects.requireNonNull(targetId, "targetId");
        this.phase = Objects.requireNonNull(phase, "phase");
        if (phase != RadarLockEvent.Phase.ACQUIRED && phase != RadarLockEvent.Phase.SWITCHED) {
            throw new IllegalArgumentException("lock hook phase must be ACQUIRED or SWITCHED: " + phase);
        }
        this.previousTargetId = previousTargetId;
        this.track = track;
        this.timestampNanos = timestampNanos;
    }

    public String worldId() {
        return worldId;
    }

    public String radarId() {
        return radarId;
    }

    /** Target about to be locked. */
    public String targetId() {
        return targetId;
    }

    /** Previously locked target, null when this is a fresh ACQUIRED edge. */
    public String previousTargetId() {
        return previousTargetId;
    }

    /** ACQUIRED or SWITCHED. */
    public RadarLockEvent.Phase phase() {
        return phase;
    }

    /** Current smoothed track for the target about to be locked. */
    public RadarTrack track() {
        return track;
    }

    public long timestampNanos() {
        return timestampNanos;
    }

    public boolean isCanceled() {
        return canceled;
    }

    public void setCanceled(boolean canceled) {
        this.canceled = canceled;
    }
}
