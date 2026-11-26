package com.trustworthyq.core.collection.controller;

import com.trustworthyq.core.collection.recommendations.Recommendation.*;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Request;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status;
import com.trustworthyq.core.collection.recommendations.RecommendationDecisionService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.UUID;

@RestController
@RequestMapping("/api/collect/runs/{requestId}/recommendations")
@RequiredArgsConstructor
public class RecommendationController {
    private final RecommendationDecisionService recommendations;

    @GetMapping
    public Mono<Page> page(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId,
                           @RequestParam(required = false) Type type,
                           @RequestParam(defaultValue = "PENDING") Status status,
                           @RequestParam(defaultValue = "SIGNIFICANCE") Sort sort,
                           @RequestParam(defaultValue = "0") long offset,
                           @RequestParam(defaultValue = "25") int limit) {
        return recommendations.page(UUID.fromString(jwt.getSubject()), requestId, status, type, sort, offset, limit);
    }

    @GetMapping("/{id}")
    public Mono<Detail> detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId, @PathVariable UUID id) {
        return recommendations.detail(UUID.fromString(jwt.getSubject()), requestId, id);
    }

    @PutMapping("/{id}/decision")
    public Mono<Detail> decide(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId, @PathVariable UUID id,
                               @RequestBody Request request) {
        return recommendations.decide(UUID.fromString(jwt.getSubject()), requestId, id, request);
    }
}
