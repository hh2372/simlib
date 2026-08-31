package com.verr1.simlib.core.radar;

/**
 * Pluggable identification-friend-or-foe policy. The default {@link FactionIffPolicy}
 * reproduces the historical behavior derived from the fixed {@link TargetFaction} enum;
 * downstream mods can install a custom implementation per world
 * ({@code LodWorld.setIffPolicy}) to express multi-party alliances, dynamic reputation or
 * asymmetric relations without changing core code.
 *
 * <p>Implementations must be side-effect free and thread safe: the same policy object is
 * consulted from controller updates, the weapon chain and RWR evaluation, possibly on
 * different threads.</p>
 */
public interface IffPolicy {

    /**
     * Whether the target may be selected as a fire-control / seeker lock candidate or a
     * weapon launch target. Friendly-but-trackable targets stay visible to search radar
     * regardless of this verdict.
     */
    boolean isLockable(RadarTargetState target);

    /**
     * Whether an emitter of {@code emitterFaction} counts as friendly toward a receiver of
     * {@code receiverFaction} (RWR suppresses friendly emitters). Receives both factions so
     * multi-party policies can implement alliance matrices.
     */
    boolean isFriendlyEmitter(TargetFaction receiverFaction, TargetFaction emitterFaction);

    /**
     * Whether an emission is a valid attack target for anti-radiation (passive) seekers.
     * The default faction policy attacks anything not flagged {@link TargetFaction#FRIEND}.
     */
    boolean isThreatEmitter(RadarEmission emission);

    /** The historical enum-based policy (default for every world). */
    static IffPolicy factionBased() {
        return FactionIffPolicy.INSTANCE;
    }
}
