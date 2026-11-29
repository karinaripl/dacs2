package com.trustworthyq.core.ai.service.impl;

import com.trustworthyq.core.collection.documents.DocumentIndex;
import com.trustworthyq.core.collection.recommendations.Recommendation;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision;
import com.trustworthyq.core.collection.recommendations.RecommendationDecisionService;
import com.trustworthyq.core.collection.service.CollectionService;
import com.trustworthyq.core.collection.scoring.AgingCalculator.Assessment;
import com.trustworthyq.core.collection.scoring.AgingCalculator.Signal;
import com.trustworthyq.core.collection.scoring.AgingCalculator.ResponseState;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClient.ChatClientRequestSpec;
import org.springframework.ai.chat.client.ChatClient.StreamResponseSpec;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Runs every registered skill through a deterministic scripted model and real scoped tool methods. */
class ResearchSkillWorkflowTest {
    private static final String PATH = "s3://fixture/legal/contract.pdf";
    private final UUID owner = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final CollectionService collections = mock(CollectionService.class);
    private final RecommendationDecisionService recommendations = mock(RecommendationDecisionService.class);
    private final ResearchAnswerVerifier verifier = new ResearchAnswerVerifier(JsonMapper.builder().build());
    private final ChatClient client = mock(ChatClient.class);
    private final OllamaChatServiceImpl service = service();
    private final Recommendation recommendation = recommendation();
    private final Recommendation.Page recommendationPage = new Recommendation.Page(run, null,
            List.of(recommendation), null, Map.of(RecommendationDecision.Status.PENDING, 1L), false);
    private final Recommendation.Detail recommendationDetail = new Recommendation.Detail(recommendation,
            List.of(), List.of(), "basis-fingerprint", null, 1);
    private final CollectionService.FileEvidence file = fileEvidence();

