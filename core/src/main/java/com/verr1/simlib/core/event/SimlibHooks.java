package com.verr1.simlib.core.event;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Synchronous, cancellable interception hooks held once per world. Unlike the
 * {@link SimlibEventBus} (queue now, dispatch later on the main thread), hooks run inline
 * on the caller's thread so their verdict can veto or rewrite core behavior. Contract for
 * listeners: be fast, never call back into core write paths or sensor queries, and never
 * block — core internal locks may be held while a hook runs.
 *
 * <p>Dispatch guardrails: every listener invocation is isolated — a throwing listener is
 * logged and treated as a no-op (fail-open: an exception never counts as a cancellation),
 * and a listener slower than {@code simlib.hooks.slowWarnNanos} (default 1 ms) is logged
 * with its class name so main-thread abuse is observable instead of silent.</p>
 */
public final class SimlibHooks {
    private static final System.Logger LOGGER = System.getLogger(SimlibHooks.class.getName());
    private static final long SLOW_LISTENER_WARN_NANOS =
            Long.getLong("simlib.hooks.slowWarnNanos", 1_000_000L);

    private final List<Consumer<WeaponResolveHook>> weaponResolveHooks =
            new CopyOnWriteArrayList<>();
    private final List<Consumer<RadarLockHook>> radarLockHooks =
            new CopyOnWriteArrayList<>();
    private final List<Consumer<RadarLaunchHook>> radarLaunchHooks =
            new CopyOnWriteArrayList<>();

    /** Registers a pre-settlement listener; returns a handle that unregisters it. */
    public AutoCloseable onWeaponResolve(Consumer<WeaponResolveHook> listener) {
        return add(weaponResolveHooks, listener);
    }

    /**
     * Registers a pre-commit lock listener (fire-control radars and active seekers,
     * ACQUIRED/SWITCHED edges only); returns a handle that unregisters it.
     */
    public AutoCloseable onRadarLock(Consumer<RadarLockHook> listener) {
        return add(radarLockHooks, listener);
    }

    /** Registers a pre-launch permission listener; returns a handle that unregisters it. */
    public AutoCloseable onRadarLaunch(Consumer<RadarLaunchHook> listener) {
        return add(radarLaunchHooks, listener);
    }

    private static <H> AutoCloseable add(List<Consumer<H>> listeners, Consumer<H> listener) {
        Objects.requireNonNull(listener, "listener");
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    /**
     * Fires the hook through every registered listener in registration order.
     *
     * @return true if any listener canceled the settlement
     */
    public boolean fireWeaponResolve(WeaponResolveHook hook) {
        Objects.requireNonNull(hook, "hook");
        dispatch(weaponResolveHooks, hook, "weapon-resolve");
        return hook.isCanceled();
    }

    /**
     * Fires the lock hook through every registered listener in registration order.
     *
     * @return true if any listener vetoed the lock commit
     */
    public boolean fireRadarLock(RadarLockHook hook) {
        Objects.requireNonNull(hook, "hook");
        dispatch(radarLockHooks, hook, "radar-lock");
        return hook.isCanceled();
    }

    /**
     * Fires the launch hook through every registered listener in registration order.
     *
     * @return true if any listener vetoed the launch
     */
    public boolean fireRadarLaunch(RadarLaunchHook hook) {
        Objects.requireNonNull(hook, "hook");
        dispatch(radarLaunchHooks, hook, "radar-launch");
        return hook.isCanceled();
    }

    /** Cheap guard so hot paths can skip hook allocation when nobody listens. */
    public boolean hasRadarLockHooks() {
        return !radarLockHooks.isEmpty();
    }

    /** Cheap guard so hot paths can skip hook allocation when nobody listens. */
    public boolean hasRadarLaunchHooks() {
        return !radarLaunchHooks.isEmpty();
    }

    private <H> void dispatch(List<Consumer<H>> listeners, H hook, String kind) {
        for (Consumer<H> listener : listeners) {
            long started = System.nanoTime();
            try {
                listener.accept(hook);
            } catch (Throwable error) {
                // Fail-open: a broken listener must never wedge the transition it hooks,
                // and an exception never counts as a cancellation.
                LOGGER.log(System.Logger.Level.WARNING,
                        "simlib " + kind + " hook listener "
                                + listener.getClass().getName() + " threw; treated as no-op",
                        error);
            }
            long elapsed = System.nanoTime() - started;
            if (elapsed > SLOW_LISTENER_WARN_NANOS) {
                LOGGER.log(System.Logger.Level.WARNING,
                        "simlib " + kind + " hook listener " + listener.getClass().getName()
                                + " took " + (elapsed / 1_000_000L) + " ms on the caller thread;"
                                + " hook listeners must stay fast (see SimlibHooks contract)");
            }
        }
    }

    public void clear() {
        weaponResolveHooks.clear();
        radarLockHooks.clear();
        radarLaunchHooks.clear();
    }
}
