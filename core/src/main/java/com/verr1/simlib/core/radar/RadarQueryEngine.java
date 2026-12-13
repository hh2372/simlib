package com.verr1.simlib.core.radar;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.OcclusionHit;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationHit;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.sensor.RayBudget;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMeasurementQuality;
import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

public final class RadarQueryEngine {
    private static final double EPSILON = 1.0e-9;
    private static final double LOG_TWO = Math.log(2.0);
    private static final double SPEED_OF_LIGHT = 299_792_458.0;
    private static final int MAX_REFLECTION_PATHS_PER_TARGET = 4;
    private static final int SUB_BEAMS = 4;
    private static final Comparator<Candidate> CANDIDATE_ORDER =
            Comparator.comparingDouble(Candidate::coarseScore).reversed()
                    .thenComparing(candidate -> candidate.target().entity().entityId());
    private static final Comparator<Candidate> WORST_CANDIDATE_FIRST =
            CANDIDATE_ORDER.reversed();

    private RadarQueryEngine() {
    }

    /** Diagnostic per-candidate trace, enabled with env SIMLIB_SEEKER_TRACE=1. */
    private static final boolean ENGINE_TRACE = "1".equals(System.getenv("SIMLIB_SEEKER_TRACE"));

    public static RadarQueryResult query(
            RadarQuery query,
            RadarTargetIndex targetIndex,
            GeometryPropagationService sharedPropagation,
            long radarVersion,
            RadarVisibilityCache visibilityCache,
            boolean progressiveCache
    ) {
        GeometryPropagationService propagation = sharedPropagation.queryScope();
        Vec3d forward = normalizeOrDefault(query.forward(), new Vec3d(0.0, 0.0, 1.0));
        List<RadarTargetIndex.Target> indexedCandidates = targetIndex.candidates(query.origin(), query.maxRange());
        PriorityQueue<Candidate> selected = new PriorityQueue<>(
                query.maxTargets(), WORST_CANDIDATE_FIRST
        );
        for (RadarTargetIndex.Target target : indexedCandidates) {
            if (sameId(target.entity().entityId(), query.sourceEntityId())) {
                continue;
            }
            Vec3d offset = subtract(target.center(), query.origin());
            double distance = length(offset);
            if (distance <= EPSILON || distance - target.boundingRadius() > query.maxRange()) {
                continue;
            }
            Vec3d direction = scale(offset, 1.0 / distance);
            double angularRadius = Math.asin(Math.min(1.0, target.boundingRadius() / distance));
            double cosAngle = dot(direction, forward);
            if (ENGINE_TRACE) {
                System.out.println(String.format(java.util.Locale.ROOT,
                        "[engine-trace] %s cand %s dist=%.1f angDeg=%.3f limitDeg=%.3f boundR=%.1f center=(%.1f,%.1f,%.1f) %s",
                        query.radarId(), target.entity().entityId(), distance,
                        Math.toDegrees(Math.acos(clamp(cosAngle, -1.0, 1.0))),
                        Math.toDegrees(query.halfAngleRadians() + angularRadius),
                        target.boundingRadius(),
                        target.center().x(), target.center().y(), target.center().z(),
                        cosAngle < Math.cos(query.halfAngleRadians() + angularRadius) ? "REJECT" : "accept"));
            }
            if (cosAngle < Math.cos(query.halfAngleRadians() + angularRadius)) {
                continue;
            }
            double coarseScore = target.signature().totalCrossSection()
                    / Math.max(1.0, square(square(distance)));
            Candidate candidate = new Candidate(target, distance, direction, coarseScore);
            if (selected.size() < query.maxTargets()) {
                selected.add(candidate);
            } else if (CANDIDATE_ORDER.compare(candidate, selected.peek()) < 0) {
                selected.poll();
                selected.add(candidate);
            }
        }
        List<Candidate> candidates = new ArrayList<>(selected);
        candidates.sort(CANDIDATE_ORDER);

        RadarBudgets budgets = RadarBudgets.forQuery(query);
        // Moving physical entities cannot reuse visibility across frames because their
        // effective pose changes without a dynamic-version bump. Keep one local cache so
        // the returned-ray refinement can still reuse the first pass within this query.
        RadarVisibilityCache activeCache = progressiveCache && !propagation.pagedTerrain()
                ? visibilityCache
                : new RadarVisibilityCache();
        double baseNoise = receiverNoise(query, propagation.sensorNoiseSeed());
        QueryPass pass = evaluateCandidates(
                query, forward, candidates, propagation,
                budgets.primary(), budgets.reflection(), activeCache, baseNoise
        );
        // The beam range profile runs first so it always keeps its (small) share of the
        // clutter budget; clutter sampling then uses whatever rays remain.
        List<RadarQueryResult.BeamRangeSample> rangeProfile = beamRangeProfile(
                query, propagation, budgets.clutter()
        );
        List<RadarDetection> clutters = clutterDetections(
                query, propagation, budgets.clutter(), baseNoise, candidates
        );

        // Secondary phases reserve 16+16 shares. Any rays they do not need are immediately
        // returned to adaptive visibility for this same scan.
        RayBudget returnedBudget = new RayBudget(budgets.secondaryRemaining());
        if (returnedBudget.limit() > 0 && !candidates.isEmpty()) {
            QueryPass refinement = evaluateCandidates(
                    query, forward, candidates, propagation,
                    returnedBudget, new RayBudget(0), activeCache, baseNoise
            );
            pass = mergePasses(pass, refinement);
        }
        List<RadarEcho> echoes = applyJamming(
                query, applyClutterMask(pass.echoes(), clutters, query), targetIndex.jammers()
        );
        List<RadarDetection> detections = processedDetections(
                query, baseNoise, clutters, echoes, targetIndex.jammers()
        );
        double denominator = Math.max(1, candidates.size());
        double coverage = candidates.isEmpty() ? 1.0 : pass.sampledCoverage() / denominator;
        double confidence = candidates.isEmpty() ? 1.0 : pass.sampledConfidence() / denominator;
        boolean budgetExhausted = pass.budgetExhausted()
                || pass.targetsEvaluated() < candidates.size();
        int totalRaysUsed = budgets.totalUsed() + returnedBudget.used();
        return new RadarQueryResult(
                query.radarId(),
                echoes,
                indexedCandidates.size(),
                pass.targetsEvaluated(),
                totalRaysUsed,
                pass.cacheHits(),
                propagation.worldVersion(),
                propagation.terrainVersion(),
                propagation.dynamicVersion(),
                radarVersion,
                detections,
                new SensorMeasurementQuality(
                        budgetExhausted, coverage, confidence,
                        totalRaysUsed, query.maxOcclusionRays(), propagation.terrainComplete()
                ),
                rangeProfile
        );
    }

    private static QueryPass evaluateCandidates(
            RadarQuery query,
            Vec3d forward,
            List<Candidate> candidates,
            GeometryPropagationService propagation,
            RayBudget primaryBudget,
            RayBudget reflectionBudget,
            RadarVisibilityCache visibilityCache,
            double noisePower
    ) {
        // The coarse floor runs before the fine pass so every candidate receives at least
        // one representative ray. Without it, a tight budget spent on nearer, brighter
        // targets would starve distant candidates and make them disappear from the scan.
        Map<String, RadarEcho> echoesByTarget = new LinkedHashMap<>();
        boolean budgetExhausted = false;
        int cacheHits = 0;
        for (Candidate candidate : candidates) {
            CoarseResult coarse = coarseVisibility(
                    query, forward, candidate, propagation, primaryBudget, visibilityCache
            );
            budgetExhausted |= coarse.budgetExhausted();
            cacheHits += coarse.cacheHits();
            if (ENGINE_TRACE) {
                System.out.println(String.format(java.util.Locale.ROOT,
                        "[engine-trace] %s coarse %s echo=%s snr=%.2f minSnr=%.2f",
                        query.radarId(), candidate.target().entity().entityId(),
                        coarse.echo() != null, coarse.echo() == null ? Double.NaN : coarse.echo().snr(),
                        query.minimumSnr()));
            }
            if (coarse.echo() != null && coarse.echo().snr() >= query.minimumSnr()) {
                echoesByTarget.put(coarse.echo().targetId(), coarse.echo());
            }
        }
        double sampledCoverage = 0.0;
        double sampledConfidence = 0.0;
        for (Candidate candidate : candidates) {
            if (primaryBudget.remaining() <= 0) {
                budgetExhausted = true;
                break;
            }
            Evaluation evaluation = evaluate(
                    query, forward, candidate, propagation,
                    primaryBudget, reflectionBudget,
                    visibilityCache, true, noisePower
            );
            cacheHits += evaluation.cacheHits();
            sampledCoverage += evaluation.coverage();
            sampledConfidence += evaluation.confidence();
            budgetExhausted |= evaluation.budgetExhausted();
            if (ENGINE_TRACE) {
                System.out.println(String.format(java.util.Locale.ROOT,
                        "[engine-trace] %s fine %s echo=%s snr=%.2f cov=%.2f conf=%.2f budgetEx=%s",
                        query.radarId(), candidate.target().entity().entityId(),
                        evaluation.echo() != null,
                        evaluation.echo() == null ? Double.NaN : evaluation.echo().snr(),
                        evaluation.coverage(), evaluation.confidence(), evaluation.budgetExhausted()));
            }
            if (evaluation.echo() != null && evaluation.echo().snr() >= query.minimumSnr()) {
                echoesByTarget.put(evaluation.echo().targetId(), evaluation.echo());
            }
        }
        List<RadarEcho> sorted = new ArrayList<>(echoesByTarget.values());
        sorted.sort(Comparator.comparingDouble(RadarEcho::receivedPower).reversed()
                .thenComparing(RadarEcho::targetId));
        return new QueryPass(
                List.copyOf(sorted), candidates.size(), cacheHits,
                sampledCoverage, sampledConfidence, budgetExhausted
        );
    }