    @Test
    void deterministicModelRunsAllFiveSkillWorkflowsAndVerifierRendersToolBackedResults() {
        when(collections.fileEvidence(owner, run, PATH)).thenReturn(Mono.just(file));
        when(collections.assess(owner, run, 0, 11)).thenReturn(Mono.just(List.of(file.assessment())));
        when(collections.compareFiles(owner, run, PATH, "s3://fixture/legal/contract-copy.pdf"))
                .thenReturn(Mono.just(new DocumentIndex.DocumentComparison(PATH,
                        "s3://fixture/legal/contract-copy.pdf", true, "SHA-256", 0, 0, 0,
                        null, "TEXT_FINGERPRINT_JACCARD", List.of(), false,
                        List.of("TEXT_COMPARISON_UNAVAILABLE"))));
        when(collections.dependencyResearch(owner, run, PATH, "OUTGOING", 3, 20))
                .thenReturn(Mono.just(dependencyResearch()));
        when(collections.filesByStatus(owner, run, "OBSOLETE", 0, 20))
                .thenReturn(Mono.just(new CollectionService.FilesByStatusPage("OBSOLETE", 0, 0, 0,
                        false, List.of())));
        when(collections.collectionSummary(owner, run)).thenReturn(Mono.just(new CollectionService.CollectionSummary(
                1, 4096, 0, 0, 1, 0, 1, 0, 0, 0, 0, 0, 0, 0, true, false,
                List.of("RELATIONSHIP_ANALYSIS_TRUNCATED"))));
        when(recommendations.page(eq(owner), eq(run), any(), any(), any(), anyLong(), anyInt()))
                .thenReturn(Mono.just(recommendationPage));
        when(recommendations.detail(owner, run, recommendation.id())).thenReturn(Mono.just(recommendationDetail));

        var request = mock(ChatClientRequestSpec.class);
        var stream = mock(StreamResponseSpec.class);
        var currentPrompt = new AtomicReference<String>();
        var tools = new AtomicReference<OllamaChatServiceImpl.ScoringTools>();
        when(client.prompt()).thenReturn(request);
        when(request.system(anyString())).thenReturn(request);
        when(request.options(any())).thenReturn(request);
        when(request.messages(anyList())).thenReturn(request);
        when(request.user(anyString())).thenAnswer(invocation -> {
            currentPrompt.set(invocation.getArgument(0));
            return request;
        });
        when(request.tools(any(Object[].class))).thenAnswer(invocation -> {
            Object callbackArgument = invocation.getArgument(0);
            Object[] callbacks = callbackArgument instanceof Object[] array ? array : new Object[]{callbackArgument};
            for (Object callback : callbacks) {
                if (callback instanceof OllamaChatServiceImpl.ScoringTools scopedTools) tools.set(scopedTools);
            }
            return request;
        });
        when(request.stream()).thenReturn(stream);
        when(stream.content()).thenAnswer(ignored -> Flux.just(runScript(currentPrompt.get(), tools.get())));

        Map<String, List<String>> scenarios = Map.of(
                "Проанализируй документ договора", List.of("SHA-256", PATH, "contract-copy.pdf", "AUDIT_COVERAGE_NOT_VERIFIED"),
                "Проверь историю использования и аудит", List.of("U = `0.1`", "Статус = `ACTIVE`", "Качество аудита = `INCOMPLETE`", PATH),
                "Исследуй связи документа", List.of("Подтверждённые связи", "contract-annex.pdf", "false"),
                "Какой срок хранения и можно ли архивировать?", List.of("Рекомендации Core", "NEEDS_REVIEW", "RETENTION_UNKNOWN", recommendation.id().toString()),
                "Подготовь отчёт по всему сбору", List.of("Файлов в сборе = `1`", "Рекомендации Core", "NEEDS_REVIEW", "RELATIONSHIP_ANALYSIS_TRUNCATED"));

        scenarios.forEach((prompt, expected) -> {
            List<String> response = service.stream(List.of(), prompt, owner, run).collectList().block();
            assertThat(response).isNotNull().hasSize(2);
            assertThat(response.getLast()).contains(expected.toArray(String[]::new))
                    .doesNotContain("не сослалась на доступные скалярные значения инструментов");
        });

        verify(collections).compareFiles(owner, run, PATH, "s3://fixture/legal/contract-copy.pdf");
        verify(collections, org.mockito.Mockito.times(6)).fileEvidence(owner, run, PATH);
        verify(collections).assess(owner, run, 0, 11);
        verify(collections).dependencyResearch(owner, run, PATH, "OUTGOING", 3, 20);
        verify(collections, org.mockito.Mockito.times(2)).filesByStatus(owner, run, "OBSOLETE", 0, 20);
        verify(collections).collectionSummary(owner, run);
        verify(recommendations, org.mockito.Mockito.times(2)).page(eq(owner), eq(run), any(), any(), any(), anyLong(), anyInt());
        verify(recommendations, org.mockito.Mockito.times(2)).detail(owner, run, recommendation.id());
    }

    @Test
    void allFiveSkillsKeepMissingEvidenceUnknownAndReportOnlyVerifiedLimitations() {
        var noData = noDataFileEvidence();
        when(collections.fileEvidence(owner, run, PATH)).thenReturn(Mono.just(noData));
        when(collections.dependencyResearch(owner, run, PATH, "OUTGOING", 3, 20))
                .thenReturn(Mono.just(new DocumentIndex.DependencyResearch(PATH, "OUTGOING", 3, 20, 1,
                        List.of(), false, false, false, List.of("RELATIONSHIP_ANALYSIS_TRUNCATED"))));
        when(collections.collectionSummary(owner, run)).thenReturn(Mono.just(new CollectionService.CollectionSummary(
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false, false,
                List.of("OBJECTS_UNAVAILABLE_FOR_ANALYSIS:1"))));

        var request = mock(ChatClientRequestSpec.class);
        var stream = mock(StreamResponseSpec.class);
        var currentPrompt = new AtomicReference<String>();
        var tools = new AtomicReference<OllamaChatServiceImpl.ScoringTools>();
        when(client.prompt()).thenReturn(request);
        when(request.system(anyString())).thenReturn(request);
        when(request.options(any())).thenReturn(request);
        when(request.messages(anyList())).thenReturn(request);
        when(request.user(anyString())).thenAnswer(invocation -> {
            currentPrompt.set(invocation.getArgument(0));
            return request;
        });
        when(request.tools(any(Object[].class))).thenAnswer(invocation -> {
            Object callbackArgument = invocation.getArgument(0);
            Object[] callbacks = callbackArgument instanceof Object[] array ? array : new Object[]{callbackArgument};
            for (Object callback : callbacks) {
                if (callback instanceof OllamaChatServiceImpl.ScoringTools scopedTools) tools.set(scopedTools);
            }
            return request;
        });
        when(request.stream()).thenReturn(stream);
        when(stream.content()).thenAnswer(ignored -> Flux.just(runNoDataScript(currentPrompt.get(), tools.get())));

        Map<String, String> scenarios = Map.of(
                "Проанализируй документ договора", "AUDIT_COVERAGE_NOT_VERIFIED",
                "Проверь историю использования и аудит", "Качество аудита = `INCOMPLETE`",
                "Исследуй связи документа", "RELATIONSHIP_ANALYSIS_TRUNCATED",
                "Какой срок хранения и можно ли архивировать?", "RETENTION_RULES_TRUNCATED",
                "Подготовь отчёт по всему сбору", "Файлов в сборе = `0`");

        scenarios.forEach((prompt, expected) -> {
            List<String> response = service.stream(List.of(), prompt, owner, run).collectList().block();
            assertThat(response).isNotNull().hasSize(2);
            assertThat(response.getLast()).contains(expected)
                    .doesNotContain("U = `null`", "S = `null`", "не сослалась на доступные скалярные значения инструментов");
        });
        verify(collections, org.mockito.Mockito.times(3)).fileEvidence(owner, run, PATH);
        verify(collections).dependencyResearch(owner, run, PATH, "OUTGOING", 3, 20);
        verify(collections).collectionSummary(owner, run);
    }

