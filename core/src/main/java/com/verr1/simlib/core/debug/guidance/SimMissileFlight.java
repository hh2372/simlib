package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;

import java.util.List;
import java.util.Objects;

/**
 * One in-flight missile with its seeker and recorder, stepped incrementally so a live
 * driver can interleave world ticks, missile steering and entity synchronization. The
 * synchronous {@code GuidanceRangeScenario.launch} simply loops {@link #step} to
 * completion; a live preview steps it once per world tick and mirrors the missile into
 * the world as a visible physical entity.
 */
public final class SimMissileFlight {
    private final LaunchConfig launchConfig;
    private final SimMissile missile;
    private final MissileRunRecorder recorder;
    private final LodRadarSeeker radarSeeker;
    private final LodIrSeeker irSeeker;
    private final LodDataLinkReceiver dataLinkReceiver;
    private final InertialNavigator inertialNavigator;
    private final LodSarhSeeker sarhSeeker;
    private final LodPassiveRadarSeeker passiveSeeker;
    private final FlightPerformance performance = new FlightPerformance();
    private final long maxFrames;
    private boolean previousHasTarget;
    private long frames;
    private boolean finished;

    public SimMissileFlight(LaunchConfig launchConfig, LodWorld world, long launchNanos) {
        this(launchConfig, world, launchNanos, 0.1);
    }

    public SimMissileFlight(
            LaunchConfig launchConfig, LodWorld world, long launchNanos, double dtSeconds
    ) {
        this.launchConfig = Objects.requireNonNull(launchConfig, "launchConfig");
        this.missile = new SimMissile(
                launchConfig.runLabel(),
                launchConfig.origin(), launchConfig.initialDirection(),
                launchConfig.missileSpeedMps(), launchConfig.maxFlightSeconds()
        );
        this.recorder = new MissileRunRecorder(
                missile.missileId(), launchConfig.seekerKind(),
                launchConfig.origin(), launchConfig.initialDirection(), launchNanos
        );
        recorder.putHeader("seekerKind", launchConfig.seekerKind().name());
        recorder.putHeader("missileSpeedMps",
                Double.toString(launchConfig.missileSpeedMps()));
        recorder.putHeader("preferredTargetId",
                launchConfig.preferredTargetId() == null ? "" : launchConfig.preferredTargetId());
        if (launchConfig.irConfig() != null) {
            recorder.putHeader("irFovDegrees", String.format(java.util.Locale.ROOT, "%.3f",
                    Math.toDegrees(launchConfig.irConfig().fovHalfAngleRadians()) * 2.0));
        }
        this.radarSeeker = launchConfig.seekerKind() == SeekerKind.RADAR
                ? new LodRadarSeeker(
                        missile.missileId() + ":seeker", launchConfig.radarConfig(),
                        world::updateActiveRadarSeeker)
                : null;
        if (radarSeeker != null && launchConfig.preferredTargetId() != null) {
            radarSeeker.setPreferredTargetId(launchConfig.preferredTargetId());
        }
        this.irSeeker = launchConfig.seekerKind() == SeekerKind.IR
                ? new LodIrSeeker(
                        missile.missileId() + ":seeker", launchConfig.irConfig(),
                        launchConfig.excludedEntityId(), world::queryIrSeekerFrame)
                : null;
        // Seekerless datalink missile: a data terminal listening to the world's shared
        // fire-control data link, plus an inertial navigator feeding the guidance law
        // with the missile's own position estimate (aligned at the launch fix).
        this.dataLinkReceiver = launchConfig.seekerKind() == SeekerKind.DATALINK
                ? new LodDataLinkReceiver(
                        missile.missileId() + ":datalink",
                        new LodDataLinkReceiver.WorldAccess() {
                            @Override
                            public java.util.Optional<com.verr1.simlib.core.radar.DataLinkMessage> latest(
                                    String targetId, long nowNanos
                            ) {
                                return world.radarDataLinkLatest(targetId, nowNanos);
                            }

                            @Override
                            public java.util.Optional<com.verr1.simlib.core.radar.DataLinkMessage> latestAny(
                                    long nowNanos
                            ) {
                                return world.radarDataLink().latestAny(nowNanos);
                            }
                        })
                : null;
        this.inertialNavigator = dataLinkReceiver == null
                ? null : new InertialNavigator(launchConfig.origin());
        // SARH: needs the designated target; anti-radiation needs no target id.
        this.sarhSeeker = launchConfig.seekerKind() == SeekerKind.SARH
                ? new LodSarhSeeker(
                        missile.missileId() + ":seeker", RadarSeekerConfig.semiActive(),
                        world::updateSemiActiveRadarSeeker)
                : null;
        this.passiveSeeker = launchConfig.seekerKind() == SeekerKind.PASSIVE
                ? new LodPassiveRadarSeeker(
                        missile.missileId() + ":seeker", RadarSeekerConfig.passive(),
                        world::updatePassiveRadarSeeker)
                : null;
        if (sarhSeeker != null && launchConfig.preferredTargetId() != null) {
            sarhSeeker.setDesignatedTargetId(launchConfig.preferredTargetId());
        }
        double safeDt = Double.isFinite(dtSeconds) && dtSeconds > 0.0 ? dtSeconds : 0.1;
        this.maxFrames = (long) Math.ceil(
                launchConfig.maxFlightSeconds() / safeDt) + 16;
        recorder.recordEvent(new MissileEvent(
                launchNanos, MissileEventType.LAUNCH, launchConfig.seekerKind().name(),
                launchConfig.origin()
        ));
    }