    /**
     * One representative ray from the radar origin to the candidate center. The result is
     * cached per (radar, target, quantized origin, scene version) so a steady scan pays the
     * floor ray once and then reuses the coarse contact for free. The coarse echo carries a
     * deliberately low confidence (0.35) and is replaced by the fine pass whenever budget
     * allows, so it never masquerades as a precise measurement.
     */
    private static CoarseResult coarseVisibility(
            RadarQuery query,
            Vec3d forward,
            Candidate candidate,
            GeometryPropagationService propagation,
            RayBudget budget,
            RadarVisibilityCache visibilityCache
    ) {
        RadarTargetIndex.Target target = candidate.target();
        PhysicalCubeEntity entity = target.entity();
        RadarVisibilityCache.CoarseKey key = new RadarVisibilityCache.CoarseKey(
                query.radarId(), entity.entityId(),
                RadarVisibilityCache.quantizedOrigin(query.origin()),
                query.sourceEntityId(),
                propagation.terrainVersion(), propagation.dynamicVersion()
        );
        RadarVisibilityCache.CoarseEntry entry = visibilityCache.coarseEntry(key);
        synchronized (entry) {
            if (!entry.complete()) {
                if (!budget.tryAcquire()) {
                    return new CoarseResult(null, 0, true);
                }
                PropagationFilter filter = PropagationFilter.ignoring(
                        query.sourceEntityId(), entity.entityId(), query.opaqueThreshold()
                );
                OcclusionHit hit = propagation.traceFirstOcclusion(new PropagationRay(
                        "radar-coarse:" + query.radarId() + ":" + entity.entityId(),
                        query.origin(),
                        add(query.origin(), scale(candidate.direction(), candidate.distance())),
                        filter
                ));
                if (ENGINE_TRACE && hit.blocked()) {
                    System.out.println(String.format(java.util.Locale.ROOT,
                            "[engine-trace] %s coarse %s BLOCKED by %s:%s at %s",
                            query.radarId(), entity.entityId(),
                            hit.occluderType(), hit.occluderId(), hit.hitDistance()));
                }
                entry.update(!hit.blocked());
            }
            if (!entry.visible()) {
                return new CoarseResult(null, 1, false);
            }
            return new CoarseResult(coarseEcho(query, forward, candidate), 1, false);
        }
    }

    private static RadarEcho coarseEcho(
            RadarQuery query,
            Vec3d forward,
            Candidate candidate
    ) {
        RadarTargetIndex.Target target = candidate.target();
        PhysicalCubeEntity entity = target.entity();
        Vec3d direction = candidate.direction();
        double physicalDistance = candidate.distance();
        Vec3d relativeVelocity = subtract(entity.transform().linearVelocity(), query.platformVelocity());
        double radialVelocity = -dot(relativeVelocity, direction);
        double doppler = 2.0 * radialVelocity / query.wavelength();
        Vec3d viewUp = normalizeOrDefault(query.up(), new Vec3d(0.0, 1.0, 0.0));
        Vec3d right = normalizeOrDefault(cross(viewUp, forward), new Vec3d(1.0, 0.0, 0.0));
        Vec3d orthogonalUp = normalizeOrDefault(cross(forward, right), viewUp);
        ReferenceProjection reference = referenceProjection(
                query, target.center(),
                referenceBasis(query, forward, right, orthogonalUp)
        );
        double totalRcs = target.signature().totalCrossSection();
        double power = RadarPowerModel.monostaticReceivedPower(
                query, totalRcs, 1.0, physicalDistance
        );
        double noisePower = query.receiverNoisePower() * query.sensorProfile().receiverNoiseMultiplier();
        double snr = power / Math.max(1.0e-30, noisePower);
        double measuredRange = query.waveform() == RadarWaveform.FMCW
                ? reference.rangeMeters() : Double.NaN;
        return new RadarEcho(
                entity.entityId(), reference.rangeMeters(), measuredRange,
                reference.angleRadians(),
                radialVelocity, doppler, totalRcs, 1.0,
                power, snr, 2.0 * physicalDistance / SPEED_OF_LIGHT, 0.35, 1,
                0.0, Double.NaN, 1,
                target.decoySource() != null, false,
                reference.azimuthRadians(), reference.elevationRadians(),
                List.of(), target.attributes()
        );
    }

    /**
     * Returned secondary rays refine the first visibility pass; they must not replace it.
     * A small returned budget may revisit only part of a moving target set, so replacing the
     * pass made all earlier ship echoes disappear from that scan.
     */
    private static QueryPass mergePasses(QueryPass first, QueryPass refinement) {
        Map<String, RadarEcho> echoes = new LinkedHashMap<>();
        for (RadarEcho echo : first.echoes()) {
            echoes.put(echo.targetId(), echo);
        }
        for (RadarEcho echo : refinement.echoes()) {
            echoes.put(echo.targetId(), echo);
        }
        List<RadarEcho> mergedEchoes = new ArrayList<>(echoes.values());
        mergedEchoes.sort(Comparator.comparingDouble(RadarEcho::receivedPower).reversed()
                .thenComparing(RadarEcho::targetId));
        return new QueryPass(
                List.copyOf(mergedEchoes),
                Math.max(first.targetsEvaluated(), refinement.targetsEvaluated()),
                first.cacheHits() + refinement.cacheHits(),
                Math.max(first.sampledCoverage(), refinement.sampledCoverage()),
                Math.max(first.sampledConfidence(), refinement.sampledConfidence()),
                first.budgetExhausted() && refinement.budgetExhausted()
        );
    }

    /**
     * Medium-fidelity display rule standing in for real radar signal processing:
     * a target whose direct return does not beat the clutter power in its own range
     * cell is marked masked, and scope consumers show nothing for it. No CFAR, no
     * integration, no Doppler exemption - one deterministic power comparison.
     */
    private static List<RadarEcho> applyClutterMask(
            List<RadarEcho> echoes,
            List<RadarDetection> clutters,
            RadarQuery query
    ) {
        if (echoes.isEmpty() || clutters.isEmpty()) {
            return echoes;
        }
        List<RadarEcho> result = new ArrayList<>(echoes.size());
        boolean changed = false;
        double dopplerNotch = query.sensorProfile().dopplerNotchMetersPerSecond();
        for (RadarEcho echo : echoes) {
            // MTI-style exemption: a target whose radial velocity clears the Doppler notch is
            // not masked by stationary terrain clutter in its own range cell. Without this a
            // fast moving target would be blanked by ground returns it could otherwise filter.
            if (Math.abs(echo.radialVelocity()) > dopplerNotch) {
                result.add(echo.extentCells().stream().anyMatch(RadarEcho.ExtentCell::clutterMasked)
                        ? echo.withExtentCells(
                                echo.extentCells().stream()
                                        .map(cell -> cell.withClutterMasked(false))
                                        .toList(),
                                false
                        )
                        : echo);
                continue;
            }
            if (echo.extentCells().isEmpty()) {
                boolean masked = maskedByClutter(echo, clutters, query);
                result.add(masked ? echo.withClutterMasked(true) : echo);
                changed |= masked;
                continue;
            }
            List<RadarEcho.ExtentCell> cells = new ArrayList<>(echo.extentCells().size());
            int maskedCells = 0;
            for (RadarEcho.ExtentCell cell : echo.extentCells()) {
                double competition = clutterCompetitionAt(
                        query, clutters, rangeBin(query, cell.rangeMeters()),
                        cell.azimuthRadians()
                );
                boolean masked = competition > 0.0 && competition >= cell.directPower();
                cells.add(cell.withClutterMasked(masked));
                if (masked) {
                    maskedCells++;
                }
            }
            boolean wholeTargetMasked = maskedCells >= cells.size();
            result.add(echo.withExtentCells(List.copyOf(cells), wholeTargetMasked));
            changed |= maskedCells > 0 || echo.clutterMasked() != wholeTargetMasked;
        }
        return changed ? List.copyOf(result) : echoes;
    }

    /**
     * Clutter competition for one resolved target cell: the sum of clutter detections leaking
     * into the cell's range bin and angular neighborhood. A zero result means the cell is
     * clear of clutter and can never be masked.
     */
    private static double clutterCompetitionAt(
            RadarQuery query,
            List<RadarDetection> clutters,
            int rangeBin,
            double azimuthRadians
    ) {
        double clutterPower = 0.0;
        for (RadarDetection clutter : clutters) {
            int binDelta = clutter.rangeBin() < 0 || rangeBin < 0
                    ? 0
                    : Math.abs(clutter.rangeBin() - rangeBin);
            double rangeLeak = binDelta == 0 ? 1.0 : binDelta == 1 ? 0.25 : 0.0;
            double angularLeak = clutterAngularLeak(
                    query, azimuthRadians, clutter.signedAzimuthRadians()
            );
            if (rangeLeak > 0.0 && angularLeak > 0.0) {
                clutterPower += clutter.receivedPower() * rangeLeak * angularLeak;
            }
        }
        return clutterPower;
    }

    /**
     * Extended-target clutter test. A ship return is built from several resolved cells
     * (hull, superstructure, masts), each at its own range/azimuth. Clutter only blanks the
     * target when it beats every one of those cells in that cell's own neighborhood; a large
     * hull spanning several range cells therefore survives a single clutter blob that would
     * hide a point target, instead of the whole ship vanishing behind one horizontal line.
     */
    private static boolean maskedByClutter(
            RadarEcho echo,
            List<RadarDetection> clutters,
            RadarQuery query
    ) {
        List<RadarEcho.ExtentCell> cells = echo.extentCells();
        if (cells.isEmpty()) {
            double competition = clutterCompetitionAt(
                    query, clutters, rangeBin(query, echo.geometricRange()),
                    echo.signedAzimuthRadians()
            );
            return competition > 0.0 && competition >= echo.directPower();
        }
        int losingCells = 0;
        for (RadarEcho.ExtentCell cell : cells) {
            double competition = clutterCompetitionAt(
                    query, clutters, rangeBin(query, cell.rangeMeters()),
                    cell.azimuthRadians()
            );
            if (competition > 0.0 && competition >= cell.power()) {
                losingCells++;
            }
        }
        return losingCells >= cells.size();
    }