    @Test
    void dependencyWorkflowDoesNotChooseBetweenConflictingGraphCoverageResults() {
        when(collections.dependencyResearch(owner, run, PATH, "OUTGOING", 3, 20))
                .thenReturn(Mono.just(new DocumentIndex.DependencyResearch(PATH, "OUTGOING", 3, 20, 1,
                        List.of(), true, true, true, List.of())));
        when(collections.dependencyResearch(owner, run, PATH, "INCOMING", 3, 20))
                .thenReturn(Mono.just(new DocumentIndex.DependencyResearch(PATH, "INCOMING", 3, 20, 1,
                        List.of(), false, false, false, List.of("RELATIONSHIP_ANALYSIS_TRUNCATED"))));

        var request = mock(ChatClientRequestSpec.class);
        var stream = mock(StreamResponseSpec.class);
        var currentPrompt = new AtomicReference<String>();
        var tools = new AtomicReference<OllamaChatServiceImpl.ScoringTools>();
        when(client.prompt()).thenReturn(request);
        when(request.system(anyString())).thenReturn(request);
        when(request.options(any())).thenReturn(request);
        when(request.messages(anyList())).thenReturn(request);
        when(request.user(anyString())).thenAnswer(invocation -> {
            currentPrompt.set(invocation.getArgument(0));
            return request;
        });
        when(request.tools(any(Object[].class))).thenAnswer(invocation -> {
            Object callbackArgument = invocation.getArgument(0);
            Object[] callbacks = callbackArgument instanceof Object[] array ? array : new Object[]{callbackArgument};
            for (Object callback : callbacks) {
                if (callback instanceof OllamaChatServiceImpl.ScoringTools scopedTools) tools.set(scopedTools);
            }
            return request;
        });
        when(request.stream()).thenReturn(stream);
        when(stream.content()).thenAnswer(ignored -> {
            assertThat(currentPrompt.get()).contains("Исследуй связи");
            tools.get().getDependencyResearch(PATH, "OUTGOING", 3, 20);
            tools.get().getDependencyResearch(PATH, "INCOMING", 3, 20);
            return Flux.just(claims("""
                    {"tool":"getDependencyResearch","pointer":"/sourceGraphComplete","subjectPointer":"/sourcePath","kind":"LIMITATION"}
                    """));
        });

        List<String> response = service.stream(List.of(), "Исследуй связи документа", owner, run).collectList().block();

        assertThat(response).isNotNull().hasSize(2);
        assertThat(response.getLast()).contains("Не удалось подтвердить однозначное значение")
                .doesNotContain("sourceGraphComplete = `true`", "sourceGraphComplete = `false`");
        verify(collections).dependencyResearch(owner, run, PATH, "OUTGOING", 3, 20);
        verify(collections).dependencyResearch(owner, run, PATH, "INCOMING", 3, 20);
    }

