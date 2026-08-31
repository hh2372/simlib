package com.verr1.simlib.core.debug.guidance;

import java.util.List;

/**
 * Quantified tracking-stability assertion evaluated from a recorded flight. After the
 * first acquisition (the first frame with a seeker target) the seeker must keep the
 * target: the hold ratio, the longest loss gap and the number of re-acquisition cycles
 * are measured and compared against fixed thresholds.
 *
 * <p>Thresholds (10 Hz frames): a track is stable when at least 85% of post-acquisition
 * frames stay on target, no loss gap exceeds 5 frames (0.5 s) and the seeker drops and
 * re-acquires at most twice. Terminal loss in the impact frame does not count against
 * stability: flights ending in HIT or TERRAIN are judged up to and including their last
 * tracked frame.
 */
public record TrackingStability(
        boolean acquired,
        int framesAfterAcquire,
        int trackedFrames,
        double holdRatio,
        int lostEvents,
        int maxLostGapFrames,
        boolean stable,
        String reason
) {
    public static final double MIN_HOLD_RATIO = 0.85;
    public static final int MAX_LOST_GAP_FRAMES = 5;
    public static final int MAX_LOST_EVENTS = 2;

    public static TrackingStability evaluate(List<MissileRunRecorder.Frame> frames) {
        int acquireIndex = -1;
        for (int i = 0; i < frames.size(); i++) {
            if (frames.get(i).seeker().hasTarget()) {
                acquireIndex = i;
                break;
            }
        }
        if (acquireIndex < 0) {
            return new TrackingStability(
                    false, 0, 0, 1.0, 0, 0, false, "never acquired");
        }
        int tracked = 0;
        int lostEvents = 0;
        int gap = 0;
        int maxGap = 0;
        boolean previousTracked = true;
        int after = frames.size() - acquireIndex;
        for (int i = acquireIndex; i < frames.size(); i++) {
            boolean hasTarget = frames.get(i).seeker().hasTarget();
            if (hasTarget) {
                tracked++;
                gap = 0;
                if (!previousTracked) {
                    lostEvents++;
                }
            } else {
                gap++;
                maxGap = Math.max(maxGap, gap);
            }
            previousTracked = hasTarget;
        }
        double holdRatio = tracked / (double) after;
        boolean stable = holdRatio >= MIN_HOLD_RATIO
                && maxGap <= MAX_LOST_GAP_FRAMES
                && lostEvents <= MAX_LOST_EVENTS;
        StringBuilder reason = new StringBuilder("acquired at frame ").append(acquireIndex);
        if (holdRatio < MIN_HOLD_RATIO) {
            reason.append("; holdRatio ").append(String.format(
                    java.util.Locale.ROOT, "%.2f", holdRatio)).append(" < ").append(MIN_HOLD_RATIO);
        }
        if (maxGap > MAX_LOST_GAP_FRAMES) {
            reason.append("; lostGap ").append(maxGap).append(" > ").append(MAX_LOST_GAP_FRAMES);
        }
        if (lostEvents > MAX_LOST_EVENTS) {
            reason.append("; lostEvents ").append(lostEvents).append(" > ").append(MAX_LOST_EVENTS);
        }
        return new TrackingStability(
                true, after, tracked, holdRatio, lostEvents, maxGap, stable, reason.toString());
    }
}
