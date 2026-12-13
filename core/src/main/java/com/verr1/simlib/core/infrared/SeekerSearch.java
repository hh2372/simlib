package com.verr1.simlib.core.infrared;


import com.verr1.simlib.core.propagation.DynamicOcclusionIndex;
import com.verr1.simlib.core.propagation.VisibilityEstimator;
import com.verr1.simlib.core.world.CandidateProvider;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.SignalTargetIndex;
import java.util.Comparator;
import java.util.List;

public final class SeekerSearch {
    private SeekerSearch() {
    }

    public static SeekerSearchResult search(
            String worldId,
            SeekerQuery query,
            SignalTargetIndex targetIndex,
            HybridTerrainIndex terrainIndex,
            DynamicOcclusionIndex dynamicIndex,
            SeekerResultCache cache,
            long tick,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion
    ) {
        SeekerBudget budget = query.effectiveBudget();
        List<SeekerContact> cached = cache.contacts(worldId, query, budget, terrainVersion, dynamicVersion, tick);
        if (!cached.isEmpty()) {
            return new SeekerSearchResult(
                    query.seekerId(),
                    cached,
                    cached.size(),
                    0,
                    0,
                    worldVersion,
                    terrainVersion,
                    dynamicVersion
            );
        }

        List<CandidateProvider.Candidate> candidates = CandidateProvider.find(query, budget, targetIndex);
        VisibilityEstimator.Evaluation evaluation = VisibilityEstimator.evaluate(
                query,
                budget,
                candidates,
                terrainIndex,
                dynamicIndex
        );
        List<SeekerContact> contacts = evaluation.contacts().stream()
                .sorted(Comparator.comparing(SeekerContact::score).reversed()
                        .thenComparing(SeekerContact::targetId))
                .toList();
        SeekerSearchResult result = new SeekerSearchResult(
                query.seekerId(),
                contacts,
                candidates.size(),
                evaluation.refinedCount(),
                evaluation.occlusionRaysUsed(),
                worldVersion,
                terrainVersion,
                dynamicVersion, evaluation.terrainComplete()
        );
        if (evaluation.terrainComplete()) cache.update(worldId, query, result, tick);
        return result;
    }
}