    @Test
    void documentAnalysisRejectsConflictingComparisonResultsForTheSameDocument() {
        String firstCopy = "s3://fixture/legal/contract-copy.pdf";
        String secondCopy = "s3://fixture/legal/contract-alt.pdf";
        when(collections.compareFiles(owner, run, PATH, firstCopy)).thenReturn(Mono.just(comparison(firstCopy, true)));
        when(collections.compareFiles(owner, run, PATH, secondCopy)).thenReturn(Mono.just(comparison(secondCopy, false)));

        List<String> response = scriptedResponse("Проанализируй документ договора", (unused, tools) -> {
            tools.compareFiles(PATH, firstCopy);
            tools.compareFiles(PATH, secondCopy);
            return claims("""
                    {"tool":"compareFiles","pointer":"/exactBinaryDuplicate","subjectPointer":"/firstPath","kind":"RELATION"}
                    """);
        });

        assertUnverifiedConflict(response, "exactBinaryDuplicate = `true`", "exactBinaryDuplicate = `false`");
        verify(collections).compareFiles(owner, run, PATH, firstCopy);
        verify(collections).compareFiles(owner, run, PATH, secondCopy);
    }

    @Test
    void usageHistoryRejectsConflictingScoresForTheSameDocument() {
        var active = new Assessment(PATH, 0.1, 0.2, 6.8, "ACTIVE", "RECENT_READ", List.of(),
                null, "KEEP", ResponseState.WARNING, null, null);
        var obsolete = new Assessment(PATH, 0.4, 0.2, 27.2, "OBSOLETE", "INACTIVITY", List.of(),
                null, "REVIEW", ResponseState.WARNING, null, null);
        when(collections.assess(owner, run, 0, 11)).thenReturn(Mono.just(List.of(active)));
        when(collections.assess(owner, run, 10, 11)).thenReturn(Mono.just(List.of(obsolete)));

        List<String> response = scriptedResponse("Проверь историю использования и аудит", (unused, tools) -> {
            tools.scoreFiles(0, 10);
            tools.scoreFiles(10, 10);
            return claims("""
                    {"tool":"scoreFiles","pointer":"/findings/0/status","subjectPointer":"/findings/0/path","kind":"FACT"}
                    """);
        });

        assertUnverifiedConflict(response, "Статус = `ACTIVE`", "Статус = `OBSOLETE`");
        verify(collections).assess(owner, run, 0, 11);
        verify(collections).assess(owner, run, 10, 11);
    }

    @Test
    void retentionAnalysisRejectsConflictingRecommendationDecisions() {
        var pending = recommendationPage(RecommendationDecision.Status.PENDING);
        var approved = recommendationPage(RecommendationDecision.Status.APPROVED);
        when(recommendations.page(owner, run, RecommendationDecision.Status.PENDING, null,
                Recommendation.Sort.SIGNIFICANCE, 0, 5)).thenReturn(Mono.just(pending));
        when(recommendations.page(owner, run, RecommendationDecision.Status.APPROVED, null,
                Recommendation.Sort.SIGNIFICANCE, 0, 5)).thenReturn(Mono.just(approved));

        List<String> response = scriptedResponse("Какой срок хранения и можно ли архивировать?", (unused, tools) -> {
            tools.getRecommendations("PENDING", "ALL", "SIGNIFICANCE", 0, 5);
            tools.getRecommendations("APPROVED", "ALL", "SIGNIFICANCE", 0, 5);
            return recommendationStatusClaim();
        });

        assertUnverifiedConflict(response, "Статус = `PENDING`", "Статус = `APPROVED`");
        verify(recommendations).page(owner, run, RecommendationDecision.Status.PENDING, null,
                Recommendation.Sort.SIGNIFICANCE, 0, 5);
        verify(recommendations).page(owner, run, RecommendationDecision.Status.APPROVED, null,
                Recommendation.Sort.SIGNIFICANCE, 0, 5);
    }

