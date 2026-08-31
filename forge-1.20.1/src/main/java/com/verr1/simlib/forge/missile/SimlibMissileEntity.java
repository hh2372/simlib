package com.verr1.simlib.forge.missile;

import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.debug.guidance.IrSeekerConfig;
import com.verr1.simlib.core.debug.guidance.LodIrSeeker;
import com.verr1.simlib.core.debug.guidance.LodRadarSeeker;
import com.verr1.simlib.core.debug.guidance.LodSarhSeeker;
import com.verr1.simlib.core.debug.guidance.LodPassiveRadarSeeker;
import com.verr1.simlib.core.debug.guidance.RadarSeekerConfig;
import com.verr1.simlib.core.debug.guidance.RadarSeekerOutput;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.DataLinkMessage;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.forge.SimlibWorldIds;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;

/**
 * Server-side missile entity driven by a SimLib seeker (active radar, SARH, passive
 * anti-radiation, data link + inertial, or IR). Each game tick it queries the LOD world's
 * seeker controllers, steers toward the reported bearing, sweeps for collisions and
 * explodes on impact. The missile itself is a plain Minecraft entity — all sensor physics
 * stays in core.
 *
 * <p>For SARH/DATALINK missiles the entity keeps a virtual illuminator alive: each tick it
 * runs a fire-control update at the launch pose locking the designated target, so the
 * shared data link and the illumination emission stay fresh while the missile is in flight.
 * This models a launcher that continues to support its own weapon.</p>
 */
public final class SimlibMissileEntity extends Entity {
    /** Seeker kinds; mirrors {@code SeekerKind} without dragging the debug enum into NBT. */
    public static final int KIND_IR = 0;
    public static final int KIND_RADAR = 1;
    public static final int KIND_DATALINK = 2;
    public static final int KIND_SARH = 3;
    public static final int KIND_PASSIVE = 4;

    private static final double DEFAULT_SPEED_MPS = 300.0;
    private static final double MAX_FLIGHT_SECONDS = 60.0;
    /** Self-destruct explosion yield (blocks), roughly TNT-sized. */
    private static final float EXPLOSION_POWER = 4.0f;

    private int kind = KIND_RADAR;
    private String designatedTargetId = "";
    private Vec3d launchOrigin;
    private Vec3d launchDirection;
    private long launchGameTick = Long.MIN_VALUE;
    private LodRadarSeeker radarSeeker;
    private LodSarhSeeker sarhSeeker;
    private LodPassiveRadarSeeker passiveSeeker;
    private LodIrSeeker irSeeker;
    private boolean lastSeekerLocked;