    private static List<RadarDetection> processedDetections(
            RadarQuery query,
            double baseNoise,
            List<RadarDetection> clutters,
            List<RadarEcho> echoes,
            List<RadarJammerSource> jammers
    ) {
        RadarSensorProfile profile = query.sensorProfile();
        if (!profile.rangeDopplerProcessing()) {
            return List.of();
        }
        List<RadarDetection> detections = new ArrayList<>(echoes.size() * 2 + clutters.size());
        for (RadarDetection clutter : clutters) {
            if (clutter.snr() >= profile.detectionSnr()) {
                detections.add(clutter);
            }
        }
        for (RadarEcho echo : echoes) {
            JammerEffect jammer = selectJammer(query, echo, jammers);
            double noiseFloor = baseNoise + jammer.jammingPower();
            boolean insideNotch = !clutters.isEmpty()
                    && Math.abs(echo.radialVelocity()) <= profile.dopplerNotchMetersPerSecond();
            double notch = insideNotch ? profile.notchAttenuation() : 1.0;
            int echoRangeBin = rangeBin(query, echo.geometricRange());
            double threshold = Math.max(
                    Math.max(query.minimumSnr(), profile.detectionSnr()),
                    cfarThreshold(
                            query, clutters, echoRangeBin,
                            echo.signedAzimuthRadians(), noiseFloor
                    )
            );
            if (!echo.extentCells().isEmpty()) {
                ResolvedCellAccumulator directCells = new ResolvedCellAccumulator();
                Map<Integer, ResolvedCellAccumulator> reflectedByBin = new LinkedHashMap<>();
                for (RadarEcho.ExtentCell cell : echo.extentCells()) {
                    int directRangeBin = rangeBin(query, cell.rangeMeters());
                    double directNoise = noiseFloor + clutterNoisePower(
                            query, clutters, directRangeBin,
                            cell.azimuthRadians(), insideNotch
                    );
                    if (!cell.clutterMasked() && cell.directPower() > 0.0) {
                        directCells.add(
                                directRangeBin, cell.rangeMeters(),
                                cell.azimuthRadians(), cell.elevationRadians(),
                                cell.directPower() * notch, directNoise
                        );
                    }
                    if (cell.reflectedPower() > 0.0
                            && Double.isFinite(cell.reflectedRangeMeters())) {
                        int reflectedRangeBin = rangeBin(query, cell.reflectedRangeMeters());
                        if (reflectedRangeBin != directRangeBin) {
                            double reflectedNoise = noiseFloor + clutterNoisePower(
                                    query, clutters, reflectedRangeBin,
                                    cell.azimuthRadians(), insideNotch
                            );
                            reflectedByBin.computeIfAbsent(
                                            reflectedRangeBin,
                                            ignored -> new ResolvedCellAccumulator()
                                    )
                                    .add(
                                            reflectedRangeBin, cell.reflectedRangeMeters(),
                                            cell.azimuthRadians(), cell.elevationRadians(),
                                            cell.reflectedPower() * notch, reflectedNoise
                                    );
                        } else if (!cell.clutterMasked()) {
                            directCells.add(
                                    directRangeBin, cell.rangeMeters(),
                                    cell.azimuthRadians(), cell.elevationRadians(),
                                    cell.reflectedPower() * notch, directNoise
                            );
                        }
                    }
                }
                if (!directCells.isEmpty() && directCells.snr() >= threshold) {
                    detections.add(targetDetection(
                            query, echo.targetId(),
                            echo.decoy() ? RadarDetectionKind.DECOY : RadarDetectionKind.DIRECT,
                            directCells.rangeBin(), directCells.range(), echo.radialVelocity(),
                            directCells.selectedPower(), directCells.selectedNoise(),
                            echo.confidence(), echo.angleErrorRadians(),
                            directCells.azimuth(), directCells.elevation(),
                            echo.attributes(),
                            jammer.jammingPower(), jammer.jammed(),
                            jammer.rangeGatePullMeters(), jammer.velocityGatePullMetersPerSecond()
                    ));
                }
                for (Map.Entry<Integer, ResolvedCellAccumulator> entry : reflectedByBin.entrySet()) {
                    ResolvedCellAccumulator reflected = entry.getValue();
                    if (reflected.snr() >= threshold) {
                        detections.add(targetDetection(
                                query, echo.targetId(), RadarDetectionKind.MULTIPATH,
                                entry.getKey(), reflected.range(), echo.radialVelocity(),
                                reflected.selectedPower(), reflected.selectedNoise(),
                                echo.confidence() * 0.85, echo.angleErrorRadians(),
                                reflected.azimuth(), reflected.elevation(),
                                echo.attributes(),
                                jammer.jammingPower(), jammer.jammed(),
                                jammer.rangeGatePullMeters(), jammer.velocityGatePullMetersPerSecond()
                        ));
                    }
                }
                continue;
            }

            int directRangeBin = rangeBin(query, echo.geometricRange());
            double effectiveNoise = noiseFloor + clutterNoisePower(
                    query, clutters, directRangeBin,
                    echo.signedAzimuthRadians(), insideNotch
            );
            int reflectedRangeBin = echo.reflectedPower() > 0.0
                    ? rangeBin(query, echo.reflectedRange())
                    : Integer.MIN_VALUE;
            boolean sameCell = reflectedRangeBin == directRangeBin;
            double directPower = (echo.directPower() + (sameCell ? echo.reflectedPower() : 0.0)) * notch;
            RadarDetection direct = targetDetection(
                    query, echo.targetId(),
                    echo.decoy() ? RadarDetectionKind.DECOY : RadarDetectionKind.DIRECT,
                    directRangeBin, echo.geometricRange(), echo.radialVelocity(),
                    directPower, effectiveNoise, echo.confidence(), echo.angleErrorRadians(),
                    echo.signedAzimuthRadians(), echo.signedElevationRadians(),
                    echo.attributes(),
                    jammer.jammingPower(), jammer.jammed(),
                    jammer.rangeGatePullMeters(), jammer.velocityGatePullMetersPerSecond()
            );
            if (direct.snr() >= threshold) {
                detections.add(direct);
            }
            if (echo.reflectedPower() > 0.0 && !sameCell) {
                RadarDetection multipath = targetDetection(
                        query, echo.targetId(), RadarDetectionKind.MULTIPATH,
                        reflectedRangeBin, echo.reflectedRange(), echo.radialVelocity(),
                        echo.reflectedPower() * notch, effectiveNoise, echo.confidence() * 0.85,
                        echo.angleErrorRadians(), echo.signedAzimuthRadians(), echo.signedElevationRadians(),
                        echo.attributes(),
                        jammer.jammingPower(), jammer.jammed(),
                        jammer.rangeGatePullMeters(), jammer.velocityGatePullMetersPerSecond()
                );
                if (multipath.snr() >= threshold) {
                    detections.add(multipath);
                }
            }
        }
        detections.sort(Comparator.comparingDouble(RadarDetection::receivedPower).reversed()
                .thenComparing(RadarDetection::detectionId));
        return List.copyOf(detections);
    }

    private static List<RadarEcho> applyJamming(
            RadarQuery query,
            List<RadarEcho> echoes,
            List<RadarJammerSource> jammers
    ) {
        if (jammers == null || jammers.isEmpty() || echoes.isEmpty()) {
            return echoes;
        }
        List<RadarEcho> result = new ArrayList<>(echoes.size());
        for (RadarEcho echo : echoes) {
            JammerEffect effect = selectJammer(query, echo, jammers);
            result.add(echo.withJamming(
                    effect.jammingPower(),
                    effect.jammed(),
                    effect.rangeGatePullMeters(),
                    effect.velocityGatePullMetersPerSecond()
            ));
        }
        return List.copyOf(result);
    }

    private static JammerEffect selectJammer(
            RadarQuery query,
            RadarEcho echo,
            List<RadarJammerSource> jammers
    ) {
        if (jammers == null || jammers.isEmpty()) {
            return JammerEffect.NONE;
        }
        RadarJammerSource selected = null;
        double bestDelta = Double.POSITIVE_INFINITY;
        double bestPower = 0.0;
        Vec3d targetDirection = normalizeOrDefault(
                echo.extentCells().isEmpty()
                        ? echoDirection(query, echo)
                        : subtract(
                                scale(
                                        directionFromAngles(
                                                query.forward(),
                                                query.up(),
                                                echo.signedAzimuthRadians(),
                                                echo.signedElevationRadians()
                                        ),
                                        Math.max(1.0, echo.geometricRange())
                                ),
                                new Vec3d(0.0, 0.0, 0.0)
                        ),
                query.forward()
        );
        for (RadarJammerSource jammer : jammers) {
            if (jammer == null || !jammer.active()) {
                continue;
            }
            Vec3d jammerOffset = subtract(jammer.position(), query.origin());
            double jammerRange = length(jammerOffset);
            if (jammerRange <= EPSILON) {
                continue;
            }
            Vec3d jammerDirection = scale(jammerOffset, 1.0 / jammerRange);
            double targetRange = Double.isFinite(echo.geometricRange())
                    ? echo.geometricRange() : jammerRange;
            double rangeDelta = Math.abs(jammerRange - targetRange);
            double angularLimit = Math.max(
                    Math.toRadians(5.0),
                    Math.asin(Math.min(
                            1.0, jammer.jammerRadius() / Math.max(1.0, jammerRange)
                    ))
            );
            if (Math.acos(Math.max(-1.0, Math.min(1.0,
                    dot(targetDirection, jammerDirection)))) > angularLimit) {
                continue;
            }
            if (rangeDelta < bestDelta) {
                bestDelta = rangeDelta;
                bestPower = jammer.effectivePower()
                        / Math.max(1.0, jammerRange * jammerRange)
                        * (1.0 - query.sensorProfile().jammingResistance());
                selected = jammer;
            }
        }
        if (selected == null || !(bestPower > 0.0)) {
            return JammerEffect.NONE;
        }
        return new JammerEffect(
                bestPower,
                true,
                selected.rangeGatePullMetersPerSecond(),
                selected.velocityGatePullMetersPerSecondSquared()
        );
    }

    private static Vec3d echoDirection(RadarQuery query, RadarEcho echo) {
        return normalizeOrDefault(
                directionFromAngles(
                        query.forward(),
                        query.up(),
                        echo.signedAzimuthRadians(),
                        echo.signedElevationRadians()
                ),
                query.forward()
        );
    }

    private static Vec3d directionFromAngles(
            Vec3d forward,
            Vec3d up,
            double azimuthRadians,
            double elevationRadians
    ) {
        Vec3d right = normalizeOrDefault(cross(up, forward), new Vec3d(1.0, 0.0, 0.0));
        Vec3d orthogonalUp = normalizeOrDefault(cross(forward, right), up);
        double cosElevation = Math.cos(elevationRadians);
        return add(
                scale(forward, Math.cos(azimuthRadians) * cosElevation),
                add(
                        scale(right, Math.sin(azimuthRadians) * cosElevation),
                        scale(orthogonalUp, Math.sin(elevationRadians))
                )
        );
    }

    static double cfarThreshold(
            RadarQuery query,
            List<RadarDetection> clutters,
            int rangeBin,
            double azimuthRadians,
            double noiseFloor
    ) {
        RadarSensorProfile profile = query.sensorProfile();
        if (!profile.cfarEnabled() || clutters.isEmpty() || rangeBin < 0) {
            return 0.0;
        }
        double sum = 0.0;
        int count = 0;
        for (RadarDetection clutter : clutters) {
            int clutterBin = clutter.rangeBin();
            if (clutterBin < 0) {
                continue;
            }
            int delta = Math.abs(clutterBin - rangeBin);
            if (delta < profile.cfarGuardCells()
                    || delta > profile.cfarGuardCells() + profile.cfarReferenceCells()) {
                continue;
            }
            sum += clutter.receivedPower() * clutterAngularLeak(
                    query, azimuthRadians, clutter.signedAzimuthRadians()
            );
            count++;
        }
        if (count == 0) {
            return 0.0;
        }
        double averageClutterSnr = (sum / count) / Math.max(1.0e-30, noiseFloor);
        return profile.cfarScaleFactor() * Math.max(1.0, averageClutterSnr);
    }

