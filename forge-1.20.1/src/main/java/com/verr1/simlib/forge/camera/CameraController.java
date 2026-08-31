package com.verr1.simlib.forge.camera;

import com.verr1.simlib.forge.mixin.client.CameraAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

/**
 * Client-only camera rig for the SimLib camera-arrow feature.
 *
 * <p>Strict separation of concerns (kept from the source study):
 * <ul>
 *   <li>The player entity and its model are never touched: this class only overrides the
 *       {@link Camera} state after vanilla {@code Camera.setup} has run, so movement, input,
 *       network sync and aiming (which use the camera entity, not the Camera object) are
 *       unaffected.</li>
 *   <li>All interpolated reads follow the vanilla {@code xOld -> x} / partialTick pattern used by
 *       {@code LevelRenderer.renderEntity}, so server 20 tick/s updates stay smooth.</li>
 * </ul>
 *
 * <p>All state lives on the client thread; no synchronization is needed. The lock point is kept in
 * memory for the whole client session (survives logout/relog) and is never persisted, which keeps
 * the feature free of any server-side state or networking.
 */
public final class CameraController {

    /** Which object currently owns the viewpoint. */
    public enum Mode {
        /** Camera stays on the player (vanilla behaviour, roll overlay may still apply). */
        NONE,
        /** Camera rides arrow 1 and looks along the arrow's velocity. */
        ARROW_SPEED,
        /** Camera rides arrow 2 and looks at the lock point (velocity direction as fallback). */
        ARROW_LOCK,
        /**
         * Camera position rides a generic entity (e.g. a guided missile); rotation is NOT
         * overridden — the player keeps mouse look, and the view direction stays synced to the
         * server through the vanilla player rotation. Used by operator-in-the-loop weapons that
         * need a first-person feed from the munition.
         */
        ENTITY_RIDE,
        /**
         * Camera position hovers at a view-relative anchor around the local player (e.g. a
         * raised launcher sight at the right hand); rotation is NOT overridden. The anchor is
         * recomputed every frame from the player's interpolated view, so it stays glued to the
         * hand while the player looks around.
         */
        PLAYER_ANCHOR
    }

    private static final CameraController INSTANCE = new CameraController();

    public static CameraController get() {
        return INSTANCE;
    }

    private Mode mode = Mode.NONE;
    @Nullable
    private Entity boundEntity;

    /** ENTITY_RIDE: camera is pushed this far forward along the entity velocity (nose camera). */
    private double rideForwardOffset;
    /** PLAYER_ANCHOR: view-space anchor offset (eye + forward*f + right*r + worldUp*u). */
    private double anchorForward;
    private double anchorRight;
    private double anchorUp;

    @Nullable
    private Vec3 lockPoint;

    /** Roll angular velocity in degrees per second (positive rolls around the view axis). */
    private double rollSpeedDegPerSec;
    /** Roll angle sampled pair for tickDelta interpolation (degrees). */
    private float rollOld;
    private float roll;

    /** Target view angles sampled pair for tickDelta interpolation (degrees). */
    private float yawOld;
    private float yaw;
    private float pitchOld;
    private float pitch;

    /** Arrow velocity sampled pair for tickDelta interpolation. */
    private Vec3 velOld = Vec3.ZERO;
    private Vec3 velCur = Vec3.ZERO;

    private CameraController() {
    }

    /* ---------------------------------------------------------------- binding */

    public void bind(Entity entity, Mode newMode) {
        this.boundEntity = entity;
        this.mode = newMode;
        this.velOld = this.velCur = entity.getDeltaMovement();
        float[] target = computeTargetAngles(entity, 1.0F);
        this.yawOld = this.yaw = target[0];
        this.pitchOld = this.pitch = target[1];
    }

    /**
     * Binds the camera to ride a generic entity: position follows the (interpolated) entity,
     * pushed {@code forwardOffset} blocks along its current velocity (0 keeps the entity origin);
     * rotation stays player-controlled.
     */
    public void bindEntityRide(Entity entity, double forwardOffset) {
        this.rideForwardOffset = forwardOffset;
        bind(entity, Mode.ENTITY_RIDE);
    }

