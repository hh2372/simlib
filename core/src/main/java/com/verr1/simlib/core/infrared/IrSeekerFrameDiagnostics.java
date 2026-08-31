package com.verr1.simlib.core.infrared;

public record IrSeekerFrameDiagnostics(
        int targetCandidates,
        int targetRejectedSource,
        int targetRejectedView,
        int targetAccepted,
        int physicalTargets,
        int physicalPositiveTexels,
        int physicalSampleBuckets,
        int physicalRejectedFacing,
        int physicalRejectedProjection,
        int physicalRejectedOcclusion,
        int targetMaintenanceRays,
        int targetMaintenanceHits
) {
    public static IrSeekerFrameDiagnostics empty() {
        return new IrSeekerFrameDiagnostics(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    public IrSeekerFrameDiagnostics {
        targetCandidates = Math.max(0, targetCandidates);
        targetRejectedSource = Math.max(0, targetRejectedSource);
        targetRejectedView = Math.max(0, targetRejectedView);
        targetAccepted = Math.max(0, targetAccepted);
        physicalTargets = Math.max(0, physicalTargets);
        physicalPositiveTexels = Math.max(0, physicalPositiveTexels);
        physicalSampleBuckets = Math.max(0, physicalSampleBuckets);
        physicalRejectedFacing = Math.max(0, physicalRejectedFacing);
        physicalRejectedProjection = Math.max(0, physicalRejectedProjection);
        physicalRejectedOcclusion = Math.max(0, physicalRejectedOcclusion);
        targetMaintenanceRays = Math.max(0, targetMaintenanceRays);
        targetMaintenanceHits = Math.max(0, Math.min(targetMaintenanceRays, targetMaintenanceHits));
    }
}
