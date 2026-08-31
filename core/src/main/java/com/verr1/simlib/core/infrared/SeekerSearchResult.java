package com.verr1.simlib.core.infrared;

import java.util.List;
import java.util.Objects;

public record SeekerSearchResult(
        String seekerId,
        List<SeekerContact> contacts,
        int candidateCount,
        int refinedCount,
        int occlusionRaysUsed,
        long worldVersion,
        long terrainVersion,
        long dynamicVersion
) {
    public SeekerSearchResult {
        Objects.requireNonNull(seekerId, "seekerId");
        contacts = List.copyOf(Objects.requireNonNull(contacts, "contacts"));
        candidateCount = Math.max(0, candidateCount);
        refinedCount = Math.max(0, refinedCount);
        occlusionRaysUsed = Math.max(0, occlusionRaysUsed);
    }
}
