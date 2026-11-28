package com.trustworthyq.core.collection.recommendations;

import com.trustworthyq.core.collection.recommendations.Recommendation.*;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Request;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status;
import com.trustworthyq.core.collection.recommendations.RecommendationService.SnapshotQueue;
import com.trustworthyq.core.collection.repository.RecommendationDecisionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class RecommendationDecisionService {
    private static final Pattern FINGERPRINT = Pattern.compile("[0-9a-f]{64}");
    private static final int COMMENT_LIMIT = 1000;
    private final RecommendationService recommendations;
    private final RecommendationDecisionRepository decisions;
    private final RecommendationBasis basis;

    public Mono<Page> page(UUID owner, UUID run, Status status, Type type, Sort sort, long offset, int limit) {
        return recommendations.queue(owner, run).flatMap(queue -> {
            Mono<Map<UUID, RecommendationDecision>> stored = queue.latest()
                    ? decisions.decisions(owner, queue.implementationId()).collectMap(RecommendationDecision::recommendationId)
                    : Mono.just(Map.of());
            return stored.map(previous -> {
                Instant now = Instant.now();
                var cards = queue.entries().stream().map(detail -> {
                    Recommendation card = detail.recommendation();
                    RecommendationDecision saved = previous.get(card.id());
                    return saved != null && applies(saved, detail, queue, basis.fingerprint(detail), now)
                            ? card.withStatus(saved.status()) : card;
                }).toList();
                return RecommendationService.page(run, queue.latest(), cards, status, type, sort, offset, limit);
            });
        });
    }

    /** Reuses the existing bounded recommendation analysis and returns only duplicate-related findings. */
    public Mono<List<Detail>> duplicateFindings(UUID owner, UUID run) {
        return recommendations.queue(owner, run).map(queue -> queue.entries().stream()
                .filter(detail -> detail.recommendation().type() == Type.REMOVE_DUPLICATES
                        || detail.recommendation().type() == Type.REVIEW_SIMILAR_FILES)
                .toList());
    }

    public Mono<Detail> detail(UUID owner, UUID run, UUID id) {
        return recommendations.queue(owner, run).flatMap(queue -> find(queue, id).flatMap(detail -> {
            String fingerprint = basis.fingerprint(detail);
            if (!queue.latest()) return Mono.just(view(detail, fingerprint, null));
            return decisions.decision(owner, queue.implementationId(), id)
                    .filter(previous -> applies(previous, detail, queue, fingerprint, Instant.now()))
                    .map(previous -> view(detail, fingerprint, previous))
                    .defaultIfEmpty(view(detail, fingerprint, null));
        }));
    }

    public Mono<Detail> decide(UUID owner, UUID run, UUID id, Request request) {
        if (request.status() == null || request.status() == Status.PENDING) {
            return Mono.error(badRequest("Decision status must be APPROVED, REJECTED or POSTPONED"));
        }
        if (request.basisFingerprint() == null || !FINGERPRINT.matcher(request.basisFingerprint()).matches()) {
            return Mono.error(badRequest("A valid basisFingerprint from the recommendation detail is required"));
        }
        if (request.comment() != null && request.comment().length() > COMMENT_LIMIT) {
            return Mono.error(badRequest("Decision comment must not exceed 1000 characters"));
        }
        return recommendations.queue(owner, run).flatMap(queue -> find(queue, id).flatMap(detail -> {
            if (!queue.latest()) return Mono.error(conflict("Decisions require the latest completed collection run"));
            String fingerprint = basis.fingerprint(detail);
            if (!fingerprint.equals(request.basisFingerprint())) {
                return Mono.error(conflict("Recommendation facts changed. Reload the recommendation and decide again."));
            }
            Recommendation card = detail.recommendation();
            if (request.status() == Status.APPROVED && !card.canApprove()) {
                return Mono.error(conflict("The analytical recommendation cannot be approved for this run"));
            }
            Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            Instant until = request.postponedUntil() == null ? null : request.postponedUntil().truncatedTo(ChronoUnit.MICROS);
            if (request.status() == Status.POSTPONED ? until == null || !until.isAfter(now) : until != null) {
                return Mono.error(badRequest("postponedUntil must be in the future and used only for POSTPONED"));
            }
            String comment = request.comment() == null || request.comment().isBlank() ? null : request.comment().strip();
            var decision = new RecommendationDecision(UUID.randomUUID(), id, queue.implementationId(), owner,
                    card.type(), request.status(), run, fingerprint, comment, now, now, until);
            return decisions.save(decision)
                    .switchIfEmpty(Mono.error(conflict("Collection or decision changed. Reload the recommendation.")))
                    .map(saved -> view(detail, fingerprint, saved));
        }));
    }

    private boolean applies(RecommendationDecision decision, Detail detail, SnapshotQueue queue,
                            String fingerprint, Instant now) {
        return (decision.status() != Status.POSTPONED || decision.postponedUntil().isAfter(now))
                && basis.matches(detail, queue.storageBasis(), decision.basisFingerprint(), fingerprint);
    }

    private static Detail view(Detail detail, String fingerprint, RecommendationDecision decision) {
        var card = decision == null ? detail.recommendation() : detail.recommendation().withStatus(decision.status());
        return new Detail(card, detail.objects(), detail.similarities(), fingerprint, decision, RecommendationBasis.VERSION);
    }

    private static Mono<Detail> find(SnapshotQueue queue, UUID id) {
        return Mono.justOrEmpty(queue.entries().stream().filter(item -> item.recommendation().id().equals(id)).findFirst())
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Recommendation not found")));
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