    private record JammerEffect(
            double jammingPower,
            boolean jammed,
            double rangeGatePullMeters,
            double velocityGatePullMetersPerSecond
    ) {
        private static final JammerEffect NONE =
                new JammerEffect(0.0, false, 0.0, 0.0);
    }

    private static double clutterNoisePower(
            RadarQuery query,
            List<RadarDetection> clutters,
            int rangeBin,
            double azimuthRadians,
            boolean targetInsideNotch
    ) {
        double power = 0.0;
        for (RadarDetection clutter : clutters) {
            int binDelta = clutter.rangeBin() < 0 || rangeBin < 0
                    ? 0
                    : Math.abs(rangeBin - clutter.rangeBin());
            double leak = RadarScattering.clutterLeak(
                    binDelta, targetInsideNotch,
                    query.sensorProfile().notchAttenuation()
            ) * clutterAngularLeak(
                    query, azimuthRadians, clutter.signedAzimuthRadians()
            );
            power += clutter.receivedPower() * leak;
        }
        return power;
    }

    private static double receiverNoise(RadarQuery query, long worldVersion) {
        return query.receiverNoisePower()
                * query.sensorProfile().receiverNoiseMultiplier()
                * deterministicNoiseFactor(query, worldVersion, "receiver");
    }

    private static RadarDetection targetDetection(
            RadarQuery query,
            String sourceId,
            RadarDetectionKind kind,
            int rangeBin,
            double physicalRange,
            double radialVelocity,
            double power,
            double noise,
            double confidence,
            double angleErrorRadians,
            double signedAzimuthRadians,
            double signedElevationRadians
    ) {
        return targetDetection(
                query, sourceId, kind, rangeBin, physicalRange, radialVelocity,
                power, noise, confidence, angleErrorRadians,
                signedAzimuthRadians, signedElevationRadians,
                RadarTargetAttributes.UNKNOWN
        );
    }

    private static RadarDetection targetDetection(
            RadarQuery query,
            String sourceId,
            RadarDetectionKind kind,
            int rangeBin,
            double physicalRange,
            double radialVelocity,
            double power,
            double noise,
            double confidence,
            double angleErrorRadians,
            double signedAzimuthRadians,
            double signedElevationRadians,
            RadarTargetAttributes attributes
    ) {
        return targetDetection(
                query, sourceId, kind, rangeBin, physicalRange, radialVelocity,
                power, noise, confidence, angleErrorRadians,
                signedAzimuthRadians, signedElevationRadians,
                attributes, 0.0, false, 0.0, 0.0
        );
    }

    private static RadarDetection targetDetection(
            RadarQuery query,
            String sourceId,
            RadarDetectionKind kind,
            int rangeBin,
            double physicalRange,
            double radialVelocity,
            double power,
            double noise,
            double confidence,
            double angleErrorRadians,
            double signedAzimuthRadians,
            double signedElevationRadians,
            RadarTargetAttributes attributes,
            double jammingPower,
            boolean jammed,
            double rangeGatePullMeters,
            double velocityGatePullMetersPerSecond
    ) {
        RadarSensorProfile profile = query.sensorProfile();
        double normalizedDoppler = radialVelocity / profile.velocityResolutionMetersPerSecond();
        double nearestBoundary = Math.rint(normalizedDoppler);
        if (Math.abs(normalizedDoppler - nearestBoundary) <= 1.0e-9) {
            normalizedDoppler = nearestBoundary;
        }
        int dopplerBin = (int) Math.floor(normalizedDoppler);
        double measuredRange = quantizedRange(query, rangeBin, physicalRange);
        if (profile.pulseMode() != null && query.waveform() != RadarWaveform.CW) {
            measuredRange = resolveRangeAmbiguity(
                    measuredRange,
                    profile.pulseMode().maxUnambiguousRangeMeters(),
                    physicalRange
            );
            int maxDopplerBins = Math.max(
                    1,
                    (int) Math.floor(
                            profile.pulseMode().maxUnambiguousVelocityMetersPerSecond()
                                    / profile.velocityResolutionMetersPerSecond()
                    )
            );
            dopplerBin = Math.floorMod(dopplerBin, maxDopplerBins);
        }
        measuredRange = Double.isFinite(measuredRange)
                ? Math.max(0.0, measuredRange + rangeGatePullMeters)
                : measuredRange;
        double pulledVelocity = Double.isFinite(radialVelocity)
                ? radialVelocity + velocityGatePullMetersPerSecond
                : radialVelocity;
        String id = query.radarId() + ':' + kind + ':' + rangeBin + ':' + dopplerBin + ':' + sourceId;
        return new RadarDetection(
                id, sourceId, kind, rangeBin, dopplerBin,
                measuredRange, pulledVelocity, power,
                power / Math.max(1.0e-30, noise), confidence,
                Double.isFinite(angleErrorRadians) ? Math.max(0.0, angleErrorRadians) : 0.0,
                signedAzimuthRadians, signedElevationRadians,
                attributes, jammingPower, jammed,
                rangeGatePullMeters, velocityGatePullMetersPerSecond
        );
    }

    /** Resolves the nearest unambiguous range alias to the physical range. */
    static double resolveRangeAmbiguity(
            double measuredRange,
            double unambiguousRange,
            double physicalRange
    ) {
        if (!Double.isFinite(measuredRange) || !Double.isFinite(unambiguousRange)
                || unambiguousRange <= 0.0) {
            return measuredRange;
        }
        double aliasIndex = Math.round((physicalRange - measuredRange) / unambiguousRange);
        return Math.max(0.0, measuredRange + aliasIndex * unambiguousRange);
    }

    /**
     * Samples the current scan beam as azimuth columns and ground-range gates. Every
     * probe represents one illuminated resolution cell and uses the full pulse power;
     * rays are numerical samples of a pulse, not fractions of its transmit power.
     * Candidate-aligned gates are sampled first so a ship competes with terrain clutter
     * in its own beam/range neighborhood, while remaining probes cover the full scan line.
     */
    private static List<RadarDetection> clutterDetections(
            RadarQuery query,
            GeometryPropagationService propagation,
            RayBudget budget,
            double noise,
            List<Candidate> candidates
    ) {
        RadarSensorProfile profile = query.sensorProfile();
        if (profile.clutterRayShare() <= 0 || budget.remaining() <= 0) {
            return List.of();
        }
        Vec3d forward = normalizeOrDefault(query.forward(), new Vec3d(0.0, 0.0, 1.0));
        Vec3d viewUp = normalizeOrDefault(query.up(), new Vec3d(0.0, 1.0, 0.0));
        Vec3d right = normalizeOrDefault(cross(viewUp, forward), new Vec3d(1.0, 0.0, 0.0));
        Vec3d horizontalForward = normalizeOrDefault(
                new Vec3d(forward.x(), 0.0, forward.z()), new Vec3d(0.0, 0.0, 1.0)
        );
        Vec3d horizontalRight = normalizeOrDefault(
                new Vec3d(right.x(), 0.0, right.z()), new Vec3d(1.0, 0.0, 0.0)
        );
        int initialBudget = budget.remaining();
        double azimuthCellWidth = clutterAzimuthCellWidth(query);
        Vec3d orthogonalUp = normalizeOrDefault(cross(forward, right), viewUp);
        Map<String, RadarDetection> byCell = new LinkedHashMap<>();

        // Candidate-aligned gates first so a ship competes with terrain clutter in its own
        // beam/range neighborhood. Kept separate from the beam footprint grid below.
        int candidateProbeLimit = Math.min(
                candidates.size(), Math.max(1, initialBudget / 3)
        );
        for (int index = 0; index < candidateProbeLimit && budget.remaining() > 0; index++) {
            Vec3d center = candidates.get(index).target().center();
            sampleClutterGate(
                    query, propagation, budget, noise, profile,
                    forward, right, orthogonalUp,
                    center.x(), center.z(), azimuthCellWidth, byCell
            );
        }

        // The remaining probes sample only the current beam footprint, split into a few
        // azimuth sub-beams instead of sweeping an independent full-sector scan line.
        int remainingForScanLine = budget.remaining();
        if (remainingForScanLine <= 0) {
            return List.copyOf(byCell.values());
        }
        int beams = Math.min(SUB_BEAMS, remainingForScanLine);
        int baseCellsPerBeam = remainingForScanLine / beams;
        int extraCells = remainingForScanLine % beams;
        for (int beam = 0; beam < beams; beam++) {
            int cellsInBeam = baseCellsPerBeam + (beam < extraCells ? 1 : 0);
            double azimuth = beam == 0
                    ? -query.beamAzHalfWidthRadians() * (SUB_BEAMS - 1.0) / SUB_BEAMS
                    : -query.beamAzHalfWidthRadians()
                    + 2.0 * query.beamAzHalfWidthRadians() * (beam + 0.5) / SUB_BEAMS;
            Vec3d groundDirection = normalizeOrDefault(
                    add(horizontalForward, scale(horizontalRight, Math.tan(azimuth))),
                    horizontalForward
            );
            for (int cell = 0; cell < cellsInBeam && budget.remaining() > 0; cell++) {
                double groundRange = query.maxRange() * (cell + 0.5) / cellsInBeam;
                double x = query.origin().x() + groundDirection.x() * groundRange;
                double z = query.origin().z() + groundDirection.z() * groundRange;
                sampleClutterGate(
                        query, propagation, budget, noise, profile,
                        forward, right, orthogonalUp,
                        x, z, azimuthCellWidth, byCell
                );
            }
        }
        return List.copyOf(byCell.values());
    }

