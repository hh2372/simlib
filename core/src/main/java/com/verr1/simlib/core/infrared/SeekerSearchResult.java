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
        long dynamicVersion,
        boolean terrainComplete
) {
    public SeekerSearchResult(String id,List<SeekerContact> contacts,int candidates,int refined,int rays,
            long world,long terrain,long dynamic) {
        this(id,contacts,candidates,refined,rays,world,terrain,dynamic,true);
    }
    public SeekerSearchResult {
        Objects.requireNonNull(seekerId, "seekerId");
        contacts = List.copyOf(Objects.requireNonNull(contacts, "contacts"));
        candidateCount = Math.max(0, candidateCount);
        refinedCount = Math.max(0, refinedCount);
        occlusionRaysUsed = Math.max(0, occlusionRaysUsed);
    }
}