    @Test
    void reportingRecommendationSkillRejectsConflictingRecommendationDecisions() {
        when(recommendations.page(owner, run, RecommendationDecision.Status.PENDING, null,
                Recommendation.Sort.SIGNIFICANCE, 0, 5))
                .thenReturn(Mono.just(recommendationPage(RecommendationDecision.Status.PENDING)));
        when(recommendations.page(owner, run, RecommendationDecision.Status.APPROVED, null,
                Recommendation.Sort.SIGNIFICANCE, 0, 5))
                .thenReturn(Mono.just(recommendationPage(RecommendationDecision.Status.APPROVED)));

        List<String> response = scriptedResponse("Подготовь отчёт по всему сбору", (unused, tools) -> {
            tools.getRecommendations("PENDING", "ALL", "SIGNIFICANCE", 0, 5);
            tools.getRecommendations("APPROVED", "ALL", "SIGNIFICANCE", 0, 5);
            return recommendationStatusClaim();
        });

        assertUnverifiedConflict(response, "Статус = `PENDING`", "Статус = `APPROVED`");
        verify(recommendations).page(owner, run, RecommendationDecision.Status.PENDING, null,
                Recommendation.Sort.SIGNIFICANCE, 0, 5);
        verify(recommendations).page(owner, run, RecommendationDecision.Status.APPROVED, null,
                Recommendation.Sort.SIGNIFICANCE, 0, 5);
    }

    @Test
    void toolErrorsDoNotBecomeEvidenceAcrossTheFiveSkillEntryPoints() {
        when(collections.fileEvidence(eq(owner), eq(run), anyString()))
                .thenReturn(Mono.error(new IllegalStateException("deterministic tool failure")));
        when(collections.collectionSummary(owner, run)).thenReturn(Mono.just(new CollectionService.CollectionSummary(
                1, 4096, 0, 0, 1, 0, 1, 0, 0, 0, 0, 0, 0, 0, true, true, List.of())));

        var request = mock(ChatClientRequestSpec.class);
        var stream = mock(StreamResponseSpec.class);
        var currentPrompt = new AtomicReference<String>();
        var tools = new AtomicReference<OllamaChatServiceImpl.ScoringTools>();
        when(client.prompt()).thenReturn(request);
        when(request.system(anyString())).thenReturn(request);
        when(request.options(any())).thenReturn(request);
        when(request.messages(anyList())).thenReturn(request);
        when(request.user(anyString())).thenAnswer(invocation -> {
            currentPrompt.set(invocation.getArgument(0));
            return request;
        });
        when(request.tools(any(Object[].class))).thenAnswer(invocation -> {
            Object callbackArgument = invocation.getArgument(0);
            Object[] callbacks = callbackArgument instanceof Object[] array ? array : new Object[]{callbackArgument};
            for (Object callback : callbacks) {
                if (callback instanceof OllamaChatServiceImpl.ScoringTools scopedTools) tools.set(scopedTools);
            }
            return request;
        });
        when(request.stream()).thenReturn(stream);
        when(stream.content()).thenAnswer(ignored -> {
            String prompt = currentPrompt.get();
            var scopedTools = tools.get();
            try {
                if (prompt.startsWith("Подготовь отчёт")) {
                    scopedTools.getCollectionSummary();
                    scopedTools.getFileEvidence(PATH);
                } else if (prompt.startsWith("Проверь историю")) {
                    scopedTools.getUsageHistory(PATH);
                } else {
                    scopedTools.getFileEvidence(PATH);
                }
            } catch (RuntimeException expectedToolFailure) {
                return Flux.just(claims("""
                        {"tool":"getFileEvidence","pointer":"/metadata/path","kind":"FACT"},
                        {"tool":"getUsageHistory","pointer":"/path","kind":"FACT"},
                        {"tool":"getCollectionSummary","pointer":"/totalFiles","kind":"FACT"}
                        """));
            }
            return Flux.just("{\"claims\":[]}");
        });

        List<String> prompts = List.of("Проанализируй документ договора", "Проверь историю использования и аудит",
                "Исследуй связи документа", "Какой срок хранения и можно ли архивировать?",
                "Подготовь отчёт по всему сбору");
        for (String prompt : prompts) {
            List<String> response = service.stream(List.of(), prompt, owner, run).collectList().block();
            assertThat(response).isNotNull().hasSize(2);
            if (prompt.startsWith("Подготовь отчёт")) {
                assertThat(response.getLast()).contains("Файлов в сборе = `1`").doesNotContain(PATH);
            } else {
                assertThat(response.getLast()).contains("Инструменты не вернули данных для проверки")
                        .doesNotContain(PATH);
            }
        }
    }