    public SimlibMissileEntity(EntityType<? extends SimlibMissileEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    /** Spawns a missile at a position along a direction; launched by the given entity. */
    public SimlibMissileEntity(
            Level level,
            Vec3 origin,
            Vec3 direction,
            int kind,
            String designatedTargetId
    ) {
        this(SimlibMissileRegistry.MISSILE_ENTITY.get(), level);
        setPos(origin.x, origin.y, origin.z);
        this.kind = kind;
        this.designatedTargetId = designatedTargetId == null ? "" : designatedTargetId;
        this.launchOrigin = new Vec3d(origin.x, origin.y, origin.z);
        this.launchDirection = new Vec3d(direction.x, direction.y, direction.z);
        Vec3d nd = normalize(launchDirection, new Vec3d(0.0, 0.0, 1.0));
        setDeltaMovement(nd.x() * DEFAULT_SPEED_MPS, nd.y() * DEFAULT_SPEED_MPS,
                nd.z() * DEFAULT_SPEED_MPS);
        this.launchGameTick = level.getGameTime();
    }

    public int kind() {
        return kind;
    }

    private String worldId() {
        return SimlibWorldIds.of((ServerLevel) level());
    }

    private long nowNanos() {
        return level().getGameTime() * 50_000_000L;
    }

    private Vec3d positionVec() {
        return new Vec3d(getX(), getY(), getZ());
    }

    private Vec3d directionVec() {
        Vec3 v = getDeltaMovement();
        return normalize(new Vec3d(v.x, v.y, v.z), new Vec3d(0.0, 0.0, 1.0));
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            return;
        }
        if (launchGameTick == Long.MIN_VALUE) {
            launchGameTick = level().getGameTime();
        }
        if (launchOrigin == null) {
            launchOrigin = positionVec();
            launchDirection = directionVec();
        }
        long elapsedTicks = level().getGameTime() - launchGameTick;
        if (elapsedTicks * 0.05 >= MAX_FLIGHT_SECONDS) {
            explode(null);
            return;
        }

        // Keep the launcher's support alive for SARH/DATALINK: one fire-control update at
        // the launch pose per tick maintains the lock illumination and the data link.
        if ((kind == KIND_SARH || kind == KIND_DATALINK) && !designatedTargetId.isBlank()) {
            keepIlluminatorAlive();
        }

        Vec3d direction = seekerDirection();
        lastSeekerLocked = direction != null;
        if (direction != null) {
            setDeltaMovement(
                    direction.x() * DEFAULT_SPEED_MPS,
                    direction.y() * DEFAULT_SPEED_MPS,
                    direction.z() * DEFAULT_SPEED_MPS);
        }

        Vec3 from = position();
        Vec3 to = from.add(getDeltaMovement().scale(0.05));
        // Block collision: explode on the first terrain/structure hit.
        BlockHitResult blockHit = level().clip(new ClipContext(
                from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        if (blockHit.getType() == HitResult.Type.BLOCK) {
            setPos(blockHit.getLocation());
            explode("terrain");
            return;
        }
        // Entity collision: explode on any entity along the swept segment.
        Vec3d swept = new Vec3d(to.x - from.x, to.y - from.y, to.z - from.z);
        var box = getBoundingBox().expandTowards(new Vec3(swept.x(), swept.y(), swept.z()))
                .inflate(1.0);
        List<Entity> hits = level().getEntities(this, box, e -> e != this && e.isAlive());
        if (!hits.isEmpty()) {
            explode(hits.get(0).getDisplayName().getString());
            return;
        }
        setPos(to);
        recordGuidedTrail();
        // Exhaust trail particles (client-side visual only).
        if (level() instanceof ServerLevel server && level().getGameTime() % 2 == 0) {
            server.sendParticles(ParticleTypes.CLOUD,
                    getX(), getY(), getZ(), 1, 0.05, 0.05, 0.05, 0.0);
        }
    }

    /** SARH/DATALINK support: refresh the illuminator fire-control lock from launch pose. */
    private void keepIlluminatorAlive() {
        long now = nowNanos();
        RadarPlatformState illuminator = new RadarPlatformState(
                getUUID() + ":illum", null, launchOrigin, launchDirection,
                new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO, now, now / 1_000_000L);
        SimlibCore.lodServer().updateFireControlRadar(worldId(), new FireControlRadarRequest(
                illuminator, GameplayRadarProfile.navalFireControl(), designatedTargetId));
    }

    /** One seeker update; returns the steering direction or null when the seeker is blind. */
    private Vec3d seekerDirection() {
        String worldId = worldId();
        long now = nowNanos();
        Vec3d pos = positionVec();
        Vec3d dir = directionVec();
        Vec3d up = new Vec3d(0.0, 1.0, 0.0);
        switch (kind) {
            case KIND_IR -> {
                if (irSeeker == null) {
                    irSeeker = new LodIrSeeker(
                            getUUID() + ":seeker", IrSeekerConfig.defaults(), null,
                            query -> SimlibCore.lodServer().queryIrSeekerFrame(worldId, query));
                }
                var out = irSeeker.update(pos, dir, up, now);
                return out.hasTarget() ? out.targetDirection() : null;
            }
            case KIND_RADAR -> {
                if (radarSeeker == null) {
                    radarSeeker = new LodRadarSeeker(
                            getUUID() + ":seeker", RadarSeekerConfig.defaults(),
                            request -> SimlibCore.lodServer().updateActiveRadarSeeker(worldId, request));
                }
                RadarPlatformState platform = new RadarPlatformState(
                        radarSeeker.seekerId(), null, pos, dir, up,
                        new Vec3d(dir.x() * DEFAULT_SPEED_MPS, dir.y() * DEFAULT_SPEED_MPS,
                                dir.z() * DEFAULT_SPEED_MPS),
                        now, now / 1_000_000L);
                RadarSeekerOutput out = radarSeeker.update(platform, now);
                return out.hasTarget() ? out.targetDirection() : null;
            }
            case KIND_SARH -> {
                if (sarhSeeker == null) {
                    sarhSeeker = new LodSarhSeeker(
                            getUUID() + ":seeker", RadarSeekerConfig.semiActive(),
                            request -> SimlibCore.lodServer().updateSemiActiveRadarSeeker(worldId, request));
                    sarhSeeker.setDesignatedTargetId(designatedTargetId);
                }
                RadarPlatformState platform = new RadarPlatformState(
                        sarhSeeker.seekerId(), null, pos, dir, up,
                        new Vec3d(dir.x() * DEFAULT_SPEED_MPS, dir.y() * DEFAULT_SPEED_MPS,
                                dir.z() * DEFAULT_SPEED_MPS),
                        now, now / 1_000_000L);
                RadarSeekerOutput out = sarhSeeker.update(platform, now);
                return out.hasTarget() ? out.targetDirection() : null;
            }
            case KIND_PASSIVE -> {
                if (passiveSeeker == null) {
                    passiveSeeker = new LodPassiveRadarSeeker(
                            getUUID() + ":seeker", RadarSeekerConfig.passive(),
                            request -> SimlibCore.lodServer().updatePassiveRadarSeeker(worldId, request));
                }
                RadarPlatformState platform = new RadarPlatformState(
                        passiveSeeker.seekerId(), null, pos, dir, up,
                        new Vec3d(dir.x() * DEFAULT_SPEED_MPS, dir.y() * DEFAULT_SPEED_MPS,
                                dir.z() * DEFAULT_SPEED_MPS),
                        now, now / 1_000_000L);
                RadarSeekerOutput out = passiveSeeker.update(platform, now);
                return out.hasTarget() ? out.targetDirection() : null;
            }
            case KIND_DATALINK -> {
                Optional<DataLinkMessage> uplink = SimlibCore.lodServer().radarDataLinkLatest(
                        worldId, designatedTargetId, now);
                if (uplink.isEmpty()) {
                    return null;
                }
                Vec3d target = uplink.get().extrapolatedPosition(now);
                return normalize(subtract(target, pos), dir);
            }
            default -> {
                return null;
            }
        }
    }

    /** Self-destruct: explode and discard. */
    private void explode(String hitWhat) {
        if (level().isClientSide) {
            return;
        }
        finishGuidedTrail(hitWhat);
        ServerLevel server = (ServerLevel) level();
        server.explode(this, getX(), getY(), getZ(), EXPLOSION_POWER,
                Level.ExplosionInteraction.TNT);
        discard();
    }

    private void recordGuidedTrail() {
        if (!hasSeeker()) {
            return;
        }
        SimlibCore.lodServer().updateGuidedEntityTrail(
                worldId(), trajectoryEntityId(), seekerKindLabel(), positionVec(), lastSeekerLocked);
    }

    private void finishGuidedTrail(String hitWhat) {
        if (!hasSeeker()) {
            return;
        }
        boolean hit = hitWhat != null && !"terrain".equals(hitWhat);
        String reason = hit ? "HIT " + hitWhat
                : "terrain".equals(hitWhat) ? "TERRAIN_CRASH" : "TIMEOUT";
        SimlibCore.lodServer().finishGuidedEntityTrail(
                worldId(), trajectoryEntityId(), seekerKindLabel(), positionVec(),
                lastSeekerLocked, hit, reason);
    }

    private boolean hasSeeker() {
        return kind == KIND_IR || kind == KIND_RADAR
                || kind == KIND_SARH || kind == KIND_PASSIVE;
    }

    private String seekerKindLabel() {
        return switch (kind) {
            case KIND_IR -> "IR";
            case KIND_RADAR -> "RADAR";
            case KIND_SARH -> "SARH";
            case KIND_PASSIVE -> "PASSIVE";
            default -> "SEEKER";
        };
    }

    private String trajectoryEntityId() {
        return "mc:" + getStringUUID();
    }

    // ---- helpers -----------------------------------------------------------

    private static Vec3d normalize(Vec3d v, Vec3d fallback) {
        double len = Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
        return len > 1.0e-9
                ? new Vec3d(v.x() / len, v.y() / len, v.z() / len) : fallback;
    }

    private static Vec3d subtract(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() - b.x(), a.y() - b.y(), a.z() - b.z());
    }

    // ---- persistence ------------------------------------------------------

    @Override
    protected void defineSynchedData() {
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        kind = tag.getInt("Kind");
        designatedTargetId = tag.getString("DesignatedTarget");
        if (tag.contains("LaunchX")) {
            launchOrigin = new Vec3d(tag.getDouble("LaunchX"),
                    tag.getDouble("LaunchY"), tag.getDouble("LaunchZ"));
        }
        if (tag.contains("LaunchDirX")) {
            launchDirection = new Vec3d(tag.getDouble("LaunchDirX"),
                    tag.getDouble("LaunchDirY"), tag.getDouble("LaunchDirZ"));
        }
        launchGameTick = tag.getLong("LaunchTick");
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Kind", kind);
        tag.putString("DesignatedTarget", designatedTargetId);
        if (launchOrigin != null) {
            tag.putDouble("LaunchX", launchOrigin.x());
            tag.putDouble("LaunchY", launchOrigin.y());
            tag.putDouble("LaunchZ", launchOrigin.z());
        }
        if (launchDirection != null) {
            tag.putDouble("LaunchDirX", launchDirection.x());
            tag.putDouble("LaunchDirY", launchDirection.y());
            tag.putDouble("LaunchDirZ", launchDirection.z());
        }
        tag.putLong("LaunchTick", launchGameTick);
    }
}