    public SimMissile missile() {
        return missile;
    }

    public SeekerKind seekerKind() {
        return launchConfig.seekerKind();
    }

    public MissileRunRecorder recorder() {
        return recorder;
    }

    public boolean finished() {
        return finished;
    }

    /** One flight frame. The caller advances the world clock/vessels beforehand. */
    public boolean step(GuidanceRangeScenario scenario) {
        if (finished) {
            return true;
        }
        long now = scenario.clockNanos();
        double dt = scenario.config().dtSeconds();
        long seekerStartNanos = System.nanoTime();
        MissileSeekerFrame seekerFrame = updateSeeker(now, dt);
        long seekerNanos = System.nanoTime() - seekerStartNanos;
        return completeStep(scenario, seekerFrame, seekerNanos);
    }

    /**
     * IR query for the pre-step pose, or {@code null} for non-IR/finished flights. The
     * live driver collects these across flights and executes them in ONE batched world
     * call ({@code queryIrSeekerFrames}): a single shared frame-context capture and
     * parallel rasterization, instead of one world round-trip per missile per tick.
     */
    public com.verr1.simlib.core.infrared.IrSeekerFrameQuery irSeekerQuery(long nowNanos) {
        if (finished || irSeeker == null) {
            return null;
        }
        return irSeeker.prepareQuery(
                missile.position(), missile.direction(), new Vec3d(0.0, 1.0, 0.0), nowNanos);
    }

    /** Consumes a batched IR frame for the pre-step pose. */
    public MissileSeekerFrame acceptIrFrame(com.verr1.simlib.core.infrared.IrSeekerFrameResult result) {
        return irSeeker.toMissileFrame(irSeeker.accept(
                result, missile.position(), missile.direction(), new Vec3d(0.0, 1.0, 0.0)));
    }

    private MissileSeekerFrame updateSeeker(long now, double dt) {
        MissileSeekerFrame seekerFrame;
        if (radarSeeker != null) {
            RadarPlatformState platform = new RadarPlatformState(
                    radarSeeker.seekerId(), missile.missileId() + ":body",
                    missile.position(), missile.direction(),
                    new Vec3d(0.0, 1.0, 0.0),
                    GuidanceMath.scale(
                            missile.direction(), launchConfig.missileSpeedMps()),
                    now, now / 1_000_000L
            );
            seekerFrame = radarSeeker.toMissileFrame(radarSeeker.update(platform, now));
        } else if (inertialNavigator != null) {
            // DATALINK: the INS integrates one step here so the guidance law reads its
            // own position estimate, never the world truth.
            inertialNavigator.step(
                    missile.direction(), launchConfig.missileSpeedMps(), dt);
            seekerFrame = dataLinkReceiver.toMissileFrame(
                    dataLinkReceiver.update(launchConfig.preferredTargetId(), now),
                    inertialNavigator.position(), now
            );
        } else if (sarhSeeker != null || passiveSeeker != null) {
            RadarPlatformState platform = new RadarPlatformState(
                    missile.missileId() + ":seeker", missile.missileId() + ":body",
                    missile.position(), missile.direction(),
                    new Vec3d(0.0, 1.0, 0.0),
                    GuidanceMath.scale(missile.direction(), launchConfig.missileSpeedMps()),
                    now, now / 1_000_000L
            );
            if (sarhSeeker != null) {
                seekerFrame = sarhSeeker.toMissileFrame(
                        sarhSeeker.update(platform, now), SeekerKind.SARH);
            } else {
                seekerFrame = passiveSeeker.toMissileFrame(
                        passiveSeeker.update(platform, now), SeekerKind.PASSIVE);
            }
        } else {
            seekerFrame = irSeeker.toMissileFrame(irSeeker.update(
                    missile.position(), missile.direction(),
                    new Vec3d(0.0, 1.0, 0.0), now
            ));
        }
        return seekerFrame;
    }

