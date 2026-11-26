package com.trustworthyq.core.collection.scoring;

import com.trustworthyq.core.collection.documents.DocumentIndex;
import com.trustworthyq.core.collection.documents.DocumentIndex.ConstraintFacts;
import com.trustworthyq.core.collection.documents.DocumentIndex.Similarity;
import com.trustworthyq.core.collection.repository.AgentResponseRepository;
import com.trustworthyq.core.collection.scoring.AgingCalculator.Analysis;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RecommendationFacts {
    private final DocumentIndex documents;
    private final AgentResponseRepository responses;
    private final AgingCalculator aging;
    private final JsonMapper mapper;

    public Flux<Candidate> candidates(UUID ownerId, UUID implementationId, UUID requestId) {
        return documents.load(ownerId, implementationId, requestId)
                .flatMapMany(index -> candidates(ownerId, index));
    }

    public Mono<Snapshot> snapshot(UUID ownerId, UUID implementationId, UUID requestId) {
        return documents.loadWithSimilarity(ownerId, implementationId, requestId)
                .flatMap(index -> candidates(ownerId, index).collectList()
                        .map(files -> new Snapshot(files, index.similarDocuments())));
    }

    private Flux<Candidate> candidates(UUID ownerId, DocumentIndex.Index index) {
        return responses.allScoringObjects(index.runId(), ownerId, mapper)
                .map(object -> {
                    var analysis = aging.analyze(object);
                    return new Candidate(object.object(), object.asOf(), analysis,
                            index.constraintFacts(analysis.assessment().path()));
                });
    }

    public record Snapshot(List<Candidate> files, List<Similarity> similarities) {}

    public record Candidate(JsonNode metadata, Instant runStartedAt, Analysis analysis,
                            Optional<ConstraintFacts> constraints) {}
}