    private String runScript(String prompt, OllamaChatServiceImpl.ScoringTools tools) {
        if (prompt.contains("Проанализируй документ")) {
            tools.getFileEvidence(PATH);
            tools.compareFiles(PATH, "s3://fixture/legal/contract-copy.pdf");
            return claims("""
                    {"tool":"compareFiles","pointer":"/firstPath","subjectPointer":"/firstPath","kind":"FACT"},
                    {"tool":"compareFiles","pointer":"/secondPath","subjectPointer":"/firstPath","kind":"FACT"},
                    {"tool":"compareFiles","pointer":"/binaryHashAlgorithm","subjectPointer":"/firstPath","kind":"FACT"},
                    {"tool":"compareFiles","pointer":"/exactBinaryDuplicate","subjectPointer":"/firstPath","kind":"RELATION"},
                    {"tool":"getFileEvidence","pointer":"/limitations/0","subjectPointer":"/metadata/path","kind":"LIMITATION"}
                    """);
        }
        if (prompt.contains("историю использования")) {
            tools.getUsageHistory(PATH);
            tools.getFileEvidence(PATH);
            tools.scoreFiles(0, 10);
            return claims("""
                    {"tool":"getUsageHistory","pointer":"/u","subjectPointer":"/path","kind":"CALCULATION"},
                    {"tool":"getUsageHistory","pointer":"/audit/quality","subjectPointer":"/path","kind":"LIMITATION"},
                    {"tool":"scoreFiles","pointer":"/findings/0/status","subjectPointer":"/findings/0/path","kind":"FACT"},
                    {"tool":"scoreFiles","pointer":"/findings/0/path","subjectPointer":"/findings/0/path","kind":"FACT"}
                    """);
        }
        if (prompt.contains("Исследуй связи")) {
            tools.getFileEvidence(PATH);
            tools.getDependencyResearch(PATH, "OUTGOING", 3, 20);
            return claims("""
                    {"tool":"getDependencyResearch","pointer":"/paths/0/targetPath","subjectPointer":"/sourcePath","kind":"RELATION"},
                    {"tool":"getDependencyResearch","pointer":"/sourceGraphComplete","subjectPointer":"/sourcePath","kind":"LIMITATION"}
                    """);
        }
        if (prompt.contains("срок хранения")) {
            tools.getFileEvidence(PATH);
            tools.getFilesByStatus("OBSOLETE", 0, 20);
            tools.getRecommendations("PENDING", "ALL", "SIGNIFICANCE", 0, 20);
            tools.getRecommendationDetails(recommendation.id().toString());
            return claims("""
                    {"tool":"getRecommendationDetails","pointer":"/recommendation/eligibility","subjectPointer":"/recommendation/id","kind":"RECOMMENDATION"},
                    {"tool":"getRecommendationDetails","pointer":"/recommendation/restrictions/1","subjectPointer":"/recommendation/id","kind":"RECOMMENDATION"},
                    {"tool":"getFileEvidence","pointer":"/retentionRulesComplete","subjectPointer":"/metadata/path","kind":"LIMITATION"},
                    {"tool":"getRecommendationDetails","pointer":"/recommendation/id","subjectPointer":"/recommendation/id","kind":"FACT"}
                    """);
        }
        tools.getCollectionSummary();
        tools.getFilesByStatus("OBSOLETE", 0, 20);
        tools.getRecommendations("PENDING", "ALL", "SIGNIFICANCE", 0, 20);
        tools.getRecommendationDetails(recommendation.id().toString());
        tools.getFileEvidence(PATH);
        return claims("""
                {"tool":"getCollectionSummary","pointer":"/totalFiles","kind":"FACT"},
                {"tool":"getCollectionSummary","pointer":"/limitations/0","kind":"LIMITATION"},
                {"tool":"getRecommendationDetails","pointer":"/recommendation/eligibility","subjectPointer":"/recommendation/id","kind":"RECOMMENDATION"}
                """);
    }

