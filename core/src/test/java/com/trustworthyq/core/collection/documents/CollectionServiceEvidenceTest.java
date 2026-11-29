package com.trustworthyq.core.collection.documents;

import com.trustworthyq.core.collection.service.CollectionService;
import com.trustworthyq.core.collection.documents.DocumentTemplates;
import com.trustworthyq.core.collection.repository.AgentResponseRepository;
import com.trustworthyq.core.collection.repository.AgentResponseRepository.RecommendationRun;
import com.trustworthyq.core.collection.repository.AgentResponseRepository.RunStatus;
import com.trustworthyq.core.collection.scoring.AgingCalculator;
import com.trustworthyq.core.collection.scoring.AgingCalculator.Assessment;
import com.trustworthyq.core.collection.scoring.AgingCalculator.AssessmentEvidence;
import com.trustworthyq.core.source.service.ImplService;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CollectionServiceEvidenceTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final UUID implementation = UUID.randomUUID();
    private final AgentResponseRepository responses = mock(AgentResponseRepository.class);
    private final DocumentIndex documents = mock(DocumentIndex.class);
    private final DocumentIndex.Index index = index();

    @Test
    void summaryUsesAll117ObjectsAndReportsExactDuplicatesPotentialMatchesAndAuditCoverage() {
        var service = service();
        completedRun();
        when(documents.loadWithSimilarity(owner, implementation, run)).thenReturn(Mono.just(index));

        var summary = service.collectionSummary(owner, run).block();

        assertThat(summary.totalFiles()).isEqualTo(117);
        assertThat(summary.totalSizeBytes()).isEqualTo(11_700);
        assertThat(summary.filesWithKnownUsage()).isEqualTo(3);
        assertThat(summary.filesWithUnknownUsage()).isEqualTo(114);
        assertThat(summary.active()).isEqualTo(1);
        assertThat(summary.cooling()).isEqualTo(1);
        assertThat(summary.obsolete()).isEqualTo(1);
        assertThat(summary.insufficientData()).isEqualTo(114);
        assertThat(summary.exactDuplicateGroups()).isEqualTo(1);
        assertThat(summary.exactDuplicateFiles()).isEqualTo(2);
        assertThat(summary.potentialMatchPairs()).isEqualTo(1);
        assertThat(summary.filesWithPiiFindings()).isEqualTo(1);
        assertThat(summary.documentAnalysisComplete()).isTrue();
        assertThat(summary.relationshipAnalysisComplete()).isTrue();
        assertThat(summary.limitations()).contains("UNKNOWN_USAGE_HISTORY:114");
    }

    @Test
    void filesByStatusReturnsExactPathsAndPaginationForTheSelectedCollection() {
        var service = service();
        completedRun();
        var nodes = new LinkedHashMap<>(index.nodes());
        String secondObsoletePath = "s3://test/docs/file-003.docx";
        var source = nodes.get("s3://test/docs/file-002.docx");
        nodes.put(secondObsoletePath, new DocumentIndex.Node(secondObsoletePath, source.matches(), source.pending(),
                source.links(), source.eTag(), source.modified(), source.hash(), source.fingerprints(),
                source.linkEvidence(), source.facts(), assessment(secondObsoletePath, "OBSOLETE", null),
                source.preferredPath()));
        var listingIndex = new DocumentIndex.Index(run, nodes, index.incoming(), index.blocked(), index.complete());
        when(documents.load(owner, implementation, run)).thenReturn(Mono.just(listingIndex));

        var firstPage = service.filesByStatus(owner, run, "obsolete", 0, 1).block();
        var secondPage = service.filesByStatus(owner, run, "OBSOLETE", 1, 1).block();

        assertThat(firstPage).isNotNull();
        assertThat(firstPage.status()).isEqualTo("OBSOLETE");
        assertThat(firstPage.totalMatching()).isEqualTo(2);
        assertThat(firstPage.returned()).isEqualTo(1);
        assertThat(firstPage.hasMore()).isTrue();
        assertThat(firstPage.files()).extracting(CollectionService.FileStatusItem::path)
                .containsExactly("s3://test/docs/file-002.docx");
        assertThat(secondPage).isNotNull();
        assertThat(secondPage.offset()).isEqualTo(1);
        assertThat(secondPage.hasMore()).isFalse();
        assertThat(secondPage.files()).extracting(CollectionService.FileStatusItem::path)
                .containsExactly(secondObsoletePath);
        verify(documents, org.mockito.Mockito.times(2)).load(owner, implementation, run);
    }

    @Test
    void filesByStatusRejectsUnknownStatusesAndDoesNotLoadCollection() {
        var service = service();

        assertThatThrownBy(() -> service.filesByStatus(owner, run, "SECRET", 0, 20).block())
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(responses, documents);
    }

    @Test
    void fileEvidenceReturnsExactFileAndItsLinksDuplicateAndSharedFragmentsWithoutDocumentContent() {
        var service = service();
        completedRun();
        when(documents.loadWithSimilarity(owner, implementation, run)).thenReturn(Mono.just(index));
        String path = "s3://test/docs/file-000.docx";

        var evidence = service.fileEvidence(owner, run, path).block();

        assertThat(evidence.metadata().path()).isEqualTo(path);
        assertThat(evidence.metadata().audit().quality()).isEqualTo("VERIFIED");
        assertThat(evidence.assessment().evidence()).isNotNull();
        assertThat(evidence.directLinks()).hasSize(1);
        assertThat(evidence.relationships()).extracting(DocumentIndex.Related::kind)
                .contains("IDENTICAL_CONTENT");
        assertThat(evidence.relationships()).extracting(DocumentIndex.Related::kind)
                .contains("SHARED_FRAGMENTS");
        assertThat(evidence.relationshipsComplete()).isTrue();
    }

    @Test
    void unknownOwnerRunAndUnknownFilePathAreRejected() {
        var service = service();
        UUID anotherOwner = UUID.randomUUID();
        UUID missingRun = UUID.randomUUID();
        when(responses.status(run, anotherOwner)).thenReturn(Mono.empty());
        when(responses.status(missingRun, owner)).thenReturn(Mono.empty());
        assertThatThrownBy(() -> service.collectionSummary(anotherOwner, run).block())
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.fileEvidence(anotherOwner, run, "s3://test/docs/file-000.docx").block())
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.collectionSummary(owner, missingRun).block())
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.fileEvidence(owner, missingRun, "s3://test/docs/file-000.docx").block())
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.filesByStatus(anotherOwner, run, "OBSOLETE", 0, 20).block())
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(documents);

        completedRun();
        when(documents.loadWithSimilarity(owner, implementation, run)).thenReturn(Mono.just(index));
        assertThatThrownBy(() -> service.fileEvidence(owner, run, "s3://test/docs/unknown.docx").block())
                .isInstanceOf(ResponseStatusException.class);
        verify(documents).loadWithSimilarity(owner, implementation, run);
    }

    @Test
    void dependencyResearchIsBoundToOwnerRunAndClampsTraversalLimits() {
        var service = service();
        completedRun();
        when(documents.load(owner, implementation, run)).thenReturn(Mono.just(index));
        String path = "s3://test/docs/file-000.docx";

        var result = service.dependencyResearch(owner, run, path, "outgoing", 99, 100).block();

        assertThat(result).isNotNull();
        assertThat(result.direction()).isEqualTo("OUTGOING");
        assertThat(result.maxDepth()).isEqualTo(5);
        assertThat(result.maxNodes()).isEqualTo(50);
        assertThat(result.paths()).singleElement().satisfies(item ->
                assertThat(item.targetPath()).isEqualTo("s3://test/docs/file-001.docx"));
        verify(documents).load(owner, implementation, run);

        UUID foreignOwner = UUID.randomUUID();
        when(responses.status(run, foreignOwner)).thenReturn(Mono.empty());
        assertThatThrownBy(() -> service.dependencyResearch(foreignOwner, run, path, "BOTH", 2, 10).block())
                .isInstanceOf(ResponseStatusException.class);
        verify(documents, org.mockito.Mockito.times(1)).load(owner, implementation, run);
    }

    @Test
    void comparisonLoadsOnlyTheAuthenticatedCompletedRunAndRejectsMissingPaths() {
        var service = service();
        completedRun();
        when(documents.loadWithSimilarity(owner, implementation, run)).thenReturn(Mono.just(index));
        String first = "s3://test/docs/file-000.docx";
        String second = "s3://test/docs/file-001.docx";

        var comparison = service.compareFiles(owner, run, first, second).block();

        assertThat(comparison).isNotNull();
        assertThat(comparison.exactBinaryDuplicate()).isTrue();
        assertThat(comparison.firstPath()).isEqualTo(first);
        assertThat(comparison.secondPath()).isEqualTo(second);
        assertThatThrownBy(() -> service.compareFiles(owner, run, first, "s3://test/missing.docx").block())
                .isInstanceOf(ResponseStatusException.class);
        verify(documents, org.mockito.Mockito.times(2)).loadWithSimilarity(owner, implementation, run);
    }

    private void completedRun() {
        when(responses.status(run, owner)).thenReturn(Mono.just(new RunStatus(run, "COMPLETED", 117, null)));
        when(responses.recommendationRun(run, owner)).thenReturn(Mono.just(new RecommendationRun(implementation, true)));
    }

    private CollectionService service() {
        var aging = mock(AgingCalculator.class);
        return new CollectionService(mock(ImplService.class), mock(KafkaTemplate.class), responses,
                JsonMapper.builder().build(), aging, mock(DocumentTemplates.class), documents);
    }

    private DocumentIndex.Index index() {
        var nodes = new LinkedHashMap<String, DocumentIndex.Node>();
        Instant now = Instant.parse("2026-11-28T00:00:00Z");
        List<String> common = List.of("p1", "p2", "p3", "p4");
        for (int i = 0; i < 117; i++) {
            String path = "s3://test/docs/file-%03d.docx".formatted(i);
            String hash = i < 2 ? "duplicate-hash" : "hash-" + i;
            Set<String> fingerprints = i == 0 || i == 2 ? Set.copyOf(common) : Set.of();
            String status = switch (i) {
                case 0 -> "ACTIVE";
                case 1 -> "COOLING";
                case 2 -> "OBSOLETE";
                default -> "INSUFFICIENT_DATA";
            };
            Assessment assessment = assessment(path, status, i == 0 ? "DETECTED" : null);
            Map<String, List<DocumentIndex.ReferenceProof>> proofs = i == 0
                    ? Map.of("s3://test/docs/file-001.docx", List.of(new DocumentIndex.ReferenceProof("file-001.docx", "DOCUMENT_LINK")))
                    : Map.of();
            Set<String> links = i == 0 ? Set.of("s3://test/docs/file-001.docx") : Set.of();
            var facts = new DocumentIndex.FileFacts("docx", 100L, now.minusSeconds(100), now.minusSeconds(50),
                    null, new DocumentIndex.Owner("owner-id", "Owner"), List.of(),
                    new DocumentIndex.AccessStatistics(i < 3 ? 1L : 0L, i == 0 ? now.minusSeconds(3600) : null,
                            now.minusSeconds(86400 * 30), now, i < 3 ? "VERIFIED" : "NOT_PROVIDED", null), hash, null);
            nodes.put(path, new DocumentIndex.Node(path, List.of(), false, links, "etag", now, hash,
                    fingerprints, proofs, facts, assessment, null));
        }
        return new DocumentIndex.Index(run, nodes, Map.of("s3://test/docs/file-001.docx",
                Set.of("s3://test/docs/file-000.docx")), Set.of(), true);
    }

    private static Assessment assessment(String path, String status, String pii) {
        Double u = switch (status) {
            case "ACTIVE" -> 0.1;
            case "COOLING" -> 0.7;
            case "OBSOLETE" -> 1.0;
            default -> null;
        };
        Double s = u == null ? null : u * 60;
        String reason = u == null ? "AUDIT_LOG_NOT_PROVIDED" : "RECENT_READ";
        var evidence = new AssessmentEvidence(u == null ? "NO_AUDIT" : "RECENT_AUDIT_READ",
                u == null ? "NOT_PROVIDED" : "VERIFIED", null, null, null,
                u == null ? null : 1L, u != null, reason, List.of(), 0, s, status,
                u == null ? List.of("AUDIT_LOG_NOT_PROVIDED") : List.of(), true, 30, 60);
        return new Assessment(path, u, 0, s, status, reason, List.of(), null, "KEEP",
                status.equals("ACTIVE") ? AgingCalculator.ResponseState.KEEP : AgingCalculator.ResponseState.WARNING,
                pii, evidence);
    }
}
