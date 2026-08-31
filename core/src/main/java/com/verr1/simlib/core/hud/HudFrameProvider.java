package com.verr1.simlib.core.hud;

import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.radar.RadarRwrWarning;
import com.verr1.simlib.core.radar.RadarWeaponStatus;
import com.verr1.simlib.core.radar.SearchRadarFrame;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keeps the previous and current core sensor snapshot and produces an interpolated
 * {@link HudFrame} on the render thread. It also feeds delivered-frame timestamps back to
 * the core latency trackers, keeping the platform renderer free of sensor bookkeeping.
 */
public final class HudFrameProvider {
    private final String worldId;
    private final AtomicLong version = new AtomicLong();
    private volatile SensorSnapshot previous;
    private volatile SensorSnapshot current;

    public HudFrameProvider(String worldId) {
        this.worldId = Objects.requireNonNull(worldId, "worldId");
    }

    public synchronized void capture(
            SearchRadarFrame radar,
            IrSeekerFrameResult infrared,
            List<WorldBoxProjector.WorldBox> boxes,
            List<RadarRwrWarning> rwrWarnings,
            List<RadarWeaponStatus> weapons,
            long captureNanos
    ) {
        SensorSnapshot next = new SensorSnapshot(
                captureNanos,
                radar,
                infrared,
                boxes == null ? List.of() : List.copyOf(boxes),
                rwrWarnings == null ? List.of() : List.copyOf(rwrWarnings),
                weapons == null ? List.of() : List.copyOf(weapons)
        );
        previous = current;
        current = next;
        version.incrementAndGet();
    }

    public synchronized void capture(
            SearchRadarFrame radar,
            IrSeekerFrameResult infrared,
            List<WorldBoxProjector.WorldBox> boxes,
            long captureNanos
    ) {
        capture(radar, infrared, boxes, List.of(), List.of(), captureNanos);
    }

    public HudFrame frame(
            WorldBoxProjector.CameraView camera,
            HudFrameFactory.HudLayout layout,
            double alpha
    ) {
        SensorSnapshot current = this.current;
        if (current == null) {
            return new HudFrameBuilder(System.nanoTime(), version.get(), 0L).build();
        }
        SensorSnapshot previous = this.previous;
        if (previous == null) {
            return buildFrame(current, version.get(), camera, layout);
        }
        HudFrame previousFrame = buildFrame(previous, version.get() - 1, camera, layout);
        HudFrame currentFrame = buildFrame(current, version.get(), camera, layout);
        return HudFrameInterpolator.interpolate(previousFrame, currentFrame, alpha);
    }

    public void recordDeliveries(long deliveredNanos) {
        SensorSnapshot current = this.current;
        if (current == null) {
            return;
        }
        if (current.radar() != null) {
            SimlibCore.lodServer().recordRadarOutputDelivery(
                    worldId, current.radar().radarId(), current.captureNanos(), deliveredNanos
            );
        }
        if (current.infrared() != null) {
            SimlibCore.lodServer().recordIrOutputDelivery(
                    worldId, current.infrared().seekerId(), current.captureNanos(), deliveredNanos
            );
        }
    }

    private static HudFrame buildFrame(
            SensorSnapshot snapshot,
            long version,
            WorldBoxProjector.CameraView camera,
            HudFrameFactory.HudLayout layout
    ) {
        return HudFrameFactory.build(
                snapshot.captureNanos(),
                version,
                snapshot.radar(),
                snapshot.infrared(),
                camera,
                snapshot.boxes(),
                snapshot.rwrWarnings(),
                snapshot.weapons(),
                layout
        );
    }

    public record SensorSnapshot(
            long captureNanos,
            SearchRadarFrame radar,
            IrSeekerFrameResult infrared,
            List<WorldBoxProjector.WorldBox> boxes,
            List<RadarRwrWarning> rwrWarnings,
            List<RadarWeaponStatus> weapons
    ) {
    }
}