    private static void sampleClutterGate(
            RadarQuery query,
            GeometryPropagationService propagation,
            RayBudget budget,
            double noise,
            RadarSensorProfile profile,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp,
            double groundX,
            double groundZ,
            double azimuthCellWidth,
            Map<String, RadarDetection> byCell
    ) {
        if (!budget.tryAcquire()) {
            return;
        }
        double verticalSpan = Math.max(384.0, Math.min(2_048.0, query.maxRange() * 0.25));
        // Anchor the probe to the terrain column instead of the radar altitude: centering the
        // segment on origin.y leaves it floating above the ground when the radar flies high.
        double probeTop = Math.max(query.origin().y() + verticalSpan, 512.0);
        double probeBottom = Math.min(query.origin().y() - verticalSpan, -512.0);
        PropagationSurfaceHit surface = propagation.traceFirstSurface(new PropagationRay(
                "radar-clutter:" + query.radarId(),
                new Vec3d(groundX, probeTop, groundZ),
                new Vec3d(groundX, probeBottom, groundZ),
                new PropagationFilter(Set.of(), query.opaqueThreshold(), true, false)
        ));
        if (!surface.blocked() || surface.hit().hitPosition() == null || surface.material() == null) {
            return;
        }
        Vec3d verticalPoint = surface.hit().hitPosition();
        Vec3d desiredOffset = subtract(verticalPoint, query.origin());
        double desiredRange = length(desiredOffset);
        if (desiredRange <= EPSILON) {
            return;
        }
        Vec3d desiredDirection = scale(desiredOffset, 1.0 / desiredRange);
        // The vertical probe only locates a candidate terrain column. The actual clutter
        // return must be the first slant-path terrain hit from the radar; otherwise ridges
        // would fail to shadow terrain behind them and create impossible clutter.
        if (!budget.tryAcquire()) {
            return;
        }
        PropagationSurfaceHit slantSurface = propagation.traceFirstSurface(new PropagationRay(
                "radar-clutter-los:" + query.radarId(),
                query.origin(),
                add(verticalPoint, scale(desiredDirection, 2.0)),
                new PropagationFilter(Set.of(), query.opaqueThreshold(), true, true)
        ));
        if (!slantSurface.blocked()
                || slantSurface.hit().occluderType() != OccluderType.TERRAIN
                || slantSurface.hit().hitPosition() == null
                || slantSurface.material() == null) {
            return;
        }
        surface = slantSurface;
        Vec3d offset = subtract(surface.hit().hitPosition(), query.origin());
        double range = length(offset);
        if (range <= EPSILON || range > query.maxRange()) {
            return;
        }
        Vec3d direction = scale(offset, 1.0 / range);
        double cosBeam = dot(direction, forward);
        double beamAngle = Math.acos(clamp(cosBeam, -1.0, 1.0));
        if (cosBeam <= 0.0 || beamAngle > query.halfAngleRadians()) {
            return;
        }
        double beamWeight = beamPattern(direction, forward, right, orthogonalUp, query);
        Vec3d surfaceNormal = surface.surfaceNormal();
        double grazing = surfaceNormal == null
                ? 0.25
                : Math.abs(dot(surfaceNormal, scale(direction, -1.0)));
        double clutterRcs = RadarPowerModel.clutterCrossSection(
                profile, surface.material().radarReflectivity(), range,
                azimuthCellWidth, grazing
        );
        double power = RadarPowerModel.monostaticReceivedPower(
                query, clutterRcs, beamWeight, range
        );
        double ahead = dot(direction, forward);
        double side = dot(direction, right);
        double azimuth = Math.atan2(side, ahead);
        int bin = rangeBin(query, range);
        power *= deterministicNoiseFactor(
                query, propagation.sensorNoiseSeed(),
                "clutter:" + columnCellKey(query, azimuth, bin)
                        + ':' + surface.material().id()
        );
        if (!(power > 0.0) || !Double.isFinite(power)) {
            return;
        }
        double clutterVelocity = SensorMaterialProfile.WATER_ID.equals(surface.material().id())
                ? deterministicSignedUnit(
                        query.radarId(), columnCellKey(query, azimuth, bin),
                        query.noiseEpoch() ^ propagation.sensorNoiseSeed()
                ) * Math.max(0.25, profile.velocityResolutionMetersPerSecond() * 0.75)
                : 0.0;
        RadarDetection detection = targetDetection(
                query,
                surface.hit().occluderId(),
                RadarDetectionKind.CLUTTER,
                bin,
                range,
                clutterVelocity,
                power,
                noise,
                0.65,
                beamAngle,
                azimuth,
                0.0
        );
        String cellKey = columnCellKey(query, azimuth, bin);
        RadarDetection previous = byCell.get(cellKey);
        if (previous != null) {
            double combinedPower = previous.receivedPower() + detection.receivedPower();
            detection = targetDetection(
                    query,
                    previous.sourceId(),
                    RadarDetectionKind.CLUTTER,
                    bin,
                    Math.min(previous.measuredRange(), detection.measuredRange()),
                    0.0,
                    combinedPower,
                    noise,
                    Math.max(previous.confidence(), detection.confidence()),
                    Math.min(previous.angleErrorRadians(), detection.angleErrorRadians()),
                    0.5 * (previous.signedAzimuthRadians() + detection.signedAzimuthRadians()),
                    0.0
            );
        }
        byCell.put(cellKey, detection);
    }

    /**
     * Samples the current beam footprint as sub-beam/elevation rays and turns each first hit
     * into an illuminated range cell. The occluder becomes the echo source, so terrain ridges
     * and hulls produce contiguous returns at their own ranges instead of blanking the scan.
     * Rays come from the clutter budget, at most subBeams × elevationSteps.
     */
    private static List<RadarQueryResult.BeamRangeSample> beamRangeProfile(
            RadarQuery query,
            GeometryPropagationService propagation,
            RayBudget budget
    ) {
        List<RadarQueryResult.BeamRangeSample> samples = new ArrayList<>();
        if (budget.remaining() <= 0) {
            return List.of();
        }
        Vec3d forward = normalizeOrDefault(query.forward(), new Vec3d(0.0, 0.0, 1.0));
        Vec3d viewUp = normalizeOrDefault(query.up(), new Vec3d(0.0, 1.0, 0.0));
        Vec3d right = normalizeOrDefault(cross(viewUp, forward), new Vec3d(1.0, 0.0, 0.0));
        Vec3d orthogonalUp = normalizeOrDefault(cross(forward, right), viewUp);
        double cellWidth = clutterAzimuthCellWidth(query);
        int elevationSteps = 3;
        for (int sub = 0; sub < SUB_BEAMS && budget.remaining() > 0; sub++) {
            double azOffset = -query.beamAzHalfWidthRadians()
                    + 2.0 * query.beamAzHalfWidthRadians() * (sub + 0.5) / SUB_BEAMS;
            for (int step = 0; step < elevationSteps && budget.remaining() > 0; step++) {
                double elOffset = -query.beamElHalfWidthRadians()
                        + 2.0 * query.beamElHalfWidthRadians() * (step + 0.5) / elevationSteps;
                if (!budget.tryAcquire()) {
                    break;
                }
                Vec3d direction = normalizeOrDefault(add(
                        add(scale(forward, Math.cos(elOffset) * Math.cos(azOffset)),
                                scale(right, Math.sin(azOffset) * Math.cos(elOffset))),
                        scale(orthogonalUp, Math.sin(elOffset))
                ), forward);
                PropagationSurfaceHit surface = propagation.traceFirstSurface(new PropagationRay(
                        "radar-profile:" + query.radarId(),
                        query.origin(),
                        add(query.origin(), scale(direction, query.maxRange())),
                        new PropagationFilter(Set.of(), query.opaqueThreshold())
                ));
                if (!surface.blocked() || surface.hit().hitPosition() == null) {
                    continue;
                }
                Vec3d offset = subtract(surface.hit().hitPosition(), query.origin());
                double range = length(offset);
                if (range <= EPSILON || range > query.maxRange()) {
                    continue;
                }
                Vec3d toReturn = scale(offset, 1.0 / range);
                double beamWeight = beamPattern(toReturn, forward, right, orthogonalUp, query);
                double grazing = surface.surfaceNormal() == null
                        ? Math.max(0.15, Math.abs(elOffset))
                        : Math.max(0.15, Math.abs(dot(surface.surfaceNormal(), scale(toReturn, -1.0))));
                SensorMaterialProfile material = surface.material();
                double reflectivity = material == null ? 0.05 : material.radarReflectivity();
                double cellRcs = RadarPowerModel.clutterCrossSection(
                        query.sensorProfile(), reflectivity, range, cellWidth, grazing
                );
                double power = RadarPowerModel.monostaticReceivedPower(
                        query, cellRcs, beamWeight, range
                );
                if (!(power > 0.0) || !Double.isFinite(power)) {
                    continue;
                }
                double ahead = dot(toReturn, forward);
                double side = dot(toReturn, right);
                double vertical = dot(toReturn, orthogonalUp);
                samples.add(new RadarQueryResult.BeamRangeSample(
                        Math.atan2(side, ahead),
                        Math.atan2(vertical, Math.sqrt(ahead * ahead + side * side)),
                        range,
                        rangeBin(query, range),
                        power,
                        surface.hit().occluderType(),
                        surface.hit().occluderId(),
                        grazing
                ));
            }
        }
        return List.copyOf(samples);
    }

    private static String columnCellKey(RadarQuery query, double azimuth, int rangeBin) {
        double width = clutterAzimuthCellWidth(query);
        long column = Math.round(azimuth / Math.max(1.0e-6, width));
        return column + ":" + rangeBin;
    }
    private static double clutterAngularLeak(
            RadarQuery query,
            double targetAzimuth,
            double clutterAzimuth
    ) {
        double width = clutterAzimuthCellWidth(query);
        double delta = Math.abs(targetAzimuth - clutterAzimuth);
        if (delta <= width * 0.5) {
            return 1.0;
        }
        return delta <= width ? 0.25 : 0.0;
    }

    private static double clutterAzimuthCellWidth(RadarQuery query) {
        return RadarScatterCellBuilder.azimuthCellWidth(query);
    }

    private static int rangeBin(RadarQuery query, double range) {
        if (query.waveform() == RadarWaveform.CW) {
            return -1;
        }
        double resolution = query.sensorProfile().rangeResolutionMeters();
        if (!Double.isFinite(resolution) || resolution <= 0.0) {
            return (int) Math.max(0.0, Math.floor(range));
        }
        return (int) Math.max(0.0, Math.floor(range / resolution));
    }

    private static double quantizedRange(RadarQuery query, int rangeBin, double physicalRange) {
        if (rangeBin < 0) {
            return Double.NaN;
        }
        double resolution = query.sensorProfile().rangeResolutionMeters();
        return Double.isFinite(resolution) && resolution > 0.0
                ? (rangeBin + 0.5) * resolution
                : physicalRange;
    }

