package com.trustworthyq.core.collection.repository;

import com.trustworthyq.core.collection.recommendations.Recommendation.Type;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status;
import io.r2dbc.spi.Row;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class RecommendationDecisionRepository {
    private final DatabaseClient database;

    public Flux<RecommendationDecision> decisions(UUID owner, UUID implementation) {
        return database.sql("""
                SELECT * FROM recommendation_decisions
                WHERE owner_id = :owner AND implementation_id = :implementation
                """).bind("owner", owner).bind("implementation", implementation)
                .map((row, ignored) -> read(row)).all();
    }

    public Mono<RecommendationDecision> decision(UUID owner, UUID implementation, UUID recommendation) {
        return database.sql("""
                SELECT * FROM recommendation_decisions
                WHERE owner_id = :owner AND implementation_id = :implementation AND recommendation_id = :recommendation
                """).bind("owner", owner).bind("implementation", implementation).bind("recommendation", recommendation)
                .map((row, ignored) -> read(row)).one();
    }

    public Mono<RecommendationDecision> save(RecommendationDecision decision) {
        var statement = database.sql("""
                INSERT INTO recommendation_decisions
                    (id, recommendation_id, implementation_id, owner_id, recommendation_type, status,
                     request_id, basis_fingerprint, comment, decided_at, updated_at, postponed_until)
                SELECT :id, :recommendation, r.implementation_id, r.owner_id, :type, :status,
                       r.id, :basis, :comment, :now, :now, :until
                FROM collection_runs r JOIN impl i ON i.id = r.implementation_id AND i.owner_id = r.owner_id
                WHERE r.id = :run AND r.owner_id = :owner AND r.implementation_id = :implementation
                  AND r.id = (%s)
                ON CONFLICT (owner_id, implementation_id, recommendation_id) DO UPDATE SET
                    recommendation_type = EXCLUDED.recommendation_type,
                    status = EXCLUDED.status,
                    request_id = EXCLUDED.request_id,
                    basis_fingerprint = EXCLUDED.basis_fingerprint,
                    comment = EXCLUDED.comment,
                    decided_at = CASE
                        WHEN (recommendation_decisions.status, recommendation_decisions.basis_fingerprint,
                              recommendation_decisions.postponed_until, recommendation_decisions.request_id)
                            IS DISTINCT FROM (EXCLUDED.status, EXCLUDED.basis_fingerprint,
                                              EXCLUDED.postponed_until, EXCLUDED.request_id)
                        THEN EXCLUDED.decided_at ELSE recommendation_decisions.decided_at END,
                    updated_at = EXCLUDED.updated_at,
                    postponed_until = EXCLUDED.postponed_until
                WHERE recommendation_decisions.updated_at <= EXCLUDED.updated_at
                RETURNING *
                """.formatted(AgentResponseRepository.LATEST_COMPLETED_RUN))
                .bind("id", decision.id()).bind("recommendation", decision.recommendationId())
                .bind("implementation", decision.implementationId()).bind("owner", decision.ownerId())
                .bind("type", decision.type().name()).bind("status", decision.status().name())
                .bind("run", decision.requestId()).bind("basis", decision.basisFingerprint())
                .bind("now", decision.updatedAt().atOffset(ZoneOffset.UTC));
        statement = decision.comment() == null ? statement.bindNull("comment", String.class)
                : statement.bind("comment", decision.comment());
        statement = decision.postponedUntil() == null ? statement.bindNull("until", OffsetDateTime.class)
                : statement.bind("until", decision.postponedUntil().atOffset(ZoneOffset.UTC));
        return statement.map((row, ignored) -> read(row)).one();
    }

    private static RecommendationDecision read(Row row) {
        var until = row.get("postponed_until", OffsetDateTime.class);
        return new RecommendationDecision(row.get("id", UUID.class), row.get("recommendation_id", UUID.class),
                row.get("implementation_id", UUID.class), row.get("owner_id", UUID.class),
                Type.valueOf(row.get("recommendation_type", String.class)), Status.valueOf(row.get("status", String.class)),
                row.get("request_id", UUID.class), row.get("basis_fingerprint", String.class),
                row.get("comment", String.class), row.get("decided_at", OffsetDateTime.class).toInstant(),
                row.get("updated_at", OffsetDateTime.class).toInstant(), until == null ? null : until.toInstant());
    }
}