    /**
     * Flight half of the step: events, recording, motion, collision and finish. The
     * seeker frame may come from {@link #updateSeeker} (synchronous path) or from a
     * batched IR query ({@link #acceptIrFrame}); {@code seekerNanos} is the measured
     * seeker time attributed to this flight for the performance section.
     */
    public boolean completeStep(GuidanceRangeScenario scenario, MissileSeekerFrame seekerFrame, long seekerNanos) {
        if (finished) {
            return true;
        }
        long frameStartNanos = System.nanoTime();
        long now = scenario.clockNanos();
        double dt = scenario.config().dtSeconds();
        if (seekerFrame.hasTarget() && !previousHasTarget) {
            recorder.recordEvent(new MissileEvent(
                    now,
                    launchConfig.seekerKind() == SeekerKind.IR
                            ? MissileEventType.SIGNAL_ON : MissileEventType.LOCK,
                    seekerFrame.targetId() == null ? "" : seekerFrame.targetId(),
                    missile.position()
            ));
        } else if (!seekerFrame.hasTarget() && previousHasTarget) {
            recorder.recordEvent(new MissileEvent(
                    now, MissileEventType.SIGNAL_OFF, seekerFrame.status(),
                    missile.position()
            ));
        }
        previousHasTarget = seekerFrame.hasTarget();
        recorder.recordFrame(
                now, missile.position(), missile.direction(),
                seekerFrame, scenario.vesselGroundTruth(), scenario.vesselSnapshotMap()
        );
        Vec3d previousPosition = missile.position();
        missile.step(now, dt, seekerFrame,
                scenario.vesselSnapshots(), recorder::recordEvent);
        // Missiles do not fly through terrain: trace the traveled segment and crash
        // into the first terrain hit before the step end.
        if (missile.state() == MissileState.FLYING) {
            var terrainHit = scenario.world().tracePropagation(new PropagationRay(
                    missile.missileId() + ":terrain", previousPosition, missile.position(), null));
            if (terrainHit.occluderType() == OccluderType.TERRAIN) {
                missile.crash(now, terrainHit.hitPosition());
                recorder.recordEvent(new MissileEvent(
                        now, MissileEventType.TERRAIN_CRASH,
                        "terrain", terrainHit.hitPosition()
                ));
            }
        }
        long frameEndNanos = System.nanoTime();
        // Frame 0 is the cold frame (index build / first seeker query for this world)
        // and is excluded from the steady-state per-frame budget statistics.
        if (frames > 0) {
            performance.recordFrame(
                    (frameEndNanos - frameStartNanos + seekerNanos) / 1.0e6,
                    seekerNanos / 1.0e6,
                    (frameEndNanos - frameStartNanos) / 1.0e6
            );
        }
        frames++;
        if (missile.state() != MissileState.FLYING || frames >= maxFrames) {
            finish(scenario);
        }
        return finished;
    }

    private void finish(GuidanceRangeScenario scenario) {
        if (finished) {
            return;
        }
        finished = true;
        if (missile.state() == MissileState.MISS_TIMEOUT) {
            recorder.recordEvent(new MissileEvent(
                    scenario.clockNanos(), MissileEventType.TIMEOUT,
                    "self-destruct", missile.position()
            ));
        }
        MissileOutcome.MissReason reason = switch (missile.state()) {
            case HIT -> MissileOutcome.MissReason.NONE;
            case CRASHED -> MissileOutcome.MissReason.TERRAIN;
            case MISS_TIMEOUT -> previousHasTarget
                    ? MissileOutcome.MissReason.TIMEOUT
                    : MissileOutcome.MissReason.TARGET_LOST;
            default -> MissileOutcome.MissReason.TIMEOUT;
        };
        int lostEvents = (int) recorder.events().stream()
                .filter(event -> event.type() == MissileEventType.SIGNAL_OFF)
                .count();
        recorder.finish(new MissileOutcome(
                missile.state() == MissileState.HIT,
                missile.hitVesselId(),
                missile.endNanos(),
                missile.hitPoint(),
                reason,
                missile.minApproachMeters(),
                missile.closestVesselId(),
                Math.max(0L, missile.endNanos() - missile.launchedNanos()),
                lostEvents
        ));
        recorder.perf(performance.summary());
        // File export lives with the caller: the synchronous scenario entry point
        // (GuidanceRangeScenario.launch, used by the matrix/suite/automation runs) writes
        // the run JSON/CSV, while the live driver saves one test-case document per flight.
    }

    /** Mirrors the missile into the world as a small physical entity (visible in viewer). */
    public void syncWorldEntity(LodWorld world) {
        // The mirror is re-synced every tick, so its pose anchor is always one tick stale
        // at query capture. A nonzero velocity would let the pose-extrapolation feature
        // (v x (capture - anchor)) push the ghost body up to one tick of flight AHEAD of
        // the missile (7.5 m at 40 Hz, 30 m at 10 Hz), dead ahead along the nose — the
        // seeker's own forward LOS rays then hit its own mirrored body and every locked
        // frame self-occludes (observed live as lock -> coast -> re-acquire oscillation).
        // Zero velocity freezes extrapolation; the per-tick re-sync keeps the pose exact.
        world.putPhysicalEntity(new PhysicalCubeEntity(
                missile.missileId() + ":body",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-0.6, -0.6, -1.5), new Vec3d(0.6, 0.6, 1.5)),
                BodyTransformSnapshot.fromRotationMatrix(
                        missile.position(), Matrix3d.IDENTITY,
                        Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
    }

    /** Removes the mirrored missile body entity. */
    public void removeWorldEntity(LodWorld world) {
        world.removePhysicalEntity(missile.missileId() + ":body");
    }
}
