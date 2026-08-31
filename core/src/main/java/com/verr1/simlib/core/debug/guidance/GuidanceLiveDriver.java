package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.FireControlRadarResult;
import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.world.LodWorld;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Live guidance-world driver: owns the scenario clock, vessel motion and all in-flight
 * missiles inside a standard LOD world (the web preview server's world). One background
 * thread ticks the scenario and steps every active flight; the HTTP layer only enqueues
 * launches. Missiles are mirrored into the world as physical entities (visible boxes in
 * the 3D viewer). Trajectories are <em>not</em> world entities: the tick thread keeps an
 * immutable in-memory {@link TrailsSnapshot} (vessel track history, active missile
 * trails and the last few finished trails) which the web layer serves to the 3D viewer,
 * where the flown paths are drawn as overlay polylines — same logic as the replay of a
 * recorded run, without spawning ghost boxes that would lag or freeze the viewer.
 */
public final class GuidanceLiveDriver implements AutoCloseable {
    /** Finished missile trails kept in memory for the live trail overlay. */
    private static final int MAX_FINISHED_TRAILS = 8;
    /** Finished trails disappear from the overlay this long after the flight ended. */
    private static final long FINISHED_TRAIL_TTL_NANOS = 10_000_000_000L;
    /** Vessel track history: one sample every this many ticks (0.5 s at the 40 Hz clock). */
    private static final int VESSEL_TRACK_INTERVAL_TICKS = 20;
    /** Vessel track history: points kept per vessel (5 min at 0.5 s sampling). */
    private static final int MAX_VESSEL_TRACK_POINTS = 600;

    /** One trajectory sample: world position plus whether the seeker held its target. */
    public record TrailPoint(double x, double y, double z, boolean locked) {
    }

    /** One seeker/flight event marker on a finished trail. */
    public record TrailEvent(long t, String type, String detail, double x, double y, double z) {
    }

    /** Trajectory of a missile still in flight. */
    public record ActiveTrail(String missileId, SeekerKind seekerKind, List<TrailPoint> points) {
    }

    /** Trajectory of a finished flight (launch to hit/crash/self-destruct) plus events. */
    public record FinishedTrail(
            String missileId,
            SeekerKind seekerKind,
            boolean hit,
            String missReason,
            List<TrailPoint> points,
            List<TrailEvent> events,
            long endedAtNanos
    ) {
    }

    /**
     * Immutable view of every live trajectory: vessel track history, in-flight missile
     * trails and the most recent finished trails. Rebuilt by the tick thread and
     * published via a volatile reference, so the HTTP layer reads it lock-free.
     */
    public record TrailsSnapshot(
            long clockNanos,
            Map<String, List<Vec3d>> vesselTracks,
            List<ActiveTrail> active,
            List<FinishedTrail> finished
    ) {
        static TrailsSnapshot empty() {
            return new TrailsSnapshot(0L, Map.of(), List.of(), List.of());
        }
    }

    private final GuidanceRangeScenario scenario;
    private final LodWorld world;
    private final ConcurrentLinkedQueue<LaunchConfig> pendingLaunches = new ConcurrentLinkedQueue<>();
    private final CopyOnWriteArrayList<SimMissileFlight> activeFlights = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<String> recentOutcomes = new CopyOnWriteArrayList<>();
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final Thread tickThread;
    // Tick-thread-only trail state; readers always go through the volatile snapshot.
    private final ArrayDeque<FinishedTrail> finishedTrails = new ArrayDeque<>();
    private final Map<String, ArrayDeque<Vec3d>> vesselTracks = new LinkedHashMap<>();
    private volatile TrailsSnapshot trailsSnapshot = TrailsSnapshot.empty();
    private long tickCounter;
    private int launchSequence;
    private volatile Vessel carrier;
    // Camera-bound fire-control radar: the guidance test platform's datalink publisher.
    // While enabled, each tick locks the designated (or auto-designated) vessel and the
    // core controller uplinks the track onto the world's shared data link.
    private volatile boolean fireControlEnabled;
    private volatile String fireControlTargetId;
    private volatile Vec3d fireControlOrigin = Vec3d.ZERO;
    private volatile Vec3d fireControlForward = new Vec3d(0.0, 0.0, 1.0);
    private volatile FireControlStatus fireControlStatus =
            new FireControlStatus(false, null, null, "off");

    /** Snapshot of the camera-bound fire-control radar for the web layer. */
    public record FireControlStatus(boolean enabled, String mode, String targetId, String status) {
    }

    public GuidanceLiveDriver(GuidanceRangeScenario scenario) {
        this.scenario = Objects.requireNonNull(scenario, "scenario");
        this.world = scenario.world();
        this.tickThread = new Thread(this::loop, "guidance-live-tick");
        this.tickThread.setDaemon(true);
    }

    /**
     * Pre-warms the lazy query indexes (terrain occlusion, dynamic occlusion, IR signal
     * and radar target indexes) with one throwaway query of each kind. Without this the
     * FIRST launch's first seeker query pays the cold index build on the tick thread and
     * the whole guidance world appears to stall for seconds.
     */
    public void warmup() {
        LodWorld lodWorld = scenario.world();
        long now = scenario.clockNanos();
        lodWorld.tracePropagation(new com.verr1.simlib.core.propagation.PropagationRay(
                "warmup", new Vec3d(-500.0, 200.0, -500.0), new Vec3d(500.0, 60.0, 1_500.0), null));
        new LodIrSeeker("warmup-ir", IrSeekerConfig.defaults(), null, lodWorld::queryIrSeekerFrame)
                .update(new Vec3d(0.0, 200.0, 0.0), new Vec3d(0.0, -0.5, 1.0),
                        new Vec3d(0.0, 1.0, 0.0), now);
        LodRadarSeeker radar = new LodRadarSeeker(
                "warmup-radar", RadarSeekerConfig.defaults(), lodWorld::updateActiveRadarSeeker);
        radar.update(new com.verr1.simlib.core.radar.RadarPlatformState(
                "warmup-radar", null,
                new Vec3d(0.0, 200.0, 0.0), new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0), new Vec3d(0.0, 0.0, 300.0),
                now, now / 1_000_000L), now);
    }

    public void start() {
        tickThread.start();
    }

    public GuidanceRangeScenario scenario() {
        return scenario;
    }

    /** Enqueues a launch; the tick thread creates and steps the flight. */
    public void enqueueLaunch(LaunchConfig config) {
        pendingLaunches.add(config);
    }

    public int activeFlightCount() {
        return activeFlights.size();
    }

    public List<String> recentOutcomes() {
        return List.copyOf(recentOutcomes);
    }

    private void loop() {
        // Deadline pacing: each tick is scheduled periodNanos after the previous deadline,
        // so sleep-granularity jitter does not accumulate into a slower-than-40 Hz clock.
        // An overrun (seeker queries eating the whole budget) resynchronises the deadline
        // instead of bursting catch-up ticks.
        long periodNanos = (long) (scenario.config().dtSeconds() * 1_000_000_000L);
        long nextDeadline = System.nanoTime() + periodNanos;
        while (running.get()) {
            try {
                tickOnce();
            } catch (Throwable tickError) {
                // A daemon tick thread dying silently freezes the whole guidance world
                // (viewer looks like a dead backend). Log and keep ticking instead.
                System.err.println("[guidance-live] tick error: " + tickError);
                tickError.printStackTrace(System.err);
            }
            nextDeadline += periodNanos;
            long now = System.nanoTime();
            if (now - nextDeadline > periodNanos / 2) {
                // Late by more than half a period (heavy seeker tick or a long sleep):
                // resynchronise instead of bursting catch-up ticks. Smaller overshoots
                // are absorbed by the fixed deadline grid.
                nextDeadline = now + periodNanos;
            }
            parkUntil(nextDeadline);
        }
    }

    /** Sleeps until the deadline, then spin-parks the last milliseconds for precision. */
    private void parkUntil(long deadlineNanos) {
        while (running.get()) {
            long remaining = deadlineNanos - System.nanoTime();
            if (remaining <= 0) {
                return;
            }
            if (remaining > 3_000_000L) {
                try {
                    Thread.sleep((remaining - 1_000_000L) / 1_000_000L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            } else {
                java.util.concurrent.locks.LockSupport.parkNanos(remaining);
                if (Thread.currentThread().isInterrupted()) {
                    return;
                }
            }
        }
    }

    /** One live frame: tick the world, drain launches, step every flight. */
    public void tickOnce() {
        scenario.tick();
        tickCounter++;
        sampleVesselTracks();
        stepFireControl();
        emitVesselRadars();
        LaunchConfig pending;
        while ((pending = pendingLaunches.poll()) != null) {
            SimMissileFlight flight = scenario.createFlight(pending);
            flight.recorder().putHeader("carrier", carrierDescription());
            flight.recorder().putHeader("source",
                    flight.missile().missileId().startsWith("cam-")
                            ? "camera-manual" : "live");
            activeFlights.add(flight);
        }
        // IR seekers are batched: ONE world call for every IR missile this tick (one
        // shared frame-context capture + parallel rasterization) instead of one world
        // round-trip per missile. Radar/SARH/passive/datalink paths stay synchronous.
        long tickNow = scenario.clockNanos();
        java.util.IdentityHashMap<SimMissileFlight, Integer> irIndex = new java.util.IdentityHashMap<>();
        java.util.List<com.verr1.simlib.core.infrared.IrSeekerFrameQuery> irQueries = new java.util.ArrayList<>();
        for (SimMissileFlight flight : activeFlights) {
            com.verr1.simlib.core.infrared.IrSeekerFrameQuery query = flight.irSeekerQuery(tickNow);
            if (query != null) {
                irIndex.put(flight, irQueries.size());
                irQueries.add(query);
            }
        }
        long irBatchStart = System.nanoTime();
        java.util.List<com.verr1.simlib.core.infrared.IrSeekerFrameResult> irFrames = irQueries.isEmpty()
                ? java.util.List.of()
                : world.queryIrSeekerFrames(irQueries);
        long irPerFlightNanos = irQueries.isEmpty()
                ? 0L : (System.nanoTime() - irBatchStart) / irQueries.size();
        for (SimMissileFlight flight : activeFlights) {
            boolean done;
            Integer index = irIndex.get(flight);
            if (index != null) {
                MissileSeekerFrame seekerFrame = flight.acceptIrFrame(irFrames.get(index));
                done = flight.completeStep(scenario, seekerFrame, irPerFlightNanos);
            } else {
                done = flight.step(scenario);
            }
            flight.syncWorldEntity(world);
            if (done) {
                activeFlights.remove(flight);
                flight.removeWorldEntity(world);
                recordFinishedTrail(flight);
                MissileOutcome outcome = flight.recorder().outcome();
                recentOutcomes.add(flight.missile().missileId()
                        + " " + (outcome != null && outcome.hit() ? "HIT " + outcome.hitVesselId()
                        : "MISS " + (outcome == null ? "?" : outcome.missReason()))
                        + " approach=" + (outcome == null ? 0.0 : outcome.minApproachMeters()) + "m");
                saveTestCase(flight);
                if (recentOutcomes.size() > 20) {
                    recentOutcomes.remove(0);
                }
            }
        }
        trailsSnapshot = buildTrailsSnapshot();
    }

    /** Latest immutable trajectory view for the web layer (never null). */
    public TrailsSnapshot trailsSnapshot() {
        return trailsSnapshot;
    }

    /**
     * Vessels are real emitters: every ship/tank/aircraft pings its onboard radar once
     * per second, so passive anti-radiation missiles can home onto them and the RWR
     * chain sees a living RF environment instead of an empty world.
     */
    private void emitVesselRadars() {
        // 1 Hz ping per vessel; the tick interval derives from the scene dt so a
        // non-40 Hz scenario clock cannot stretch it (a 10 Hz dt used to 4x the period
        // and let the 3 s emission TTL lapse every cycle, blinking passive/SARH seekers).
        long interval = Math.max(1L, Math.round(1.0 / scenario.config().dtSeconds()));
        if (tickCounter % interval != 0) {
            return;
        }
        long now = scenario.clockNanos();
        var profile = GameplayRadarProfile.navalSearch();
        for (Vessel vessel : scenario.vessels()) {
            world.recordRadarEmission(new com.verr1.simlib.core.radar.RadarEmission(
                    "vessel-" + vessel.id(),
                    vessel.position(),
                    new Vec3d(0.0, 0.0, 1.0),
                    profile.transmitPower(),
                    profile.wavelength(),
                    profile.operatingMode(),
                    false,
                    profile.acquisitionHalfAngleRadians(),
                    com.verr1.simlib.core.radar.TargetFaction.HOSTILE,
                    vessel.id(),
                    now
            ));
        }
    }

    /** Tick thread: appends one vessel-track sample every few ticks, bounded per vessel. */
    private void sampleVesselTracks() {
        long interval = Math.max(1L, Math.round(
                VESSEL_TRACK_INTERVAL_TICKS * 0.025 / scenario.config().dtSeconds()));
        if (tickCounter % interval != 0) {
            return;
        }
        for (Vessel vessel : scenario.vessels()) {
            ArrayDeque<Vec3d> track = vesselTracks.computeIfAbsent(
                    vessel.id(), id -> new ArrayDeque<>());
            Vec3d position = vessel.position();
            Vec3d last = track.peekLast();
            if (last != null && GuidanceMath.length(
                    GuidanceMath.subtract(position, last)) < 0.5) {
                continue;
            }
            track.addLast(position);
            while (track.size() > MAX_VESSEL_TRACK_POINTS) {
                track.removeFirst();
            }
        }
    }

    /** Tick thread: freezes the finished flight's recorded frames into a kept trail. */
    private void recordFinishedTrail(SimMissileFlight flight) {
        MissileRunRecorder recorder = flight.recorder();
        MissileOutcome outcome = recorder.outcome();
        List<TrailEvent> events = new ArrayList<>();
        for (MissileEvent event : recorder.events()) {
            Vec3d pos = event.position() == null ? Vec3d.ZERO : event.position();
            events.add(new TrailEvent(
                    event.timestampNanos(), event.type().name(),
                    event.detail() == null ? "" : event.detail(),
                    pos.x(), pos.y(), pos.z()));
        }
        finishedTrails.addLast(new FinishedTrail(
                flight.missile().missileId(),
                flight.seekerKind(),
                outcome != null && outcome.hit(),
                outcome == null ? "?" : outcome.missReason().name(),
                trailPoints(recorder), List.copyOf(events),
                scenario.clockNanos()));
        while (finishedTrails.size() > MAX_FINISHED_TRAILS) {
            finishedTrails.removeFirst();
        }
    }

    private static List<TrailPoint> trailPoints(MissileRunRecorder recorder) {
        List<TrailPoint> points = new ArrayList<>();
        for (MissileRunRecorder.Frame frame : recorder.frames()) {
            Vec3d pos = frame.missilePosition();
            points.add(new TrailPoint(
                    pos.x(), pos.y(), pos.z(),
                    frame.seeker() != null && frame.seeker().hasTarget()));
        }
        return List.copyOf(points);
    }

    /** Tick thread: republishes the immutable trail view for the HTTP layer. */
    private TrailsSnapshot buildTrailsSnapshot() {
        long now = scenario.clockNanos();
        Map<String, List<Vec3d>> vessels = new LinkedHashMap<>();
        for (Map.Entry<String, ArrayDeque<Vec3d>> entry : vesselTracks.entrySet()) {
            vessels.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        List<ActiveTrail> active = new ArrayList<>();
        for (SimMissileFlight flight : activeFlights) {
            active.add(new ActiveTrail(
                    flight.missile().missileId(),
                    flight.seekerKind(),
                    trailPoints(flight.recorder())));
        }
        // Finished trails fade out 10 s after the flight ended, so the 3D view never
        // fills up with old trajectories.
        List<FinishedTrail> finished = new ArrayList<>();
        for (FinishedTrail trail : finishedTrails) {
            if (now - trail.endedAtNanos() <= FINISHED_TRAIL_TTL_NANOS) {
                finished.add(trail);
            }
        }
        return new TrailsSnapshot(now, vessels, List.copyOf(active), List.copyOf(finished));
    }

    /**
     * Saves the finished flight (launch to hit/terrain/self-destruct) as one test-case
     * document in the configured runs directory; silently skipped when no directory is
     * configured.
     */
    private void saveTestCase(SimMissileFlight flight) {
        java.nio.file.Path runsDir = scenario.config().runsDirectory();
        if (runsDir == null) {
            return;
        }
        try {
            String source = flight.missile().missileId().startsWith("cam-")
                    ? "camera-manual" : "live";
            java.nio.file.Path saved = GuidanceTestCase.save(
                    flight.recorder(), runsDir, source, carrierDescription());
            recentOutcomes.add(flight.missile().missileId()
                    + " test-case saved: " + saved.getFileName());
        } catch (RuntimeException e) {
            recentOutcomes.add(flight.missile().missileId()
                    + " test-case save failed: " + e.getMessage());
        }
    }

    private String carrierDescription() {
        Vessel current = carrier;
        if (current == null || current.manualMotion() == null) {
            return "none";
        }
        CarrierMotion motion = current.manualMotion();
        return String.format(java.util.Locale.ROOT,
                "id=%s vx=%.1f vy=%.1f vz=%.1f yaw=%.1f pitch=%.1f roll=%.1f yawRate=%.1f pos=(%.0f,%.0f,%.0f)",
                current.id(),
                motion.vxMps(), motion.vyMps(), motion.vzMps(),
                motion.yawDegrees(), motion.pitchDegrees(), motion.rollDegrees(),
                motion.yawRateDegreesPerSec(),
                current.position().x(), current.position().y(), current.position().z());
    }

    /**
     * Spawns (or re-motions) the carrier block ship. The carrier is a real blueprint
     * vessel driven by {@link CarrierMotion}: three-axis velocity, attitude and yaw rate
     * are all user-adjustable through the web carrier endpoint.
     */
    public synchronized Vessel setCarrierMotion(CarrierMotion motion) {
        Vessel current = carrier;
        if (current == null) {
            Vec3d wanted = new Vec3d(0.0, 66.0, 300.0);
            Vec3d start = nearestWater(wanted);
            current = scenario.addVessel(new VesselConfig(
                    "carrier", VesselArchetype.SHIP, start, List.of(start), 1.0));
            carrier = current;
        }
        current.setManualMotion(motion);
        return current;
    }

    public Vessel carrier() {
        return carrier;
    }

    /**
     * Camera-bound fire-control radar on/off switch: while on, each tick lock update
     * runs at the bound camera pose and uplinks the track to the shared data link. The
     * viewer re-posts the camera pose periodically while the switch is on.
     */
    public synchronized void setFireControl(
            boolean enabled,
            Vec3d origin,
            Vec3d forward,
            String targetId
    ) {
        fireControlEnabled = enabled;
        if (origin != null) {
            fireControlOrigin = origin;
        }
        if (forward != null && GuidanceMath.length(forward) > 1.0e-9) {
            fireControlForward = forward;
        }
        if (targetId != null && !targetId.isBlank()) {
            fireControlTargetId = targetId;
        }
        if (!enabled) {
            // Toggling off clears the designation so a later toggle-on designates fresh.
            fireControlTargetId = null;
            fireControlStatus = new FireControlStatus(false, null, null, "off");
        } else {
            // A toggle-on (or pose rebind while on) runs one update immediately so the
            // status snapshot reflects the new pose without waiting for the next tick.
            stepFireControl();
        }
    }

    public FireControlStatus fireControlStatus() {
        return fireControlStatus;
    }

    /** Tick thread: runs one camera-bound fire-control lock update when enabled. */
    private void stepFireControl() {
        if (!fireControlEnabled) {
            return;
        }
        String targetId = fireControlTargetId;
        if (targetId != null && !insideDesignationCone(targetId)) {
            // The designated target left the look cone (camera re-aimed elsewhere):
            // drop the stale designation so aiming at another vessel re-designates it.
            fireControlTargetId = null;
            targetId = null;
        }
        if (targetId == null) {
            targetId = autoDesignate(fireControlOrigin, fireControlForward);
            fireControlTargetId = targetId;
        }
        long now = scenario.clockNanos();
        RadarPlatformState platform = new RadarPlatformState(
                "cam-fire-control", null, fireControlOrigin, fireControlForward,
                new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO, now, now / 1_000_000L);
        FireControlRadarResult result = world.updateFireControlRadar(
                new FireControlRadarRequest(
                        platform, GameplayRadarProfile.navalFireControl(), targetId));
        String mode = result.mode() == GameplayRadarMode.SINGLE_TARGET_TRACK
                ? "LOCKED" : result.mode().name();
        fireControlStatus = new FireControlStatus(
                true, mode, targetId,
                result.status() == null ? "" : result.status());
    }

    /** True when the vessel is still inside the camera's 30° designation cone. */
    private boolean insideDesignationCone(String targetId) {
        for (Vessel vessel : scenario.vessels()) {
            if (!vessel.id().equals(targetId)) {
                continue;
            }
            Vec3d offset = GuidanceMath.subtract(vessel.position(), fireControlOrigin);
            double range = GuidanceMath.length(offset);
            if (range < 1.0e-6) {
                return true;
            }
            double dot = GuidanceMath.dot(
                    GuidanceMath.normalize(offset, fireControlForward), fireControlForward);
            double angle = Math.acos(Math.max(-1.0, Math.min(1.0, dot)));
            return angle < Math.toRadians(30.0);
        }
        // Target no longer exists (destroyed/removed): release the designation.
        return false;
    }

    /** Picks the vessel closest to the camera line of sight inside the gimbal cone. */
    private String autoDesignate(Vec3d origin, Vec3d forward) {
        String bestId = null;
        double bestAngle = Double.MAX_VALUE;
        for (Vessel vessel : scenario.vessels()) {
            Vec3d offset = GuidanceMath.subtract(vessel.position(), origin);
            double range = GuidanceMath.length(offset);
            if (range < 1.0e-6 || range > 60_000.0) {
                continue;
            }
            double dot = GuidanceMath.dot(
                    GuidanceMath.normalize(offset, forward), forward);
            double angle = Math.acos(Math.max(-1.0, Math.min(1.0, dot)));
            if (angle < Math.toRadians(30.0) && angle < bestAngle) {
                bestAngle = angle;
                bestId = vessel.id();
            }
        }
        return bestId;
    }

    /**
     * Manual camera launch: the missile starts at the camera position along the camera
     * look direction, records from launch and is saved as a test case when it hits,
     * crashes or self-destructs on timeout. The IR seeker's FOV follows the camera FOV
     * at launch time ({@code fovDegrees}, zoom included), so a hot blob visible on the
     * user's IR window is exactly what the missile can lock.
     */
    public LaunchConfig launchFromCamera(
            Vec3d origin, Vec3d direction, SeekerKind seekerKind,
            String preferredTargetId, double maxFlightSeconds, double fovDegrees,
            int seekerResolution
    ) {
        String targetId = preferredTargetId;
        if (targetId == null || targetId.isBlank()) {
            // DATALINK/SARH missiles home on what the fire control actually tracks:
            // default to the FC designation so the uplink/illumination matches the launch.
            if ((seekerKind == SeekerKind.DATALINK || seekerKind == SeekerKind.SARH)
                    && fireControlStatus.targetId() != null) {
                targetId = fireControlStatus.targetId();
            }
        }
        if (targetId == null || targetId.isBlank()) {
            double best = Double.POSITIVE_INFINITY;
            for (Vessel vessel : scenario.vessels()) {
                double distance = GuidanceMath.length(
                        GuidanceMath.subtract(vessel.position(), origin));
                if (distance < best) {
                    best = distance;
                    targetId = vessel.id();
                }
            }
        }
        double flightSeconds = Double.isFinite(maxFlightSeconds) && maxFlightSeconds > 0.0
                ? maxFlightSeconds : 45.0;
        LaunchConfig config = new LaunchConfig(
                origin, direction, seekerKind, 300.0, flightSeconds,
                targetId, null,
                IrSeekerConfig.defaults()
                        .withFovDegrees(fovDegrees)
                        .withResolution(seekerResolution),
                "cam-" + (++launchSequence) + "-" + seekerKind.name().toLowerCase(
                        java.util.Locale.ROOT));
        enqueueLaunch(config);
        return config;
    }

    /** Spawns the default vessel set near the origin, each at its sensible altitude. */
    public List<Vessel> spawnDefaultVessels() {
        List<Vessel> spawned = new ArrayList<>();
        spawned.add(spawnVessel("ship-1", VesselArchetype.SHIP,
                new Vec3d(0.0, 66.0, 800.0), 20.0));
        spawned.add(spawnVessel("ship-2", VesselArchetype.SHIP,
                new Vec3d(400.0, 66.0, 1_500.0), 22.0));
        spawned.add(spawnVessel("tank-1", VesselArchetype.TANK,
                new Vec3d(-300.0, 66.0, 1_000.0), 12.0));
        spawned.add(spawnVessel("air-1", VesselArchetype.AIRCRAFT,
                new Vec3d(-500.0, 160.0, 1_200.0), 80.0));
        setCarrierMotion(CarrierMotion.staticHold());
        return spawned;
    }

    /** Spawns a vessel; ships snap to water and use the structured height model. */
    public Vessel spawnVessel(String id, VesselArchetype archetype, Vec3d wanted, double speedMps) {
        GuidanceHeightModel heightField = scenario.heightModel();
        Vec3d start = archetype == VesselArchetype.TANK
                ? GuidanceMatrixRunner.spawnPosition(heightField, archetype, wanted.x(), wanted.z())
                : nearestWater(wanted);
        java.util.List<Vec3d> waypoints = archetype == VesselArchetype.TANK
                ? GuidanceMatrixRunner.tankPatrol(heightField, start, 400.0)
                : List.of(start, nearestWater(new Vec3d(
                        wanted.x() + 600.0, wanted.y(), wanted.z() + 600.0)));
        return scenario.addVessel(new VesselConfig(id, archetype, start, waypoints, speedMps));
    }

    /** Spiral search for the nearest water position (terrain below sea level). */
    public Vec3d nearestWater(Vec3d wanted) {
        GuidanceHeightModel heightField = scenario.heightModel();
        if (!heightField.isLand(wanted.x(), wanted.z())) {
            return wanted;
        }
        for (double radius = 32.0; radius <= 2_048.0; radius += 32.0) {
            for (int step = 0; step < 16; step++) {
                double angle = step * Math.PI * 2.0 / 16.0;
                double x = wanted.x() + Math.cos(angle) * radius;
                double z = wanted.z() + Math.sin(angle) * radius;
                if (!heightField.isLand(x, z)) {
                    return new Vec3d(x, wanted.y(), z);
                }
            }
        }
        return wanted;
    }

    /** Default launch: from water, behind the target along -z with a clear-LOS corridor. */
    public LaunchConfig defaultLaunch(String preferredTargetId, SeekerKind seekerKind, double distanceMeters) {
        Vec3d targetPos = scenario.vessels().stream()
                .filter(vessel -> vessel.id().equals(preferredTargetId))
                .findFirst()
                .map(Vessel::position)
                .orElse(new Vec3d(0.0, 66.0, 800.0));
        Vec3d launch = pickWaterLaunch(targetPos, distanceMeters);
        Vec3d direction = GuidanceMath.normalize(
                GuidanceMath.subtract(targetPos, launch), new Vec3d(0.0, 0.0, 1.0));
        return new LaunchConfig(
                launch, direction, seekerKind, 300.0,
                Math.max(20.0, distanceMeters / 300.0 * 3.0),
                preferredTargetId, null, null,
                "live-" + (++launchSequence) + "-" + seekerKind
        );
    }

    /**
     * Scans 16 bearings around the target (and shrinking distances) for a launch point
     * whose actual launch->target segment stays over water, sampling every 32 m so no
     * island or structure on the path is missed.
     */
    private Vec3d pickWaterLaunch(Vec3d targetPos, double distanceMeters) {
        GuidanceHeightModel heightField = scenario.heightModel();
        double[] distances = {distanceMeters, distanceMeters * 0.66, distanceMeters * 0.4};
        for (double distance : distances) {
            for (int bearing = 0; bearing < 16; bearing++) {
                double angle = bearing * Math.PI * 2.0 / 16.0;
                Vec3d launch = new Vec3d(
                        targetPos.x() - Math.sin(angle) * distance,
                        targetPos.y() + 4.0,
                        targetPos.z() - Math.cos(angle) * distance);
                if (segmentOnWater(heightField, launch, targetPos)) {
                    return launch;
                }
            }
        }
        return new Vec3d(targetPos.x(), targetPos.y() + 4.0, targetPos.z() - distanceMeters);
    }

    private static boolean segmentOnWater(GuidanceHeightModel heightField, Vec3d from, Vec3d to) {
        double dx = to.x() - from.x();
        double dz = to.z() - from.z();
        double length = Math.sqrt(dx * dx + dz * dz);
        int samples = Math.max(2, (int) Math.ceil(length / 32.0));
        for (int i = 0; i <= samples; i++) {
            double x = from.x() + dx * i / samples;
            double z = from.z() + dz * i / samples;
            if (heightField.isLand(x, z) || heightField.terrainHeight(x, z) >= 64.0) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void close() {
        running.set(false);
        tickThread.interrupt();
    }
}
