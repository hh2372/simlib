package com.verr1.simlib.core.radar;

/**
 * Default {@link IffPolicy} backed by the fixed {@link TargetFaction} enum: FRIEND targets
 * are not lockable, same-faction non-UNKNOWN emitters are friendly to each other, and
 * anti-radiation seekers attack any emitter not flagged FRIEND.
 */
public final class FactionIffPolicy implements IffPolicy {
    public static final FactionIffPolicy INSTANCE = new FactionIffPolicy();

    private FactionIffPolicy() {
    }

    @Override
    public boolean isLockable(RadarTargetState target) {
        return target != null && !target.attributes().friendly();
    }

    @Override
    public boolean isFriendlyEmitter(TargetFaction receiverFaction, TargetFaction emitterFaction) {
        return receiverFaction != TargetFaction.UNKNOWN
                && emitterFaction != TargetFaction.UNKNOWN
                && receiverFaction == emitterFaction;
    }

    @Override
    public boolean isThreatEmitter(RadarEmission emission) {
        return emission != null && emission.emitterFaction() != TargetFaction.FRIEND;
    }
}
