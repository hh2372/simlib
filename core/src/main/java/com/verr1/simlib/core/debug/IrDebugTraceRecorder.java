package com.verr1.simlib.core.debug;



import com.verr1.simlib.core.infrared.IrSeekerFrameDiagnostics;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.SeekerBudget;
import com.verr1.simlib.core.infrared.SeekerContact;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.SeekerSearch;
import com.verr1.simlib.core.infrared.SeekerSearchResult;
import com.verr1.simlib.core.sensor.SignalType;
import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public final class IrDebugTraceRecorder {
    private static final int EVENT_LIMIT = 4096;
    private static final Object LOCK = new Object();
    private static final ArrayDeque<String> EVENTS = new ArrayDeque<>();
    private static final AtomicLong SEQUENCE = new AtomicLong();

    private IrDebugTraceRecorder() {
    }

    public static void recordSuccess(String worldId, IrSeekerFrameQuery query, IrSeekerFrameResult result, double durationMs) {
        StringBuilder builder = new StringBuilder(1024 + result.radiance().length * 10);
        appendPrefix(builder, "irFrameQuery", worldId, durationMs);
        builder.append(",\"ok\":true,");
        builder.append("\"query\":");
        appendQuery(builder, query);
        builder.append(",\"result\":");
        appendResult(builder, result);
        builder.append('}');
        record(builder.toString());
    }

    public static void recordError(String worldId, IrSeekerFrameQuery query, RuntimeException error, double durationMs) {
        StringBuilder builder = new StringBuilder(1024);
        appendPrefix(builder, "irFrameQuery", worldId, durationMs);
        builder.append(",\"ok\":false,");
        builder.append("\"error\":\"").append(json(error.getClass().getSimpleName())).append("\",");
        builder.append("\"message\":\"").append(json(error.getMessage() == null ? "" : error.getMessage())).append("\",");
        builder.append("\"query\":");
        appendQuery(builder, query);
        builder.append('}');
        record(builder.toString());
    }

    public static void recordSeekerSearch(String worldId, SeekerQuery query, SeekerSearchResult result, double durationMs) {
        StringBuilder builder = new StringBuilder(1024 + result.contacts().size() * 220);
        appendPrefix(builder, "seekerSearch", worldId, durationMs);
        builder.append(",\"ok\":true,");
        builder.append("\"query\":");
        appendSeekerQuery(builder, query);
        builder.append(",\"result\":{");
        builder.append("\"candidateCount\":").append(result.candidateCount()).append(',');
        builder.append("\"refinedCount\":").append(result.refinedCount()).append(',');
        builder.append("\"occlusionRaysUsed\":").append(result.occlusionRaysUsed()).append(',');
        builder.append("\"contacts\":");
        appendSeekerContacts(builder, result.contacts());
        builder.append(",\"worldVersion\":").append(result.worldVersion()).append(',');
        builder.append("\"terrainVersion\":").append(result.terrainVersion()).append(',');
        builder.append("\"dynamicVersion\":").append(result.dynamicVersion());
        builder.append("}}");
        record(builder.toString());
    }

    public static void recordSeekerSearchError(String worldId, SeekerQuery query, RuntimeException error, double durationMs) {
        StringBuilder builder = new StringBuilder(1024);
        appendPrefix(builder, "seekerSearch", worldId, durationMs);
        builder.append(",\"ok\":false,");
        builder.append("\"error\":\"").append(json(error.getClass().getSimpleName())).append("\",");
        builder.append("\"message\":\"").append(json(error.getMessage() == null ? "" : error.getMessage())).append("\",");
        builder.append("\"query\":");
        appendSeekerQuery(builder, query);
        builder.append('}');
        record(builder.toString());
    }

    public static String drainEventsJson() {
        synchronized (LOCK) {
            StringBuilder builder = new StringBuilder(Math.max(2, EVENTS.size() * 512));
            builder.append('[');
            boolean first = true;
            while (!EVENTS.isEmpty()) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                builder.append(EVENTS.removeFirst());
            }
            builder.append(']');
            return builder.toString();
        }
    }

    private static void appendPrefix(StringBuilder builder, String kind, String worldId, double durationMs) {
        builder.append('{');
        builder.append("\"sequence\":").append(SEQUENCE.incrementAndGet()).append(',');
        builder.append("\"epochMillis\":").append(System.currentTimeMillis()).append(',');
        builder.append("\"kind\":\"").append(kind).append("\",");
        builder.append("\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"durationMs\":").append(jsonNumber(durationMs));
    }

    private static void appendQuery(StringBuilder builder, IrSeekerFrameQuery query) {
        builder.append('{');
        builder.append("\"seekerId\":\"").append(json(query.seekerId())).append("\",");
        builder.append("\"origin\":");
        appendVec(builder, query.origin());
        builder.append(",\"forward\":");
        appendVec(builder, query.forward());
        builder.append(",\"up\":");
        appendVec(builder, query.up());
        builder.append(",\"halfAngleRadians\":").append(jsonNumber(query.halfAngleRadians()));
        builder.append(",\"fovDegrees\":").append(jsonNumber(Math.toDegrees(query.halfAngleRadians() * 2.0)));
        builder.append(",\"maxRange\":").append(jsonNumber(query.maxRange()));
        builder.append(",\"width\":").append(query.width());
        builder.append(",\"height\":").append(query.height());
        builder.append(",\"maxTargets\":").append(query.maxTargets());
        builder.append(",\"maxSamplesPerTarget\":").append(query.maxSamplesPerTarget());
        builder.append(",\"maxOcclusionRays\":").append(query.maxOcclusionRays());
        builder.append(",\"sourceEntityId\":");
        if (query.sourceEntityId() == null) {
            builder.append("null");
        } else {
            builder.append('"').append(json(query.sourceEntityId())).append('"');
        }
        builder.append(",\"opaqueThreshold\":").append(jsonNumber(query.opaqueThreshold()));
        builder.append('}');
    }

    private static void appendSeekerQuery(StringBuilder builder, SeekerQuery query) {
        builder.append('{');
        appendCommonSignalQuery(builder, query.seekerId(), query.origin(), query.forward(), query.up(),
                query.halfAngleRadians(), query.maxRange(), query.sourceEntityId(), query.opaqueThreshold());
        builder.append(",\"mode\":\"").append(query.mode().name()).append("\",");
        builder.append("\"lockedTargetId\":");
        if (query.lockedTargetId() == null) {
            builder.append("null");
        } else {
            builder.append('"').append(json(query.lockedTargetId())).append('"');
        }
        builder.append(",\"budget\":");
        appendBudget(builder, query.effectiveBudget());
        builder.append('}');
    }

    private static void appendCommonSignalQuery(
            StringBuilder builder,
            String seekerId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            double halfAngleRadians,
            double maxRange,
            String sourceEntityId,
            double opaqueThreshold
    ) {
        builder.append("\"seekerId\":\"").append(json(seekerId)).append("\",");
        builder.append("\"origin\":");
        appendVec(builder, origin);
        builder.append(",\"forward\":");
        appendVec(builder, forward);
        builder.append(",\"up\":");
        appendVec(builder, up);
        builder.append("\"halfAngleRadians\":").append(jsonNumber(halfAngleRadians));
        builder.append(",\"fovDegrees\":").append(jsonNumber(Math.toDegrees(halfAngleRadians * 2.0)));
        builder.append(",\"maxRange\":").append(jsonNumber(maxRange));
        builder.append(",\"sourceEntityId\":");
        if (sourceEntityId == null) {
            builder.append("null");
        } else {
            builder.append('"').append(json(sourceEntityId)).append('"');
        }
        builder.append(",\"opaqueThreshold\":").append(jsonNumber(opaqueThreshold));
    }

    private static void appendBudget(StringBuilder builder, SeekerBudget budget) {
        builder.append('{');
        builder.append("\"maxCandidates\":").append(budget.maxCandidates()).append(',');
        builder.append("\"maxRefinedTargets\":").append(budget.maxRefinedTargets()).append(',');
        builder.append("\"maxPatchRays\":").append(budget.maxPatchRays()).append(',');
        builder.append("\"maxRepresentativeRays\":").append(budget.maxRepresentativeRays()).append(',');
        builder.append("\"cacheTtlTicks\":").append(budget.cacheTtlTicks());
        builder.append('}');
    }

    private static void appendResult(StringBuilder builder, IrSeekerFrameResult result) {
        builder.append('{');
        builder.append("\"seekerId\":\"").append(json(result.seekerId())).append("\",");
        builder.append("\"width\":").append(result.width()).append(',');
        builder.append("\"height\":").append(result.height()).append(',');
        builder.append("\"totalRadiance\":").append(jsonNumber(result.totalRadiance())).append(',');
        builder.append("\"peakRadiance\":").append(jsonNumber(result.peakRadiance())).append(',');
        builder.append("\"targetsConsidered\":").append(result.targetsConsidered()).append(',');
        builder.append("\"samplesProjected\":").append(result.samplesProjected()).append(',');
        builder.append("\"occlusionRaysUsed\":").append(result.occlusionRaysUsed()).append(',');
        builder.append("\"diagnostics\":");
        appendDiagnostics(builder, result.diagnostics());
        builder.append(",\"worldVersion\":").append(result.worldVersion()).append(',');
        builder.append("\"terrainVersion\":").append(result.terrainVersion()).append(',');
        builder.append("\"dynamicVersion\":").append(result.dynamicVersion()).append(',');
        builder.append("\"radiance\":");
        appendFloatArray(builder, result.radiance());
        builder.append('}');
    }

    private static void appendDiagnostics(StringBuilder builder, IrSeekerFrameDiagnostics diagnostics) {
        builder.append('{');
        builder.append("\"targetCandidates\":").append(diagnostics.targetCandidates()).append(',');
        builder.append("\"targetRejectedSource\":").append(diagnostics.targetRejectedSource()).append(',');
        builder.append("\"targetRejectedView\":").append(diagnostics.targetRejectedView()).append(',');
        builder.append("\"targetAccepted\":").append(diagnostics.targetAccepted()).append(',');
        builder.append("\"physicalTargets\":").append(diagnostics.physicalTargets()).append(',');
        builder.append("\"physicalPositiveTexels\":").append(diagnostics.physicalPositiveTexels()).append(',');
        builder.append("\"physicalSampleBuckets\":").append(diagnostics.physicalSampleBuckets()).append(',');
        builder.append("\"physicalRejectedFacing\":").append(diagnostics.physicalRejectedFacing()).append(',');
        builder.append("\"physicalRejectedProjection\":").append(diagnostics.physicalRejectedProjection()).append(',');
        builder.append("\"physicalRejectedOcclusion\":").append(diagnostics.physicalRejectedOcclusion()).append(',');
        builder.append("\"targetMaintenanceRays\":").append(diagnostics.targetMaintenanceRays()).append(',');
        builder.append("\"targetMaintenanceHits\":").append(diagnostics.targetMaintenanceHits());
        builder.append('}');
    }

    private static void appendSeekerContacts(StringBuilder builder, List<SeekerContact> contacts) {
        builder.append('[');
        for (int i = 0; i < contacts.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            SeekerContact contact = contacts.get(i);
            builder.append('{');
            builder.append("\"targetId\":\"").append(json(contact.targetId())).append("\",");
            builder.append("\"signalType\":\"").append(contact.signalType().name()).append("\",");
            builder.append("\"distance\":").append(jsonNumber(contact.distance())).append(',');
            builder.append("\"angleErrorRadians\":").append(jsonNumber(contact.angleErrorRadians())).append(',');
            builder.append("\"signedAzimuthRadians\":").append(jsonNumberOrNull(contact.signedAzimuthRadians())).append(',');
            builder.append("\"signedElevationRadians\":").append(jsonNumberOrNull(contact.signedElevationRadians())).append(',');
            builder.append("\"lineOfSight\":");
            if (contact.lineOfSight() != null) {
                builder.append('[')
                        .append(jsonNumber(contact.lineOfSight().x())).append(',')
                        .append(jsonNumber(contact.lineOfSight().y())).append(',')
                        .append(jsonNumber(contact.lineOfSight().z())).append(']');
            } else {
                builder.append("null");
            }
            builder.append(',');
            builder.append("\"rawThermalSignal\":").append(jsonNumber(contact.rawThermalSignal())).append(',');
            builder.append("\"estimatedVisibleThermalSignal\":").append(jsonNumber(contact.estimatedVisibleThermalSignal())).append(',');
            builder.append("\"refinedVisibleThermalSignal\":").append(jsonNumber(contact.refinedVisibleThermalSignal())).append(',');
            builder.append("\"receivedThermalSignal\":").append(jsonNumber(contact.receivedThermalSignal())).append(',');
            builder.append("\"score\":").append(jsonNumber(contact.score())).append(',');
            builder.append("\"confidence\":").append(jsonNumber(contact.confidence())).append(',');
            builder.append("\"ageTicks\":").append(contact.ageTicks()).append(',');
            builder.append("\"occlusionRaysUsed\":").append(contact.occlusionRaysUsed());
            builder.append('}');
        }
        builder.append(']');
    }

    private static void appendFloatArray(StringBuilder builder, float[] values) {
        builder.append('[');
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(jsonNumber(values[i]));
        }
        builder.append(']');
    }

    private static void appendVec(StringBuilder builder, Vec3d vector) {
        builder.append('[')
                .append(jsonNumber(vector.x())).append(',')
                .append(jsonNumber(vector.y())).append(',')
                .append(jsonNumber(vector.z())).append(']');
    }

    private static void record(String json) {
        synchronized (LOCK) {
            EVENTS.addLast(json);
            while (EVENTS.size() > EVENT_LIMIT) {
                EVENTS.removeFirst();
            }
        }
    }

    public static void recordBatchSuccess(String worldId, List<IrSeekerFrameQuery> queries, List<IrSeekerFrameResult> results, double durationMs) {
        int count = Math.min(queries.size(), results.size());
        for (int i = 0; i < count; i++) {
            recordSuccess(worldId, queries.get(i), results.get(i), durationMs);
        }
    }

    private static String json(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String jsonNumber(double value) {
        return Double.isFinite(value) ? Double.toString(value) : "0.0";
    }

    private static String jsonNumberOrNull(double value) {
        return Double.isFinite(value) ? Double.toString(value) : "null";
    }
}

