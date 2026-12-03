package com.trustworthyq.core.collection.controller;

import com.trustworthyq.core.collection.recommendations.Recommendation.*;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Request;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status;
import com.trustworthyq.core.collection.recommendations.RecommendationDecisionService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.util.UUID;

@RestController
@RequestMapping("/api/collect/runs/{requestId}/recommendations")
@RequiredArgsConstructor
public class RecommendationController {
    private final RecommendationDecisionService recommendations;
    private final com.trustworthyq.core.collection.recommendations.RecommendationJobs jobs;
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ProblemDetail> error(ResponseStatusException error) {
        return ResponseEntity.of(error.getBody()).build();
    }
    @PostMapping("/selection")
    public Mono<com.trustworthyq.core.collection.recommendations.RecommendationJobs.Selection> selection(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID requestId, @RequestBody com.trustworthyq.core.collection.recommendations.RecommendationJobs.SelectionInput input) {
        return jobs.selection(UUID.fromString(jwt.getSubject()), requestId, input);
    }
    @PostMapping("/bulk-jobs")
    public Mono<com.trustworthyq.core.collection.recommendations.RecommendationJobs.Job> createJob(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID requestId,@RequestBody com.trustworthyq.core.collection.recommendations.RecommendationJobs.Input input) { return jobs.create(UUID.fromString(jwt.getSubject()),requestId,input); }
    @GetMapping("/bulk-jobs")
    public reactor.core.publisher.Flux<com.trustworthyq.core.collection.recommendations.RecommendationJobs.Job> jobs(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID requestId) { return jobs.list(UUID.fromString(jwt.getSubject()),requestId); }
    @GetMapping("/bulk-jobs/{id}")
    public Mono<com.trustworthyq.core.collection.recommendations.RecommendationJobs.Job> job(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID requestId,@PathVariable UUID id) { return jobs.get(UUID.fromString(jwt.getSubject()),requestId,id); }

    @GetMapping
    public Mono<Page> page(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId,
                           @RequestParam(required = false) Type type,
                           @RequestParam(required = false) Finding finding,
                           @RequestParam(defaultValue = "PENDING") Status status,
                           @RequestParam(defaultValue = "SIGNIFICANCE") Sort sort,
                           @RequestParam(defaultValue = "0") long offset,
                           @RequestParam(defaultValue = "25") int limit) {
        return recommendations.page(UUID.fromString(jwt.getSubject()), requestId, status, type, sort, offset, limit, finding);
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