    /**
     * Binds the camera to a view-relative anchor around the local player:
     * {@code eye + viewForward*forward + viewRight*right + (0, up, 0)} every frame; rotation
     * stays player-controlled. {@code right} is {@code forward × worldUp} (screen-right).
     */
    public void bindPlayerAnchor(double forward, double right, double up) {
        this.anchorForward = forward;
        this.anchorRight = right;
        this.anchorUp = up;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            bind(player, Mode.PLAYER_ANCHOR);
        }
    }

    public void unbind() {
        this.boundEntity = null;
        this.mode = Mode.NONE;
        this.rideForwardOffset = 0.0D;
        this.anchorForward = 0.0D;
        this.anchorRight = 0.0D;
        this.anchorUp = 0.0D;
    }

    public boolean isBound() {
        return this.boundEntity != null && this.mode != Mode.NONE;
    }

    /** True while the bound entity still exists and is in the current client level. */
    public boolean isBoundActive() {
        if (!isBound()) {
            return false;
        }
        if (!isEntityActive(this.boundEntity)) {
            unbind();
            return false;
        }
        return true;
    }

    /**
     * Whether the current mode overrides camera yaw/pitch ({@link #applyCameraSetup} only
     * overrides position for the player-look modes {@link Mode#ENTITY_RIDE} and
     * {@link Mode#PLAYER_ANCHOR}; callers like {@code ViewportEvent.ComputeCameraAngles} must
     * skip angle overrides in those modes so mouse look keeps working).
     */
    public boolean overridesRotation() {
        return this.mode == Mode.ARROW_SPEED || this.mode == Mode.ARROW_LOCK;
    }

    private static boolean isEntityActive(Entity entity) {
        Minecraft minecraft = Minecraft.getInstance();
        return !entity.isRemoved()
                && entity.isAlive()
                && entity.level() == minecraft.level
                && !(entity instanceof SimlibCameraArrow cameraArrow && cameraArrow.isInGround());
    }

    /** Called from the client logout event: camera state resets, lock point is intentionally kept. */
    public void onLoggedOut() {
        unbind();
        this.rollSpeedDegPerSec = 0.0D;
        this.rollOld = 0.0F;
        this.roll = 0.0F;
    }

    /* ---------------------------------------------------------------- lock point */

    @Nullable
    public Vec3 getLockPoint() {
        return this.lockPoint;
    }

    public void setLockPoint(Vec3 target) {
        this.lockPoint = target;
    }

    /** @return true when a lock point existed and was cleared. */
    public boolean clearLockPoint() {
        boolean had = this.lockPoint != null;
        this.lockPoint = null;
        return had;
    }

    /* ---------------------------------------------------------------- roll command state */

    public double getRollSpeedDegPerSec() {
        return this.rollSpeedDegPerSec;
    }

    public void setRollSpeed(double degPerSec) {
        this.rollSpeedDegPerSec = Mth.clamp(degPerSec, -3600.0D, 3600.0D);
    }

    public void resetRoll() {
        this.rollOld = 0.0F;
        this.roll = 0.0F;
    }

    /* ---------------------------------------------------------------- per game tick (20 Hz) */

    /**
     * Mirrors the vanilla entity pattern: current values become the old values, then one tick of
     * roll integration / arrow target angles advances. Frames interpolate between the pair.
     */
    public void clientTick() {
        this.rollOld = this.roll;
        if (this.rollSpeedDegPerSec != 0.0D) {
            this.roll = Mth.wrapDegrees((float) (this.roll + this.rollSpeedDegPerSec * 0.05D));
        }
        if (!isBound()) {
            return;
        }
        if (!isBoundActive()) {
            return; // unbind() already ran inside isBoundActive()
        }
        Entity entity = this.boundEntity;
        this.velOld = this.velCur;
        this.velCur = entity.getDeltaMovement();
        if (!overridesRotation()) {
            return; // ENTITY_RIDE / PLAYER_ANCHOR leave angles to the player; velocity pair
                    // above still feeds the ride nose-offset interpolation.
        }
        this.yawOld = this.yaw;
        this.pitchOld = this.pitch;
        float[] target = computeTargetAngles(entity, 1.0F);
        this.yaw = target[0];
        this.pitch = target[1];
    }

    /* ---------------------------------------------------------------- per frame (render thread, same client thread) */

    /**
     * Applies position and base rotation to the camera. Invoked from the {@code Camera.setup} tail
     * mixin, after vanilla has computed the player-anchored pose for this frame.
     *
     * @return true when the override took effect this frame.
     */
    public boolean applyCameraSetup(Camera camera, float partialTick) {
        if (!isBoundActive()) {
            return false;
        }
        Entity entity = this.boundEntity;
        CameraAccess access = (CameraAccess) camera;
        if (this.mode == Mode.PLAYER_ANCHOR) {
            access.simlib$setPosition(computeAnchorPosition(partialTick));
            return true;
        }
        Vec3 position = interpolatedEntityPosition(entity, partialTick);
        if (this.mode == Mode.ENTITY_RIDE) {
            access.simlib$setPosition(applyRideForwardOffset(entity, position, partialTick));
            return true;
        }
        float[] angles = computeTargetAngles(entity, partialTick);
        access.simlib$setPosition(position);
        access.simlib$setRotation(angles[0], angles[1]);
        return true;
    }

    /** PLAYER_ANCHOR: current frame anchor = eye + forward*f + (forward×up)*r + (0, u, 0). */
    private Vec3 computeAnchorPosition(float partialTick) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return interpolatedEntityPosition(this.boundEntity, partialTick);
        }
        Vec3 eye = player.getEyePosition(partialTick);
        Vec3 forward = player.getViewVector(partialTick).normalize();
        Vec3 right = forward.cross(new Vec3(0.0D, 1.0D, 0.0D));
        if (right.lengthSqr() < 1.0e-12D) {
            right = new Vec3(1.0D, 0.0D, 0.0D);
        } else {
            right = right.normalize();
        }
        return eye
                .add(forward.scale(this.anchorForward))
                .add(right.scale(this.anchorRight))
                .add(0.0D, this.anchorUp, 0.0D);
    }

    /** ENTITY_RIDE: push the camera forward along the entity velocity (nose view). */
    private Vec3 applyRideForwardOffset(Entity entity, Vec3 position, float partialTick) {
        if (this.rideForwardOffset == 0.0D) {
            return position;
        }
        // Interpolated velocity pair (sampled in clientTick): the raw per-tick deltaMovement
        // changes direction in 20 Hz steps, which visibly jumps the nose camera on turning
        // munitions; the interpolated pair advances in lockstep with the position lerp.
        Vec3 velocity = this.velOld.lerp(this.velCur, partialTick);
        if (velocity.lengthSqr() <= 1.0e-12D) {
            return position;
        }
        return position.add(velocity.normalize().scale(this.rideForwardOffset));
    }

    /** Interpolated entity origin, identical to what {@code LevelRenderer.renderEntity} renders. */
    public static Vec3 interpolatedEntityPosition(Entity entity, float partialTick) {
        return new Vec3(
                Mth.lerp((double) partialTick, entity.xOld, entity.getX()),
                Mth.lerp((double) partialTick, entity.yOld, entity.getY()),
                Mth.lerp((double) partialTick, entity.zOld, entity.getZ())
        );
    }

    public float interpolatedYaw(float partialTick) {
        return Mth.rotLerp(partialTick, this.yawOld, this.yaw);
    }

    public float interpolatedPitch(float partialTick) {
        return Mth.lerp(partialTick, this.pitchOld, this.pitch);
    }

    public float interpolatedRoll(float partialTick) {
        return Mth.rotLerp(partialTick, this.rollOld, this.roll);
    }

    public Mode getMode() {
        return this.mode;
    }

    /** Currently bound entity, or null; used to detect entity leave events. */
    @Nullable
    public Entity getBoundEntity() {
        return this.boundEntity;
    }

    /* ---------------------------------------------------------------- angle computation */

    /**
     * Computes {@code {yaw, pitch}} in vanilla camera angle convention.
     *
     * <ul>
     *   <li>ARROW_SPEED: direction = interpolated arrow velocity.</li>
     *   <li>ARROW_LOCK: direction = lock point minus interpolated arrow position; falls back to the
     *       velocity direction when no lock point exists (documented requirement).</li>
     * </ul>
     */
    private float[] computeTargetAngles(Entity entity, float partialTick) {
        Vec3 direction = null;
        if (this.mode == Mode.ARROW_LOCK && this.lockPoint != null) {
            Vec3 toTarget = this.lockPoint.subtract(interpolatedEntityPosition(entity, partialTick));
            if (toTarget.lengthSqr() > 1.0E-6D) {
                direction = toTarget.normalize();
            }
        }
        if (direction == null) {
            Vec3 velocity = this.velOld.lerp(this.velCur, partialTick);
            if (velocity.lengthSqr() > 1.0E-8D) {
                direction = velocity.normalize();
            }
        }
        if (direction == null) {
            return new float[]{this.yaw, this.pitch}; // keep last known orientation
        }
        // Inverse of Entity.calculateViewVector: d.y = -sin(xRot), d.x = -sin(yRot)*cos(xRot), d.z = cos(yRot)*cos(xRot)
        float newPitch = (float) Math.toDegrees(Math.asin(Mth.clamp(-direction.y, -1.0D, 1.0D)));
        float newYaw = (float) Math.toDegrees(Mth.atan2(-direction.x, direction.z));
        return new float[]{newYaw, newPitch};
    }
}
