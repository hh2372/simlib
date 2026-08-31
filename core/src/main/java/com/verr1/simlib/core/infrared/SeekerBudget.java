package com.verr1.simlib.core.infrared;

public record SeekerBudget(
        int maxCandidates,
        int maxRefinedTargets,
        int maxPatchRays,
        int maxRepresentativeRays,
        int cacheTtlTicks
) {
    public SeekerBudget {
        maxCandidates = clamp(maxCandidates, 1, 1024);
        maxRefinedTargets = clamp(maxRefinedTargets, 0, maxCandidates);
        maxPatchRays = clamp(maxPatchRays, 0, 16384);
        maxRepresentativeRays = clamp(maxRepresentativeRays, 0, 4096);
        cacheTtlTicks = clamp(cacheTtlTicks, 0, 1200);
    }

    public static SeekerBudget defaults(SeekerMode mode) {
        return switch (mode == null ? SeekerMode.SEARCH : mode) {
            case SEARCH -> new SeekerBudget(16, 2, 24, 16, 8);
            case ACQUIRE -> new SeekerBudget(24, 4, 64, 24, 5);
            case TRACK -> new SeekerBudget(12, 3, 96, 16, 3);
            case LOST -> new SeekerBudget(20, 2, 32, 20, 10);
        };
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
