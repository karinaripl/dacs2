package com.trustworthyq.core.ai.service.impl;

import com.trustworthyq.core.collection.scoring.AgingCalculator.Assessment;
import com.trustworthyq.core.collection.scoring.AgingCalculator.ResponseState;
import com.trustworthyq.core.collection.scoring.AgingCalculator.AssessmentEvidence;
import com.trustworthyq.core.collection.recommendations.Recommendation;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision;
import com.trustworthyq.core.collection.recommendations.RecommendationDecisionService;
import com.trustworthyq.core.collection.service.CollectionService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClient.ChatClientRequestSpec;
import org.springframework.ai.chat.client.ChatClient.StreamResponseSpec;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentCaptor.forClass;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class OllamaChatServiceImplTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final CollectionService collections = mock(CollectionService.class);
    private final RecommendationDecisionService recommendations = mock(RecommendationDecisionService.class);
    private final ResearchAnswerVerifier answerVerifier = new ResearchAnswerVerifier(JsonMapper.builder().build());
    private final ChatClient client = mock(ChatClient.class);

    @Test
    void everyMessageWithAnAttachedCollectionUsesConversationalModelAndScopedTools() {
        ChatClientRequestSpec request = mock(ChatClientRequestSpec.class);
        StreamResponseSpec stream = mock(StreamResponseSpec.class);
        when(client.prompt()).thenReturn(request);
        when(request.system(anyString())).thenReturn(request);
        when(request.options(org.mockito.ArgumentMatchers.<OllamaChatOptions.Builder>any())).thenReturn(request);
        when(request.messages(anyList())).thenReturn(request);
        when(request.user(anyString())).thenReturn(request);
        when(request.tools(any(Object[].class))).thenReturn(request);
        when(request.stream()).thenReturn(stream);
        when(stream.content()).thenReturn(Flux.just("{\"claims\":[{\"tool\":\"getCollectionSummary\",\"pointer\":\"/totalFiles\",\"value\":17}]}"));

        var answer = service().stream(List.of(), "а что за 17 файлов?", owner, run).collectList().block();

        assertThat(answer).hasSize(2);
        assertThat(answer.getLast()).contains("Инструменты не вернули данных для проверки");
        var systemPrompt = forClass(String.class);
        verify(request).system(systemPrompt.capture());
        assertThat(systemPrompt.getValue()).contains("План исследования", "document-analysis / Анализ документов v1.0",
                "getUsageHistory", "не более 8 вызовов инструментов", "сверяй каждое число",
                "getRecommendations", "getRecommendationDetails", "только JSON-объект",
                "Если два источника противоречат друг другу",
                "исследование остановлено по лимиту");
        verify(request).tools(any(Object[].class));
        verify(collections, never()).assess(owner, run, 0, 21);
    }

    @Test
    void collectionSummaryToolReturnsWholeCollectionStructuredResultInOwnerAndRunScope() {
        var expected = new CollectionService.CollectionSummary(117, 42_000, 0, 0, 81, 36,
                40, 12, 9, 56, 3, 7, 11, 2, true, true, List.of("UNKNOWN_USAGE_HISTORY:36"));
        when(collections.collectionSummary(owner, run)).thenReturn(Mono.just(expected));
        var scopedTools = tools();

        var result = scopedTools.getCollectionSummary();

        assertThat(result).isEqualTo(expected);
        verify(collections).collectionSummary(owner, run);
        assertThat(answerVerifier.verifyAndRender("""
                {"claims":[{"tool":"getCollectionSummary","pointer":"/totalFiles","value":999}]}
                """, scopedTools.evidenceLedger().snapshot())).contains("Файлов в сборе = `117`").doesNotContain("999");
    }

    @Test
    void filesByStatusToolReturnsExactPathsForTheCurrentOwnerAndRun() {
        var expected = new CollectionService.FilesByStatusPage("OBSOLETE", 1, 0, 1, false,
                List.of(new CollectionService.FileStatusItem("s3://test/docs/old-report.pdf", "OBSOLETE",
                        "REVIEW_FOR_ARCHIVE", "AUDIT_INACTIVITY", "VERIFIED", 0.9, 72.0,
                        List.of("OLD_MODIFICATION"), List.of())));
        when(collections.filesByStatus(owner, run, "OBSOLETE", 0, 20)).thenReturn(Mono.just(expected));

        var result = tools().getFilesByStatus("OBSOLETE", 0, 20);

        assertThat(result).isEqualTo(expected);
        verify(collections).filesByStatus(owner, run, "OBSOLETE", 0, 20);
    }

    @Test
    void fileEvidenceToolReturnsStructuredEvidenceForExactPathInAuthenticatedRun() {
        var path = "s3://test/private/report.pdf";
        var evidence = new AssessmentEvidence("NO_AUDIT", "NOT_PROVIDED", null, null, null, 0L, false,
                "AUDIT_LOG_NOT_PROVIDED", List.of(), 0, null, "INSUFFICIENT_DATA",
                List.of("AUDIT_LOG_NOT_PROVIDED"), false, 30, 60);
        var assessment = new Assessment(path, null, 0, null, "INSUFFICIENT_DATA", "AUDIT_LOG_NOT_PROVIDED",
                List.of(), null, "COLLECT_ACCESS_HISTORY", ResponseState.WARNING, null, evidence);
        var expected = new CollectionService.FileEvidence(
                new CollectionService.FileEvidenceMetadata(path, "pdf", 120L, null, null, null, null,
                        null, null, new CollectionService.AuditHistory(0L, null, null, null, "NOT_PROVIDED", null)),
                assessment, List.of(), 0, true, List.of(), 0, true, List.of(), 0, true, false, evidence.limitations());
        when(collections.fileEvidence(owner, run, path)).thenReturn(Mono.just(expected));

        var result = tools().getFileEvidence(path);

        assertThat(result).isEqualTo(expected);
        verify(collections).fileEvidence(owner, run, path);
    }

    @Test
    void fileEvidenceToolPropagatesUnknownRunOrPathInsteadOfReturningAnotherObject() {
        String path = "s3://test/missing.pdf";
        when(collections.fileEvidence(owner, run, path)).thenReturn(Mono.error(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found in collection")));

        var scopedTools = tools();
        assertThatThrownBy(() -> scopedTools.getFileEvidence(path)).isInstanceOf(ResponseStatusException.class);
        verify(collections).fileEvidence(owner, run, path);
        assertThat(answerVerifier.verifyAndRender("""
                {"claims":[{"tool":"getFileEvidence","pointer":"/metadata/path"}]}
                """, scopedTools.evidenceLedger().snapshot())).contains("не сослалась на доступные скалярные значения инструментов");
    }

    @Test
    void usageHistoryToolReturnsAuditQualityAndCalculatedUsageWithoutDocumentContent() {
        String path = "s3://test/docs/contract.pdf";
        var audit = new CollectionService.AuditHistory(4L, java.time.Instant.parse("2026-11-27T10:00:00Z"),
                java.time.Instant.parse("2026-01-01T00:00:00Z"), java.time.Instant.parse("2026-11-28T00:00:00Z"),
                "INCOMPLETE", "AUDIT_COVERAGE_DECLARED_NOT_VERIFIED");
        var evidence = new AssessmentEvidence("USAGE_EVENT", "INCOMPLETE", audit.coverageStart(), audit.coverageEnd(),
                audit.lastReadTime(), 4L, true, audit.qualityReason(), List.of(), 1, null,
                "AUDIT_INCOMPLETE", List.of("AUDIT_COVERAGE_NOT_VERIFIED"), false, 30, 60);
        var assessment = new Assessment(path, 0.8, 0.2, 48.0, "COOLING", "RECENT_READS", List.of(), null,
                "REVIEW_USAGE", ResponseState.WARNING, null, evidence);
        var file = new CollectionService.FileEvidence(new CollectionService.FileEvidenceMetadata(path, "pdf", 100L,
                null, null, null, null, null, null, audit), assessment, List.of(), 0, true, List.of(), 0, true,
                List.of(), 0, true, false, List.of("AUDIT_COVERAGE_NOT_VERIFIED"));
        when(collections.fileEvidence(owner, run, path)).thenReturn(Mono.just(file));

        var result = tools().getUsageHistory(path);

        assertThat(result.path()).isEqualTo(path);
        assertThat(result.audit()).isEqualTo(audit);
        assertThat(result.u()).isEqualTo(0.8);
        assertThat(result.s()).isEqualTo(48.0);
        assertThat(result.status()).isEqualTo("COOLING");
        assertThat(result.limitations()).contains("AUDIT_COVERAGE_NOT_VERIFIED");
        verify(collections).fileEvidence(owner, run, path);
    }

    @Test
    void usageHistoryKeepsMissingAndInconsistentAuditStatisticsUnknown() {
        String missingPath = "s3://test/docs/no-audit.pdf";
        var missing = fileEvidence(missingPath,
                new CollectionService.AuditHistory(0L, null, null, null, "NOT_PROVIDED", "AUDIT_LOG_NOT_CONFIGURED"),
                null, null, "INSUFFICIENT_DATA", "AUDIT_LOG_NOT_PROVIDED", List.of("AUDIT_LOG_NOT_PROVIDED"));
        String conflictingPath = "s3://test/docs/conflicting-audit.pdf";
        var conflicting = fileEvidence(conflictingPath,
                new CollectionService.AuditHistory(0L, java.time.Instant.parse("2026-11-27T10:00:00Z"),
                        java.time.Instant.parse("2026-01-01T00:00:00Z"), java.time.Instant.parse("2026-11-28T00:00:00Z"),
                        "INVALID", "AUDIT_EVENTS_INVALID"),
                null, null, "INSUFFICIENT_DATA", "AUDIT_READ_STATISTICS_INCONSISTENT",
                List.of("AUDIT_READ_STATISTICS_INCONSISTENT"));
        when(collections.fileEvidence(owner, run, missingPath)).thenReturn(Mono.just(missing));
        when(collections.fileEvidence(owner, run, conflictingPath)).thenReturn(Mono.just(conflicting));

        var missingResult = tools().getUsageHistory(missingPath);
        var conflictResult = tools().getUsageHistory(conflictingPath);

        assertThat(missingResult.u()).isNull();
        assertThat(missingResult.status()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(missingResult.limitations()).contains("AUDIT_LOG_NOT_PROVIDED");
        assertThat(conflictResult.u()).isNull();
        assertThat(conflictResult.evidence().auditQuality()).isEqualTo("INVALID");
        assertThat(conflictResult.usageReason()).isEqualTo("AUDIT_READ_STATISTICS_INCONSISTENT");
        assertThat(conflictResult.limitations()).contains("AUDIT_READ_STATISTICS_INCONSISTENT");
    }

    @Test
    void dependencyResearchToolUsesBoundedTraversalInAuthenticatedCollection() {
        var expected = new com.trustworthyq.core.collection.documents.DocumentIndex.DependencyResearch(
                "s3://test/a.md", "BOTH", 3, 20, 2, List.of(), true, true, false, List.of());
        when(collections.dependencyResearch(owner, run, "s3://test/a.md", "BOTH", 3, 20))
                .thenReturn(Mono.just(expected));

        var result = tools().getDependencyResearch("s3://test/a.md", "BOTH", 3, 20);

        assertThat(result).isEqualTo(expected);
        verify(collections).dependencyResearch(owner, run, "s3://test/a.md", "BOTH", 3, 20);
    }

    @Test
    void compareFilesToolDelegatesExactPathsWithinAuthenticatedRun() {
        var expected = new com.trustworthyq.core.collection.documents.DocumentIndex.DocumentComparison(
                "s3://test/a.md", "s3://test/b.md", false, "SHA-256", 2, 3, 3,
                0.5, "JACCARD_TEXT_FINGERPRINTS_V1", List.of(), true, List.of());
        when(collections.compareFiles(owner, run, "s3://test/a.md", "s3://test/b.md"))
                .thenReturn(Mono.just(expected));

        var result = tools().compareFiles("s3://test/a.md", "s3://test/b.md");

        assertThat(result).isEqualTo(expected);
        verify(collections).compareFiles(owner, run, "s3://test/a.md", "s3://test/b.md");
    }

    @Test
    void dependencyToolPropagatesServiceErrorsWithoutInventingAnEmptyGraph() {
        String path = "s3://test/missing.md";
        when(collections.dependencyResearch(owner, run, path, "OUTGOING", 2, 10))
                .thenReturn(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found")));

        assertThatThrownBy(() -> tools().getDependencyResearch(path, "OUTGOING", 2, 10))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        verify(collections).dependencyResearch(owner, run, path, "OUTGOING", 2, 10);
    }

    @Test
    void recommendationToolDelegatesBoundedTypedQueryToExistingDecisionService() {
        var expected = new Recommendation.Page(run,
                new Recommendation.Summary(1, java.util.Map.of(), null, null, null, null, 0, 0, 0,
                        new Recommendation.VolumeUncertainty(0, 0, 0)), List.of(), 7L,
                java.util.Map.of(RecommendationDecision.Status.PENDING, 4L), true);
        when(recommendations.page(owner, run, RecommendationDecision.Status.PENDING, null,
                Recommendation.Sort.SIGNIFICANCE, 5, 2)).thenReturn(Mono.just(expected));

        var result = tools().getRecommendations("PENDING", "ALL", "SIGNIFICANCE", 5, 2);

        assertThat(result).isEqualTo(expected);
        verify(recommendations).page(owner, run, RecommendationDecision.Status.PENDING, null,
                Recommendation.Sort.SIGNIFICANCE, 5, 2);
    }

    @Test
    void recommendationDetailToolRejectsMalformedIdsAndDelegatesValidIdsReadOnly() {
        assertThatThrownBy(() -> tools().getRecommendationDetails("not-a-uuid"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        UUID id = UUID.randomUUID();
        var expected = mock(Recommendation.Detail.class);
        when(recommendations.detail(owner, run, id)).thenReturn(Mono.just(expected));

        assertThat(tools().getRecommendationDetails(id.toString())).isSameAs(expected);
        verify(recommendations).detail(owner, run, id);
    }

    @Test
    void toolExecutionRejectsRepeatedCallsAndStopsAtTheConfiguredBudget() {
        var summary = new CollectionService.CollectionSummary(1, 10, 0, 0, 0, 1,
                0, 0, 0, 1, 0, 0, 0, 0, true, true, List.of());
        when(collections.collectionSummary(owner, run)).thenReturn(Mono.just(summary));
        var limitedTools = service().new ScoringTools(owner, run, recommendations, answerVerifier.newLedger(), 1);

        assertThat(limitedTools.getCollectionSummary()).isEqualTo(summary);
        assertThatThrownBy(limitedTools::getCollectionSummary)
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThatThrownBy(() -> limitedTools.getFilesByStatus("ACTIVE", 0, 10))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void usageHistoryWorkflowCombinesAuditFileEvidenceAndScoringWithVerifiableSources() {
        String path = "s3://test/contracts/contract.pdf";
        var audit = new CollectionService.AuditHistory(2L, null, null, null, "INCOMPLETE", "STREAM_INTERRUPTED");
        var file = fileEvidence(path, audit, 0.75, 62.0, "OBSOLETE", "AUDIT_READS_CONFIRMED",
                List.of("AUDIT_COVERAGE_NOT_VERIFIED"));
        when(collections.fileEvidence(owner, run, path)).thenReturn(Mono.just(file));
        when(collections.assess(owner, run, 0, 11)).thenReturn(Mono.just(List.of(file.assessment())));
        var scopedTools = tools();

        var history = scopedTools.getUsageHistory(path);
        var evidence = scopedTools.getFileEvidence(path);
        var page = scopedTools.scoreFiles(0, 10);

        assertThat(history.audit().quality()).isEqualTo("INCOMPLETE");
        assertThat(evidence.metadata().path()).isEqualTo(path);
        assertThat(page.findings()).hasSize(1);
        verify(collections, times(2)).fileEvidence(owner, run, path);
        verify(collections).assess(owner, run, 0, 11);

        String answer = answerVerifier.verifyAndRender("""
                {"claims":[
                  {"tool":"getUsageHistory","pointer":"/audit/quality","kind":"LIMITATION"},
                  {"tool":"getUsageHistory","pointer":"/audit/successfulReads","kind":"FACT"},
                  {"tool":"scoreFiles","pointer":"/findings/0/status","kind":"FACT"},
                  {"tool":"scoreFiles","pointer":"/findings/0/s","kind":"CALCULATION"},
                  {"tool":"getFileEvidence","pointer":"/metadata/path","kind":"FACT"}]}
                """, scopedTools.evidenceLedger().snapshot());

        assertThat(answer).contains("Качество аудита = `INCOMPLETE`", "Подтверждённые чтения = `2`",
                "Статус = `OBSOLETE`", "S = `62.0`", path);
        assertThat(answer).doesNotContain("AUDIT_INACTIVITY");
    }

    private OllamaChatServiceImpl.ScoringTools tools() {
        return service().new ScoringTools(owner, run, recommendations, answerVerifier.newLedger(), ResearchPlanner.MAX_TOOL_CALLS);
    }

    private OllamaChatServiceImpl service() {
        var builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(client);
        return new OllamaChatServiceImpl(builder, collections, recommendations, answerVerifier, 8192, 1024);
    }

    private static CollectionService.FileEvidence fileEvidence(String path, CollectionService.AuditHistory audit,
                                                               Double u, Double s, String status, String reason,
                                                               List<String> limitations) {
        var evidence = new AssessmentEvidence("UNVERIFIED_AUDIT_COVERAGE", audit.quality(), audit.coverageStart(),
                audit.coverageEnd(), audit.lastReadTime(), audit.successfulReads(), u != null, reason,
                List.of(), 0, s, status, limitations, false, 30, 60);
        var assessment = new Assessment(path, u, 0, s, status, reason, List.of(), null,
                "COLLECT_ACCESS_HISTORY", ResponseState.WARNING, null, evidence);
        return new CollectionService.FileEvidence(new CollectionService.FileEvidenceMetadata(path, "pdf", 10L,
                null, null, null, null, null, null, audit), assessment, List.of(), 0, true,
                List.of(), 0, true, List.of(), 0, true, false, limitations);
    }
}