    private static double deterministicNoiseFactor(RadarQuery query, long worldVersion, String salt) {
        long seed = 0x9e3779b97f4a7c15L;
        seed ^= Integer.toUnsignedLong(query.radarId().hashCode());
        seed = mix64(seed ^ query.noiseEpoch());
        seed = mix64(seed ^ worldVersion);
        seed = mix64(seed ^ Integer.toUnsignedLong(salt.hashCode()));
        double unit = (seed >>> 11) * 0x1.0p-53;
        return 0.75 + 0.5 * unit;
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static double deterministicSignedUnit(String first, String second, long epoch) {
        long seed = (Integer.toUnsignedLong(first.hashCode()) << 32)
                ^ Integer.toUnsignedLong(second.hashCode())
                ^ epoch;
        long mixed = mix64(seed);
        return ((mixed >>> 11) * 0x1.0p-53) * 2.0 - 1.0;
    }

    private static Evaluation evaluate(
            RadarQuery query,
            Vec3d forward,
            Candidate candidate,
            GeometryPropagationService propagation,
            RayBudget primaryBudget,
            RayBudget reflectionBudget,
            RadarVisibilityCache visibilityCache,
            boolean progressiveCache,
            double noisePower
    ) {
        PhysicalCubeEntity entity = candidate.target().entity();
        int startedPrimaryRays = primaryBudget.used();
        int startedReflectionRays = reflectionBudget.used();
        Vec3d viewUp = normalizeOrDefault(query.up(), new Vec3d(0.0, 1.0, 0.0));
        Vec3d right = normalizeOrDefault(cross(viewUp, forward), new Vec3d(1.0, 0.0, 0.0));
        Vec3d orthogonalUp = normalizeOrDefault(cross(forward, right), viewUp);
        List<RadarScatterCellBuilder.Cell> scatterCells = RadarScatterCellBuilder.build(
                query, entity, propagation.materials(), forward, right, orthogonalUp,
                candidate.distance()
        );
        if (ENGINE_TRACE) {
            System.out.println(String.format(java.util.Locale.ROOT,
                    "[engine-trace] %s eval %s cells=%d rawFaces=%d boundR=%.1f dist=%.1f",
                    query.radarId(), entity.entityId(), scatterCells.size(),
                    entity.rawFaces().size(), entity.boundingRadius(), candidate.distance()));
        }
        if (scatterCells.isEmpty()) {
            return new Evaluation(null, 0, 1.0, 1.0, false);
        }

        double totalAspectRcs = scatterCells.stream()
                .mapToDouble(RadarScatterCellBuilder.Cell::aspectCrossSection)
                .sum();
        double effectiveRcs = 0.0;
        double probedRcs = 0.0;
        double weightedSurfaceX = 0.0;
        double weightedSurfaceY = 0.0;
        double weightedSurfaceZ = 0.0;
        int cacheHits = 0;
        boolean budgetExhausted = false;
        List<CellPower> visibleCells = new ArrayList<>(scatterCells.size());

        for (RadarScatterCellBuilder.Cell cell : scatterCells) {
            CellVisibility visibility = cellVisibility(
                    query, entity, cell, propagation, primaryBudget,
                    visibilityCache, progressiveCache
            );
            cacheHits += visibility.cacheHits();
            budgetExhausted |= visibility.budgetExhausted();
            if (visibility.probed()) {
                probedRcs += cell.aspectCrossSection();
            }
            if (!visibility.visible()) {
                continue;
            }

            Vec3d offset = subtract(cell.point(), query.origin());
            double range = length(offset);
            if (range <= EPSILON || range > query.maxRange()) {
                continue;
            }
            Vec3d direction = scale(offset, 1.0 / range);
            double beamWeight = beamPattern(direction, forward, right, orthogonalUp, query);
            if (!(beamWeight > 0.0)) {
                continue;
            }
            double twoPath = cellTwoPathFactor(
                    query, propagation, entity, cell, range, primaryBudget,
                    visibility.cacheEntry(), progressiveCache
            );
            if (!Double.isFinite(twoPath)) {
                twoPath = 1.0;
                budgetExhausted = true;
            }
            double freeSpacePower = RadarPowerModel.monostaticReceivedPower(
                    query, cell.aspectCrossSection(), beamWeight, range
            );
            double directPower = freeSpacePower * twoPath;
            if (!(directPower > 0.0) || !Double.isFinite(directPower)) {
                continue;
            }
            effectiveRcs += cell.aspectCrossSection();
            weightedSurfaceX += cell.point().x() * cell.aspectCrossSection();
            weightedSurfaceY += cell.point().y() * cell.aspectCrossSection();
            weightedSurfaceZ += cell.point().z() * cell.aspectCrossSection();
            visibleCells.add(new CellPower(
                    cell, range, direction, directPower, freeSpacePower,
                    visibility.cacheEntry()
            ));
        }

        if (totalAspectRcs <= EPSILON || effectiveRcs <= EPSILON || visibleCells.isEmpty()) {
            if (ENGINE_TRACE) {
                System.out.println(String.format(java.util.Locale.ROOT,
                        "[engine-trace] %s eval %s NOECHO totalRcs=%.3e effRcs=%.3e visCells=%d/%d probed=%.3e",
                        query.radarId(), entity.entityId(), totalAspectRcs, effectiveRcs,
                        visibleCells.size(), scatterCells.size(), probedRcs));
            }
            double confidence = totalAspectRcs <= EPSILON ? 1.0 : probedRcs / totalAspectRcs;
            if (totalAspectRcs <= EPSILON) {
                return new Evaluation(null, cacheHits, confidence, confidence, budgetExhausted);
            }
            // Forced radar-to-hull link, mirroring the RWR footprint probes: the adaptive
            // scatter sampler can miss an entire ship (self-occluded sample points, an
            // exhausted budget, or a coarse surface LOD), and that must not be reported as
            // 'no target'. A few bounding-box probes decide whether the hull is physically
            // reachable; if it is, the target still returns a conservative whole-body echo.
            HullLink link = hullLink(query, entity, propagation, primaryBudget);
            cacheHits += link.cacheHits();
            budgetExhausted |= link.budgetExhausted();
            if (!link.linked()) {
                return new Evaluation(null, cacheHits, confidence, confidence, budgetExhausted);
            }
            RadarEcho forced = forcedLinkEcho(
                    query, forward, right, orthogonalUp, candidate, link,
                    totalAspectRcs, noisePower,
                    hullExtent(
                            query, scatterCells,
                            referenceBasis(query, forward, right, orthogonalUp)
                    )
            );
            return new Evaluation(forced, cacheHits, confidence, confidence, budgetExhausted);
        }

        if (candidate.target().decoySource() == null && reflectionBudget.remaining() >= 2) {
            visibleCells.stream()
                    .sorted(Comparator.comparingDouble(CellPower::directPower).reversed())
                    .limit(MAX_REFLECTION_PATHS_PER_TARGET)
                    .forEach(cell -> applyCellReflection(
                            query, propagation, reflectionBudget,
                            entity.entityId(), cell, progressiveCache
                    ));
        }

        double visibleFraction = effectiveRcs / totalAspectRcs;
        double confidence = probedRcs / totalAspectRcs;
        Vec3d scatteringPoint = new Vec3d(
                weightedSurfaceX / effectiveRcs,
                weightedSurfaceY / effectiveRcs,
                weightedSurfaceZ / effectiveRcs
        );
        Vec3d scatteringOffset = subtract(scatteringPoint, query.origin());
        double distance = length(scatteringOffset);
        Vec3d echoDirection = distance > EPSILON
                ? scale(scatteringOffset, 1.0 / distance)
                : candidate.direction();
        double directPower = visibleCells.stream().mapToDouble(CellPower::directPower).sum();
        double reflectedPower = visibleCells.stream().mapToDouble(CellPower::reflectedPower).sum();
        double weightedReflectedRange = visibleCells.stream()
                .filter(cell -> cell.reflectedPower() > 0.0)
                .mapToDouble(cell -> cell.reflectedPower() * cell.reflectedRange())
                .sum();
        double reflectedRange = reflectedPower > 0.0
                ? weightedReflectedRange / reflectedPower
                : Double.NaN;
        double receivedPower = directPower + reflectedPower;
        double snr = receivedPower / Math.max(1.0e-30, noisePower);
        Vec3d relativeVelocity = subtract(entity.transform().linearVelocity(), query.platformVelocity());
        double radialVelocity = -dot(relativeVelocity, echoDirection);
        RadarDecoySource decoy = candidate.target().decoySource();
        if (decoy != null && decoy.velocitySpreadMetersPerSecond() > 0.0) {
            radialVelocity += deterministicSignedUnit(
                    query.radarId(), decoy.sourceId(), query.noiseEpoch()
                            ^ propagation.sensorNoiseSeed()
            ) * decoy.velocitySpreadMetersPerSecond();
        }
        double doppler = 2.0 * radialVelocity / query.wavelength();
        ReferenceBasis referenceBasis = referenceBasis(query, forward, right, orthogonalUp);
        ReferenceProjection targetReference = referenceProjection(
                query, scatteringPoint, referenceBasis
        );
        double measuredRange = query.waveform() == RadarWaveform.FMCW
                ? targetReference.rangeMeters() : Double.NaN;
        List<RadarEcho.ExtentCell> extentCells = visibleCells.stream()
                .map(cell -> {
                    ReferenceProjection cellReference = referenceProjection(
                            query, cell.cell().point(), referenceBasis
                    );
                    return new RadarEcho.ExtentCell(
                            cellReference.azimuthRadians(),
                            cellReference.elevationRadians(),
                            cellReference.rangeMeters(),
                            cell.directPower() + cell.reflectedPower(),
                            cell.directPower(),
                            cell.reflectedPower(),
                            cell.reflectedRange(),
                            false
                    );
                })
                .toList();
        RadarEcho echo = new RadarEcho(
                entity.entityId(),
                targetReference.rangeMeters(),
                measuredRange,
                targetReference.angleRadians(),
                radialVelocity,
                doppler,
                effectiveRcs,
                visibleFraction,
                receivedPower,
                snr,
                2.0 * distance / SPEED_OF_LIGHT,
                confidence,
                rayDelta(
                        primaryBudget, startedPrimaryRays,
                        reflectionBudget, startedReflectionRays
                ),
                reflectedPower,
                reflectedRange,
                reflectedPower > 0.0 ? RadarReflectionTracer.MAX_REFLECTION_ORDER : 1,
                decoy != null,
                false,
                targetReference.azimuthRadians(),
                targetReference.elevationRadians(),
                extentCells,
                candidate.target().attributes()
        )
                .withHullExtent(hullExtent(query, scatterCells, referenceBasis));
        return new Evaluation(echo, cacheHits, confidence, confidence, budgetExhausted);
    }

    /**
     * Whole-hull display outline in reference-frame angles.
     *
     * <p>Deliberately built from <em>all</em> scatter cells of the target, not just the ones
     * the current dwell illuminated. The illuminated subset grows as the beam crosses a long
     * ship, which made the drawn display line unfold cell by cell instead of appearing as
     * one ship-sized element the moment the hull was detected. Power, SNR and measured range
     * still come from the illuminated cells only; this outline only shapes the drawn line.</p>
     */
    private static RadarEcho.HullExtent hullExtent(
            RadarQuery query,
            List<RadarScatterCellBuilder.Cell> scatterCells,
            ReferenceBasis basis
    ) {
        double azimuthMin = Double.POSITIVE_INFINITY;
        double azimuthMax = Double.NEGATIVE_INFINITY;
        double elevationMin = Double.POSITIVE_INFINITY;
        double elevationMax = Double.NEGATIVE_INFINITY;
        double rangeMin = Double.POSITIVE_INFINITY;
        double rangeMax = Double.NEGATIVE_INFINITY;
        int counted = 0;
        for (RadarScatterCellBuilder.Cell cell : scatterCells) {
            ReferenceProjection projection = referenceProjection(query, cell.point(), basis);
            if (!Double.isFinite(projection.azimuthRadians())
                    || !Double.isFinite(projection.elevationRadians())
                    || !(projection.rangeMeters() > 0.0)) {
                continue;
            }
            azimuthMin = Math.min(azimuthMin, projection.azimuthRadians());
            azimuthMax = Math.max(azimuthMax, projection.azimuthRadians());
            elevationMin = Math.min(elevationMin, projection.elevationRadians());
            elevationMax = Math.max(elevationMax, projection.elevationRadians());
            rangeMin = Math.min(rangeMin, projection.rangeMeters());
            rangeMax = Math.max(rangeMax, projection.rangeMeters());
            counted++;
        }
        if (counted == 0) {
            return null;
        }
        return new RadarEcho.HullExtent(
                azimuthMin, azimuthMax, elevationMin, elevationMax,
                rangeMin, rangeMax, counted
        );
    }

    /**
     * Traces the forced hull-link probes until one of them reaches the body. The probes are
     * the same conservative idea as {@link RadarRwrFootprint}: a single centre ray cannot tell
     * a fully shadowed hull from one that is merely sampled badly, so the bounding-box centre,
     * face centres and corners are probed and the first visible probe wins.
     */
    private static HullLink hullLink(
            RadarQuery query,
            PhysicalCubeEntity entity,
            GeometryPropagationService propagation,
            RayBudget budget
    ) {
        PropagationFilter filter = PropagationFilter.ignoring(
                query.sourceEntityId(), entity.entityId(), query.opaqueThreshold()
        );
        boolean budgetExhausted = false;
        int probeIndex = 0;
        for (Vec3d point : RadarHullLinkProbe.samplePoints(entity, query.origin())) {
            Vec3d offset = subtract(point, query.origin());
            double range = length(offset);
            if (range <= EPSILON || range > query.maxRange()) {
                probeIndex++;
                continue;
            }
            if (!budget.tryAcquire()) {
                budgetExhausted = true;
                break;
            }
            boolean visible = propagation.visible(new PropagationRay(
                    "radar-hull-link:" + query.radarId() + ':' + entity.entityId()
                            + ':' + probeIndex,
                    query.origin(), point, filter
            ));
            probeIndex++;
            if (visible) {
                return new HullLink(true, point, range, probeIndex, budgetExhausted);
            }
        }
        return new HullLink(false, null, Double.NaN, probeIndex, budgetExhausted);
    }

    /**
     * Whole-body echo for a target the scatter pass could not resolve but the forced link
     * proved reachable. The RCS is deliberately the aspect total attenuated by the beam
     * pattern only, and the confidence stays low, so a resolved measurement always wins.
     */
    private static RadarEcho forcedLinkEcho(
            RadarQuery query,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp,
            Candidate candidate,
            HullLink link,
            double totalAspectRcs,
            double noisePower,
            RadarEcho.HullExtent hullExtent
    ) {
        PhysicalCubeEntity entity = candidate.target().entity();
        Vec3d offset = subtract(link.point(), query.origin());
        double range = length(offset);
        Vec3d direction = range > EPSILON ? scale(offset, 1.0 / range) : candidate.direction();
        double beamWeight = beamPattern(direction, forward, right, orthogonalUp, query);
        if (!(beamWeight > 0.0)) {
            return null;
        }
        double power = RadarPowerModel.monostaticReceivedPower(
                query, totalAspectRcs, beamWeight, range
        );
        if (!(power > 0.0) || !Double.isFinite(power)) {
            return null;
        }
        Vec3d relativeVelocity = subtract(
                entity.transform().linearVelocity(), query.platformVelocity()
        );
        double radialVelocity = -dot(relativeVelocity, direction);
        ReferenceBasis basis = referenceBasis(query, forward, right, orthogonalUp);
        ReferenceProjection reference = referenceProjection(query, link.point(), basis);
        double measuredRange = query.waveform() == RadarWaveform.FMCW
                ? reference.rangeMeters() : Double.NaN;
        RadarEcho.ExtentCell cell = new RadarEcho.ExtentCell(
                reference.azimuthRadians(), reference.elevationRadians(),
                reference.rangeMeters(), power, power, 0.0, Double.NaN, false
        );
        return new RadarEcho(
                entity.entityId(), reference.rangeMeters(), measuredRange,
                reference.angleRadians(), radialVelocity,
                2.0 * radialVelocity / query.wavelength(),
                totalAspectRcs, 1.0, power,
                power / Math.max(1.0e-30, noisePower),
                2.0 * range / SPEED_OF_LIGHT,
                0.35, link.raysUsed(), 0.0, Double.NaN, 1,
                candidate.target().decoySource() != null, false,
                reference.azimuthRadians(), reference.elevationRadians(),
                List.of(cell), candidate.target().attributes()
        ).withHullExtent(hullExtent);
    }

    private static CellVisibility cellVisibility(
            RadarQuery query,
            PhysicalCubeEntity entity,
            RadarScatterCellBuilder.Cell cell,
            GeometryPropagationService propagation,
            RayBudget budget,
            RadarVisibilityCache visibilityCache,
            boolean progressiveCache
    ) {
        RadarVisibilityCache.CellEntry cacheEntry = null;
        if (progressiveCache) {
            RadarVisibilityCache.CellKey key = new RadarVisibilityCache.CellKey(
                    query.radarId(), entity.entityId(), cell.fingerprint(),
                    RadarVisibilityCache.quantizedOrigin(query.origin()),
                    query.sourceEntityId(), query.maxRange(), query.opaqueThreshold(),
                    propagation.terrainVersion(), propagation.dynamicVersion()
            );
            cacheEntry = visibilityCache.cellEntry(key);
            synchronized (cacheEntry) {
                if (cacheEntry.visibilityComplete()) {
                    return new CellVisibility(
                            cacheEntry.visible(), true, 1, false, cacheEntry
                    );
                }
                if (!budget.tryAcquire()) {
                    return new CellVisibility(true, false, 0, true, cacheEntry);
                }
                boolean visible = propagation.visible(new PropagationRay(
                        "radar-cell:" + query.radarId() + ":" + entity.entityId()
                                + ':' + Long.toUnsignedString(cell.fingerprint()),
                        query.origin(), cell.point(),
                        PropagationFilter.ignoring(
                                query.sourceEntityId(), entity.entityId(), query.opaqueThreshold()
                        )
                ));
                cacheEntry.updateVisibility(visible);
                return new CellVisibility(visible, true, 0, false, cacheEntry);
            }
        }

        if (!budget.tryAcquire()) {
            // Unknown is not a physical miss. The coarse floor already established a viable
            // line of sight; keep this cell at low confidence and report budget exhaustion.
            return new CellVisibility(true, false, 0, true, null);
        }
        boolean visible = propagation.visible(new PropagationRay(
                "radar-cell:" + query.radarId() + ":" + entity.entityId()
                        + ':' + Long.toUnsignedString(cell.fingerprint()),
                query.origin(), cell.point(),
                PropagationFilter.ignoring(
                        query.sourceEntityId(), entity.entityId(), query.opaqueThreshold()
                )
        ));
        return new CellVisibility(visible, true, 0, false, null);
    }

    /** Per-cell two-path interference. A null at one hull patch cannot zero every patch. */
    private static double cellTwoPathFactor(
            RadarQuery query,
            GeometryPropagationService propagation,
            PhysicalCubeEntity entity,
            RadarScatterCellBuilder.Cell cell,
            double range,
            RayBudget budget,
            RadarVisibilityCache.CellEntry cacheEntry,
            boolean progressiveCache
    ) {
        if (progressiveCache && cacheEntry != null) {
            synchronized (cacheEntry) {
                if (cacheEntry.twoPathComplete()) {
                    return cacheEntry.twoPathFactor();
                }
                double factor = traceTwoPathFactor(
                        query, propagation, entity, cell.point(), range, budget
                );
                if (Double.isFinite(factor)) {
                    cacheEntry.updateTwoPath(factor);
                }
                return factor;
            }
        }
        return traceTwoPathFactor(query, propagation, entity, cell.point(), range, budget);
    }

    private static void applyCellReflection(
            RadarQuery query,
            GeometryPropagationService propagation,
            RayBudget budget,
            String targetEntityId,
            CellPower cell,
            boolean progressiveCache
    ) {
        if (budget.remaining() < 2) {
            return;
        }
        RadarReflectionTracer.Result result;
        RadarVisibilityCache.CellEntry cacheEntry = cell.cacheEntry();
        if (progressiveCache && cacheEntry != null) {
            synchronized (cacheEntry) {
                if (cacheEntry.reflectionComplete()) {
                    result = cacheEntry.reflection();
                } else {
                    result = RadarReflectionTracer.traceSecondOrder(
                            query, propagation, budget, targetEntityId,
                            cell.cell().point(), cell.cell().normal(), cell.range()
                    );
                    cacheEntry.updateReflection(result);
                }
            }
        } else {
            result = RadarReflectionTracer.traceSecondOrder(
                    query, propagation, budget, targetEntityId,
                    cell.cell().point(), cell.cell().normal(), cell.range()
            );
        }
        if (result != null && result.reflected()) {
            cell.setReflection(
                    cell.freeSpacePower() * result.powerMultiplier(),
                    result.equivalentRange()
            );
        }
    }

    /** Returns {@code Double.NaN} when the ray budget could not pay for the probe. */
    private static double traceTwoPathFactor(
            RadarQuery query,
            GeometryPropagationService propagation,
            PhysicalCubeEntity entity,
            Vec3d scatteringPoint,
            double range,
            RayBudget primaryBudget
    ) {
        Vec3d up = normalizeOrDefault(query.up(), new Vec3d(0.0, 1.0, 0.0));
        if (!primaryBudget.tryAcquire()) {
            return Double.NaN;
        }
        PropagationSurfaceHit surface = propagation.traceFirstSurface(new PropagationRay(
                "radar-two-path:" + query.radarId() + ":" + entity.entityId(),
                scatteringPoint,
                add(scatteringPoint, scale(up, -Math.min(query.maxRange(), 2.0 * range + 128.0))),
                PropagationFilter.ignoring(query.sourceEntityId(), entity.entityId(), query.opaqueThreshold())
        ));
        if (!surface.blocked() || surface.hit().hitPosition() == null
                || surface.material() == null || surface.surfaceNormal() == null) {
            return 1.0;
        }
        if (dot(surface.surfaceNormal(), up) < 0.5) {
            return 1.0;
        }
        Vec3d planePoint = surface.hit().hitPosition();
        double radarHeight = dot(subtract(query.origin(), planePoint), up);
        double targetHeight = dot(subtract(scatteringPoint, planePoint), up);
        return RadarScattering.twoPathFactor(
                radarHeight, targetHeight, range, query.wavelength(),
                surface.material().radarReflectivity()
        );
    }

    private static boolean sameId(String left, String right) {
        return left != null && left.equals(right);
    }

    private static double square(double value) {
        return value * value;
    }

    /**
     * Two-axis Gaussian antenna pattern (one-way, applied once for the monostatic channel).
     * At exactly one 3dB half-width off-boresight the weight drops to 0.5, giving the beam a
     * well-defined footprint instead of the soft cos² roll-off that illuminated the whole cone.
     */
    private static double beamPattern(
            Vec3d direction,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp,
            RadarQuery query
    ) {
        double ahead = dot(direction, forward);
        double side = dot(direction, right);
        double vertical = dot(direction, orthogonalUp);
        double deltaAz = Math.atan2(side, ahead);
        double deltaEl = Math.atan2(vertical, Math.sqrt(ahead * ahead + side * side));
        double az = Math.max(1.0e-9, query.beamAzHalfWidthRadians());
        double el = Math.max(1.0e-9, query.beamElHalfWidthRadians());
        double exponent = -LOG_TWO * (
                (deltaAz / az) * (deltaAz / az) + (deltaEl / el) * (deltaEl / el)
        );
        return Math.exp(exponent);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static Vec3d normalize(Vec3d value) {
        double length = length(value);
        return length <= EPSILON ? Vec3d.ZERO : scale(value, 1.0 / length);
    }

    private static Vec3d normalizeOrDefault(Vec3d value, Vec3d fallback) {
        double length = length(value);
        return length <= EPSILON ? fallback : scale(value, 1.0 / length);
    }

    private static ReferenceBasis referenceBasis(
            RadarQuery query,
            Vec3d fallbackForward,
            Vec3d fallbackRight,
            Vec3d fallbackUp
    ) {
        Vec3d refForward = normalizeOrDefault(
                query.referenceFrame().forward(), fallbackForward
        );
        Vec3d refUp = normalizeOrDefault(query.referenceFrame().up(), fallbackUp);
        Vec3d refRight = normalizeOrDefault(
                cross(refUp, refForward), fallbackRight
        );
        Vec3d refOrthogonalUp = normalizeOrDefault(
                cross(refForward, refRight), refUp
        );
        return new ReferenceBasis(refForward, refRight, refOrthogonalUp);
    }

    private static ReferenceProjection referenceProjection(
            RadarQuery query,
            Vec3d worldPoint,
            ReferenceBasis basis
    ) {
        Vec3d offset = subtract(worldPoint, query.referenceFrame().origin());
        double range = length(offset);
        Vec3d direction = range > EPSILON
                ? scale(offset, 1.0 / range)
                : basis.forward();
        double ahead = dot(direction, basis.forward());
        double side = dot(direction, basis.right());
        double vertical = dot(direction, basis.orthogonalUp());
        double azimuth = Math.atan2(side, ahead);
        double elevation = Math.atan2(
                vertical, Math.sqrt(ahead * ahead + side * side)
        );
        double angle = Math.acos(clamp(dot(direction, basis.forward()), -1.0, 1.0));
        return new ReferenceProjection(range, azimuth, elevation, angle);
    }

    private static double length(Vec3d value) {
        return Math.sqrt(dot(value, value));
    }

    private static Vec3d add(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    private static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }

    private static Vec3d scale(Vec3d value, double factor) {
        return new Vec3d(value.x() * factor, value.y() * factor, value.z() * factor);
    }

    private static double dot(Vec3d left, Vec3d right) {
        return left.x() * right.x() + left.y() * right.y() + left.z() * right.z();
    }

    private static Vec3d cross(Vec3d left, Vec3d right) {
        return new Vec3d(
                left.y() * right.z() - left.z() * right.y(),
                left.z() * right.x() - left.x() * right.z(),
                left.x() * right.y() - left.y() * right.x()
        );
    }

    private record ReferenceBasis(
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp
    ) {
    }

    private record ReferenceProjection(
            double rangeMeters,
            double azimuthRadians,
            double elevationRadians,
            double angleRadians
    ) {
    }

    private static int rayDelta(
            RayBudget primary,
            int startedPrimary,
            RayBudget reflection,
            int startedReflection
    ) {
        if (primary == reflection) {
            return primary.used() - startedPrimary;
        }
        return primary.used() - startedPrimary + reflection.used() - startedReflection;
    }

    private record Candidate(
            RadarTargetIndex.Target target,
            double distance,
            Vec3d direction,
            double coarseScore
    ) {
    }

    /** Result of the forced radar-to-hull link probes. */
    private record HullLink(
            boolean linked,
            Vec3d point,
            double rangeMeters,
            int raysUsed,
            boolean budgetExhausted
    ) {
        int cacheHits() {
            return 0;
        }
    }

    private record CellVisibility(
            boolean visible,
            boolean probed,
            int cacheHits,
            boolean budgetExhausted,
            RadarVisibilityCache.CellEntry cacheEntry
    ) {
    }

    private static final class CellPower {
        private final RadarScatterCellBuilder.Cell cell;
        private final double range;
        private final Vec3d direction;
        private final double directPower;
        private final double freeSpacePower;
        private final RadarVisibilityCache.CellEntry cacheEntry;
        private double reflectedPower;
        private double reflectedRange = Double.NaN;

        private CellPower(
                RadarScatterCellBuilder.Cell cell,
                double range,
                Vec3d direction,
                double directPower,
                double freeSpacePower,
                RadarVisibilityCache.CellEntry cacheEntry
        ) {
            this.cell = cell;
            this.range = range;
            this.direction = direction;
            this.directPower = directPower;
            this.freeSpacePower = freeSpacePower;
            this.cacheEntry = cacheEntry;
        }

        RadarScatterCellBuilder.Cell cell() {
            return cell;
        }

        double range() {
            return range;
        }

        Vec3d direction() {
            return direction;
        }

        double directPower() {
            return directPower;
        }

        double freeSpacePower() {
            return freeSpacePower;
        }

        RadarVisibilityCache.CellEntry cacheEntry() {
            return cacheEntry;
        }

        double reflectedPower() {
            return reflectedPower;
        }

        double reflectedRange() {
            return reflectedRange;
        }

        void setReflection(double power, double range) {
            reflectedPower = Double.isFinite(power) ? Math.max(0.0, power) : 0.0;
            reflectedRange = reflectedPower > 0.0 && Double.isFinite(range)
                    ? Math.max(0.0, range)
                    : Double.NaN;
        }
    }

    /** Non-coherent extended-target integration across resolved cells. The stronger of the
     * best individual cell and the whole connected target cluster determines detection, so
     * extra weak cells cannot dilute a valid glint and one cluttered cell cannot blank the
     * rest of a large hull. Detection gating may use that best glint, but the reported
     * range/angle measurement always stays on the RCS-weighted centroid so the track lock
     * does not jump from one resolved hull cell to another. */
    static final class ResolvedCellAccumulator {
        private double totalPower;
        private double totalNoise;
        private double weightedRange;
        private double weightedAzimuth;
        private double weightedElevation;
        private double weightedRangeBin;
        private double bestPower;
        private double bestNoise = 1.0;

        void add(
                int rangeBin,
                double range,
                double azimuth,
                double elevation,
                double power,
                double noise
        ) {
            if (!(power > 0.0) || !Double.isFinite(power)) {
                return;
            }
            double safeNoise = Math.max(1.0e-30, noise);
            totalPower += power;
            totalNoise += safeNoise;
            weightedRange += range * power;
            weightedAzimuth += azimuth * power;
            weightedElevation += elevation * power;
            weightedRangeBin += rangeBin * power;
            if (power / safeNoise > bestPower / bestNoise) {
                bestPower = power;
                bestNoise = safeNoise;
            }
        }

        boolean isEmpty() {
            return totalPower <= 0.0;
        }

        double snr() {
            return Math.max(
                    bestPower / Math.max(1.0e-30, bestNoise),
                    totalPower / Math.max(1.0e-30, totalNoise)
            );
        }

        private boolean useBest() {
            return bestPower / Math.max(1.0e-30, bestNoise)
                    >= totalPower / Math.max(1.0e-30, totalNoise);
        }

        double selectedPower() {
            return useBest() ? bestPower : totalPower;
        }

        double selectedNoise() {
            return useBest() ? bestNoise : totalNoise;
        }

        int rangeBin() {
            return totalPower > 0.0
                    ? (int) Math.round(weightedRangeBin / totalPower)
                    : 0;
        }

        double range() {
            return totalPower > 0.0 ? weightedRange / totalPower : 0.0;
        }

        double azimuth() {
            return totalPower > 0.0 ? weightedAzimuth / totalPower : 0.0;
        }

        double elevation() {
            return totalPower > 0.0 ? weightedElevation / totalPower : 0.0;
        }
    }

    private record Evaluation(
            RadarEcho echo,
            int cacheHits,
            double coverage,
            double confidence,
            boolean budgetExhausted
    ) {
    }

    private record CoarseResult(RadarEcho echo, int cacheHits, boolean budgetExhausted) {
    }

    private record QueryPass(
            List<RadarEcho> echoes,
            int targetsEvaluated,
            int cacheHits,
            double sampledCoverage,
            double sampledConfidence,
            boolean budgetExhausted
    ) {
    }

    private record RadarBudgets(
            RayBudget primary,
            RayBudget reflection,
            RayBudget clutter,
            boolean shared
    ) {
        static RadarBudgets forQuery(RadarQuery query) {
            RadarSensorProfile profile = query.sensorProfile();
            int limit = query.maxOcclusionRays();
            if (!profile.rangeDopplerProcessing() || profile.totalRayShare() <= 0) {
                RayBudget shared = new RayBudget(limit);
                return new RadarBudgets(shared, shared, shared, true);
            }
            int totalShare = profile.totalRayShare();
            int primaryLimit = limit * profile.primaryRayShare() / totalShare;
            int reflectionLimit = limit * profile.reflectionRayShare() / totalShare;
            int clutterLimit = Math.max(0, limit - primaryLimit - reflectionLimit);
            return new RadarBudgets(
                    new RayBudget(primaryLimit),
                    new RayBudget(reflectionLimit),
                    new RayBudget(clutterLimit),
                    false
            );
        }

        int totalUsed() {
            return shared
                    ? primary.used()
                    : primary.used() + reflection.used() + clutter.used();
        }

        int secondaryRemaining() {
            return shared ? 0 : reflection.remaining() + clutter.remaining();
        }
    }
}