    private List<String> scriptedResponse(String prompt, WorkflowScript script) {
        var request = mock(ChatClientRequestSpec.class);
        var stream = mock(StreamResponseSpec.class);
        var currentPrompt = new AtomicReference<String>();
        var tools = new AtomicReference<OllamaChatServiceImpl.ScoringTools>();
        when(client.prompt()).thenReturn(request);
        when(request.system(anyString())).thenReturn(request);
        when(request.options(any())).thenReturn(request);
        when(request.messages(anyList())).thenReturn(request);
        when(request.user(anyString())).thenAnswer(invocation -> {
            currentPrompt.set(invocation.getArgument(0));
            return request;
        });
        when(request.tools(any(Object[].class))).thenAnswer(invocation -> {
            Object callbackArgument = invocation.getArgument(0);
            Object[] callbacks = callbackArgument instanceof Object[] array ? array : new Object[]{callbackArgument};
            for (Object callback : callbacks) {
                if (callback instanceof OllamaChatServiceImpl.ScoringTools scopedTools) tools.set(scopedTools);
            }
            return request;
        });
        when(request.stream()).thenReturn(stream);
        when(stream.content()).thenAnswer(ignored -> Flux.just(script.run(currentPrompt.get(), tools.get())));
        return service.stream(List.of(), prompt, owner, run).collectList().block();
    }

    private static DocumentIndex.DocumentComparison comparison(String secondPath, boolean exactDuplicate) {
        return new DocumentIndex.DocumentComparison(PATH, secondPath, exactDuplicate, "SHA-256",
                0, 0, 0, null, "TEXT_FINGERPRINT_JACCARD", List.of(), false,
                List.of("TEXT_COMPARISON_UNAVAILABLE"));
    }

    private Recommendation.Page recommendationPage(RecommendationDecision.Status status) {
        var card = new Recommendation(recommendation.id(), recommendation.type(), recommendation.title(),
                recommendation.explanation(), recommendation.action(), recommendation.objectCount(),
                recommendation.totalBytes(), recommendation.potentialSavingsBytes(), recommendation.archiveBytes(),
                recommendation.theoreticalExcessBytes(), recommendation.executableSavingsBytes(),
                recommendation.agingScore(), recommendation.scoreRange(), recommendation.confidence(),
                recommendation.priority(), recommendation.eligibility(), recommendation.restrictions(), status,
                recommendation.finding(), recommendation.evidence(), recommendation.requiredChecks(),
                recommendation.execution(), recommendation.canApprove());
        return new Recommendation.Page(run, null, List.of(card), null, Map.of(status, 1L), false);
    }

    private static String recommendationStatusClaim() {
        return claims("""
                {"tool":"getRecommendations","pointer":"/items/0/status","subjectPointer":"/items/0/id","kind":"RECOMMENDATION"}
                """);
    }

    private static void assertUnverifiedConflict(List<String> response, String firstValue, String secondValue) {
        assertThat(response).isNotNull().hasSize(2);
        assertThat(response.getLast()).contains("Не удалось подтвердить однозначное значение")
                .doesNotContain(firstValue, secondValue);
    }

    private String runNoDataScript(String prompt, OllamaChatServiceImpl.ScoringTools tools) {
        if (prompt.contains("Проанализируй документ")) {
            tools.getFileEvidence(PATH);
            return claims("""
                    {"tool":"getFileEvidence","pointer":"/limitations/0","subjectPointer":"/metadata/path","kind":"LIMITATION"}
                    """);
        }
        if (prompt.contains("историю использования")) {
            tools.getUsageHistory(PATH);
            return claims("""
                    {"tool":"getUsageHistory","pointer":"/u","subjectPointer":"/path","kind":"CALCULATION"},
                    {"tool":"getUsageHistory","pointer":"/audit/quality","subjectPointer":"/path","kind":"LIMITATION"}
                    """);
        }
        if (prompt.contains("Исследуй связи")) {
            tools.getDependencyResearch(PATH, "OUTGOING", 3, 20);
            return claims("""
                    {"tool":"getDependencyResearch","pointer":"/paths","subjectPointer":"/sourcePath","kind":"RELATION"},
                    {"tool":"getDependencyResearch","pointer":"/limitations/0","subjectPointer":"/sourcePath","kind":"LIMITATION"}
                    """);
        }
        if (prompt.contains("срок хранения")) {
            tools.getFileEvidence(PATH);
            return claims("""
                    {"tool":"getFileEvidence","pointer":"/retentionRulesComplete","subjectPointer":"/metadata/path","kind":"LIMITATION"},
                    {"tool":"getFileEvidence","pointer":"/limitations/1","subjectPointer":"/metadata/path","kind":"LIMITATION"}
                    """);
        }
        tools.getCollectionSummary();
        return claims("""
                {"tool":"getCollectionSummary","pointer":"/totalFiles","kind":"FACT"},
                {"tool":"getCollectionSummary","pointer":"/limitations/0","kind":"LIMITATION"}
                """);
    }

