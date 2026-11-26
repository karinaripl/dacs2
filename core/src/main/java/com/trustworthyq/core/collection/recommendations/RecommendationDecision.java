package com.trustworthyq.core.collection.recommendations;

import com.trustworthyq.core.collection.recommendations.Recommendation.Type;

import java.time.Instant;
import java.util.UUID;

public record RecommendationDecision(UUID id, UUID recommendationId, UUID implementationId, UUID ownerId,
                                     Type type, Status status, UUID requestId, String basisFingerprint,
                                     String comment, Instant decidedAt, Instant updatedAt, Instant postponedUntil) {
    public enum Status { PENDING, APPROVED, REJECTED, POSTPONED }

    public record Request(Status status, String basisFingerprint, String comment, Instant postponedUntil) {}
}