    private static String claims(String content) {
        return "{\"claims\":[" + content + "]}";
    }

    @FunctionalInterface
    private interface WorkflowScript {
        String run(String prompt, OllamaChatServiceImpl.ScoringTools tools);
    }

    private OllamaChatServiceImpl service() {
        var builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(client);
        return new OllamaChatServiceImpl(builder, collections, recommendations, mock(com.trustworthyq.core.collection.pii.PiiResults.class), verifier, 8192, 1024);
    }

    private CollectionService.FileEvidence fileEvidence() {
        var audit = new CollectionService.AuditHistory(2L, Instant.parse("2026-11-28T12:00:00Z"),
                Instant.parse("2026-11-25T00:00:00Z"), Instant.parse("2026-11-28T13:00:00Z"),
                "INCOMPLETE", "AUDIT_STREAM_INTERRUPTED");
        var assessment = new Assessment(PATH, 0.1, 0.2, 6.8, "ACTIVE", "RECENT_READ_PARTIAL_AUDIT",
                List.of(new Signal("NAME_MARKER", 0.2)), null, "KEEP", ResponseState.WARNING, null, null);
        return new CollectionService.FileEvidence(new CollectionService.FileEvidenceMetadata(PATH, "pdf", 4096L,
                null, null, null, "sha256-test", null, null, audit), assessment,
                List.of(), 0, true, List.of(), 0, true, List.of(), 0, false, false,
                List.of("AUDIT_COVERAGE_NOT_VERIFIED", "RETENTION_RULES_TRUNCATED"));
    }

    private CollectionService.FileEvidence noDataFileEvidence() {
        var audit = new CollectionService.AuditHistory(0L, null, null, null,
                "INCOMPLETE", "AUDIT_COVERAGE_NOT_VERIFIED");
        var metadata = new CollectionService.FileEvidenceMetadata(PATH, "pdf", null, null, null, null,
                null, null, null, audit);
        return new CollectionService.FileEvidence(metadata, null, List.of(), 0, false, List.of(), 0, false,
                List.of(), 0, false, true, List.of("AUDIT_COVERAGE_NOT_VERIFIED", "RETENTION_RULES_TRUNCATED"));
    }

    private static DocumentIndex.DependencyResearch dependencyResearch() {
        var edge = new DocumentIndex.DependencyEdge(PATH, "s3://fixture/legal/contract-annex.pdf", "OUTGOING",
                PATH, "s3://fixture/legal/contract-annex.pdf", "DOCUMENT_REFERENCE_EXTRACTION_V1",
                List.of(new DocumentIndex.ReferenceProof("contract-annex.pdf", "DOCUMENT_LINK")));
        var path = new DocumentIndex.DependencyPath("s3://fixture/legal/contract-annex.pdf", 1, List.of(edge), false);
        return new DocumentIndex.DependencyResearch(PATH, "OUTGOING", 3, 20, 2, List.of(path),
                false, false, false, List.of("TRAVERSAL_TRUNCATED"));
    }

    private Recommendation recommendation() {
        return new Recommendation(UUID.randomUUID(), Recommendation.Type.REVIEW_REQUIRED, "Review contract evidence",
                "Audit coverage and retention rules are incomplete", "COLLECT_ACCESS_HISTORY", 1, 4096L, null, null,
                null, null, null, new Recommendation.ScoreRange(6.8, 6.8, 1),
                Recommendation.Confidence.LOW, 1, Recommendation.Eligibility.NEEDS_REVIEW,
                List.of(Recommendation.Restriction.RECENT_AUDIT_READ, Recommendation.Restriction.RETENTION_UNKNOWN),
                RecommendationDecision.Status.PENDING, Recommendation.Finding.AUDIT_COVERAGE,
                Recommendation.Evidence.PRELIMINARY,
                List.of(Recommendation.Check.VERIFY_USAGE, Recommendation.Check.VERIFY_RETENTION),
                new Recommendation.Execution(true, List.of(), List.of(Recommendation.Restriction.RECENT_AUDIT_READ,
                        Recommendation.Restriction.RETENTION_UNKNOWN), List.of()), false);
    }
}
