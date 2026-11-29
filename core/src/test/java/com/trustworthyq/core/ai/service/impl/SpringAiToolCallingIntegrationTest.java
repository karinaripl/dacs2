package com.trustworthyq.core.ai.service.impl;

import com.trustworthyq.core.collection.recommendations.RecommendationDecisionService;
import com.trustworthyq.core.collection.service.CollectionService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Exercises Spring AI's real ChatClient/tool-calling loop with a deterministic local fake model. */
class SpringAiToolCallingIntegrationTest {
    @Test
    void retriesMalformedFinalAnswerAgainstRecordedEvidenceWithoutRepeatingToolCalls() {
        UUID owner = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        var collections = mock(CollectionService.class);
        when(collections.collectionSummary(owner, run)).thenReturn(reactor.core.publisher.Mono.just(
                new CollectionService.CollectionSummary(117, 0, 0, 0, 0, 117, 0, 0, 0, 117,
                        0, 0, 0, 0, true, true, List.of())));

        var model = mock(ChatModel.class);
        var calls = new AtomicInteger();
        var repairPrompt = new AtomicReference<String>();
        when(model.getOptions()).thenReturn(OllamaChatOptions.builder().build());
        when(model.stream(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            int call = calls.incrementAndGet();
            if (call == 1) {
                return Flux.just(new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                        .toolCalls(List.of(new AssistantMessage.ToolCall("summary-call", "function",
                                "getCollectionSummary", "{}")))
                        .build()))));
            }
            if (call == 2) return Flux.just(new ChatResponse(List.of(new Generation(
                    new AssistantMessage("Ответ: в сборе 117 файлов.")))));
            repairPrompt.set(prompt.getUserMessage().getText());
            return Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("""
                    ```json
                    {"claims":[{"tool":"getCollectionSummary","pointer":"/totalFiles","kind":"FACT"}]}
                    ```
                    """)))));
        });

        var service = new OllamaChatServiceImpl(ChatClient.builder(model), collections,
                mock(RecommendationDecisionService.class), mock(com.trustworthyq.core.collection.pii.PiiResults.class), new ResearchAnswerVerifier(JsonMapper.builder().build()),
                8192, 1024);
        List<String> response = service.stream(List.of(), "Проанализируй сбор", owner, run)
                .collectList().block();

        assertThat(response).isNotNull().hasSize(2);
        assertThat(response.getLast()).contains("Файлов в сборе = `117`")
                .doesNotContain("Ответ: в сборе 117 файлов");
        assertThat(calls).hasValue(3);
        assertThat(repairPrompt.get()).contains("Вопрос пользователя: Проанализируй сбор",
                "getCollectionSummary", "/totalFiles", "117");
        verify(collections).collectionSummary(owner, run);
    }

    @Test
    void modelToolCallRunsTheScopedMethodAndItsResultIsVerifiedBeforeRendering() {
        UUID owner = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        var collections = mock(CollectionService.class);
        when(collections.collectionSummary(owner, run)).thenReturn(reactor.core.publisher.Mono.just(
                new CollectionService.CollectionSummary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                        0, 0, 0, 0, false, false, List.of("OBJECTS_UNAVAILABLE_FOR_ANALYSIS:1"))));
        when(collections.filesByStatus(owner, run, "OBSOLETE", 0, 5)).thenReturn(reactor.core.publisher.Mono.just(
                new CollectionService.FilesByStatusPage("OBSOLETE", 0, 0, 0, false, List.of())));

        var model = mock(ChatModel.class);
        var requests = new AtomicInteger();
        var toolResponseWasReturned = new AtomicReference<Boolean>(false);
        when(model.getOptions()).thenReturn(OllamaChatOptions.builder().build());
        when(model.stream(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            if (requests.incrementAndGet() == 1) {
                return Flux.just(new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                        .toolCalls(List.of(new AssistantMessage.ToolCall("summary-call", "function",
                                "getCollectionSummary", "{}")))
                        .build()))));
            }
            toolResponseWasReturned.set(toolResponseWasReturned.get()
                    || prompt.getInstructions().stream().anyMatch(ToolResponseMessage.class::isInstance));
            if (requests.get() == 2) {
                return Flux.just(new ChatResponse(List.of(new Generation(AssistantMessage.builder()
                        .toolCalls(List.of(new AssistantMessage.ToolCall("status-call", "function",
                                "getFilesByStatus", "{\"status\":\"OBSOLETE\",\"offset\":0,\"limit\":5}")))
                        .build()))));
            }
            return Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("""
                    {"claims":[
                      {"tool":"getCollectionSummary","pointer":"/totalFiles","kind":"FACT"},
                      {"tool":"getFilesByStatus","pointer":"/totalMatching","kind":"FACT"},
                      {"tool":"getCollectionSummary","pointer":"/limitations/0","kind":"LIMITATION"}
                    ]}
                    """)))));
        });

        var service = new OllamaChatServiceImpl(ChatClient.builder(model), collections,
                mock(RecommendationDecisionService.class), mock(com.trustworthyq.core.collection.pii.PiiResults.class), new ResearchAnswerVerifier(JsonMapper.builder().build()),
                8192, 1024);
        List<String> response = service.stream(List.of(), "Подготовь отчёт по всему сбору", owner, run)
                .collectList().block();

        assertThat(response).isNotNull().hasSize(2);
        assertThat(response.getLast()).contains("Файлов в сборе = `0`", "Всего совпадений = `0`",
                "OBJECTS_UNAVAILABLE_FOR_ANALYSIS:1");
        assertThat(requests).hasValue(3);
        assertThat(toolResponseWasReturned).hasValue(true);
        verify(collections).collectionSummary(owner, run);
        verify(collections).filesByStatus(owner, run, "OBSOLETE", 0, 5);
    }

    @Test
    void frameworkToolCallingLoopInvokesARelevantToolForEachSkill() {
        UUID owner = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        String path = "s3://fixture/legal/contract.pdf";
        UUID recommendationId = UUID.randomUUID();
        var collections = mock(CollectionService.class);
        var audit = new CollectionService.AuditHistory(0L, null, null, null,
                "INCOMPLETE", "AUDIT_COVERAGE_NOT_VERIFIED");
        var file = new CollectionService.FileEvidence(
                new CollectionService.FileEvidenceMetadata(path, "pdf", 100L, null, null, null,
                        null, null, null, audit),
                null, List.of(), 0, false, List.of(), 0, false, List.of(), 0, false, true,
                List.of("AUDIT_COVERAGE_NOT_VERIFIED"));
        when(collections.fileEvidence(owner, run, path)).thenReturn(reactor.core.publisher.Mono.just(file));
        when(collections.dependencyResearch(owner, run, path, "OUTGOING", 3, 20))
                .thenReturn(reactor.core.publisher.Mono.just(new com.trustworthyq.core.collection.documents.DocumentIndex.DependencyResearch(
                        path, "OUTGOING", 3, 20, 1, List.of(), false, false, false,
                        List.of("RELATIONSHIP_ANALYSIS_TRUNCATED"))));
        when(collections.collectionSummary(owner, run)).thenReturn(reactor.core.publisher.Mono.just(
                new CollectionService.CollectionSummary(1, 100, 0, 0, 0, 1, 0, 0, 0, 1,
                        0, 0, 0, 0, true, false, List.of("UNKNOWN_USAGE_HISTORY:1"))));
        var recommendation = new com.trustworthyq.core.collection.recommendations.Recommendation(
                recommendationId,
                com.trustworthyq.core.collection.recommendations.Recommendation.Type.REVIEW_REQUIRED,
                "Review retention evidence", "Retention rules are incomplete", "VERIFY_RETENTION",
                1, 100L, null, null, null, null, 20.0,
                new com.trustworthyq.core.collection.recommendations.Recommendation.ScoreRange(20, 20, 1),
                com.trustworthyq.core.collection.recommendations.Recommendation.Confidence.LOW, 1,
                com.trustworthyq.core.collection.recommendations.Recommendation.Eligibility.NEEDS_REVIEW,
                List.of(com.trustworthyq.core.collection.recommendations.Recommendation.Restriction.RETENTION_UNKNOWN),
                com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status.PENDING,
                com.trustworthyq.core.collection.recommendations.Recommendation.Finding.AUDIT_COVERAGE,
                com.trustworthyq.core.collection.recommendations.Recommendation.Evidence.PRELIMINARY,
                List.of(com.trustworthyq.core.collection.recommendations.Recommendation.Check.VERIFY_RETENTION),
                new com.trustworthyq.core.collection.recommendations.Recommendation.Execution(true, List.of(), List.of(), List.of()),
                false);
        var page = new com.trustworthyq.core.collection.recommendations.Recommendation.Page(run, null,
                List.of(recommendation), null,
                Map.of(com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status.PENDING, 1L), false);
        var recommendationService = mock(RecommendationDecisionService.class);
        when(recommendationService.page(eq(owner), eq(run),
                eq(com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status.PENDING),
                eq(null), eq(com.trustworthyq.core.collection.recommendations.Recommendation.Sort.SIGNIFICANCE),
                eq(0L), eq(5))).thenReturn(reactor.core.publisher.Mono.just(page));

        var model = mock(ChatModel.class);
        when(model.getOptions()).thenReturn(OllamaChatOptions.builder().build());
        var currentUser = new AtomicReference<String>();
        var callsInCurrentTurn = new AtomicInteger();
        var toolResponseSeen = new AtomicReference<>(false);
        var modelCalls = new AtomicInteger();
        when(model.stream(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt modelPrompt = invocation.getArgument(0);
            String userPrompt = modelPrompt.getUserMessage().getText();
            if (!userPrompt.equals(currentUser.get())) {
                currentUser.set(userPrompt);
                callsInCurrentTurn.set(0);
            }
            modelCalls.incrementAndGet();
            boolean sawToolResponse = modelPrompt.getInstructions().stream().anyMatch(ToolResponseMessage.class::isInstance);
            toolResponseSeen.set(toolResponseSeen.get() || sawToolResponse);
            int call = callsInCurrentTurn.incrementAndGet();
            if (call == 1) return Flux.just(toolCallFor(userPrompt, path));
            return Flux.just(answerFor(userPrompt, path));
        });

        var service = new OllamaChatServiceImpl(ChatClient.builder(model), collections, recommendationService,
                mock(com.trustworthyq.core.collection.pii.PiiResults.class), new ResearchAnswerVerifier(JsonMapper.builder().build()), 8192, 1024);
        Map<String, String> expected = Map.of(
                "Проанализируй документ договора", "Путь = `" + path + "`",
                "Проверь историю использования и аудит", "Качество аудита = `INCOMPLETE`",
                "Исследуй связи документа", "RELATIONSHIP_ANALYSIS_TRUNCATED",
                "Какой срок хранения и можно ли архивировать?", "Review retention evidence",
                "Подготовь отчёт по всему сбору", "Файлов в сборе = `1`");

        expected.forEach((prompt, value) -> {
            List<String> response = service.stream(List.of(), prompt, owner, run).collectList().block();
            assertThat(response).isNotNull().hasSize(2);
            assertThat(response.getLast()).contains(value);
        });

        assertThat(modelCalls).hasValue(10);
        assertThat(toolResponseSeen).hasValue(true);
        verify(collections, org.mockito.Mockito.times(2)).fileEvidence(owner, run, path);
        verify(collections).dependencyResearch(owner, run, path, "OUTGOING", 3, 20);
        verify(collections).collectionSummary(owner, run);
        verify(recommendationService).page(eq(owner), eq(run),
                eq(com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status.PENDING),
                eq(null), eq(com.trustworthyq.core.collection.recommendations.Recommendation.Sort.SIGNIFICANCE),
                eq(0L), eq(5));
    }

    private static ChatResponse toolCallFor(String prompt, String path) {
        var call = switch (prompt) {
            case String value when value.contains("Проанализируй документ") -> new AssistantMessage.ToolCall(
                    "document-call", "function", "getFileEvidence", "{\"path\":\"" + path + "\"}");
            case String value when value.contains("историю использования") -> new AssistantMessage.ToolCall(
                    "usage-call", "function", "getUsageHistory", "{\"path\":\"" + path + "\"}");
            case String value when value.contains("Исследуй связи") -> new AssistantMessage.ToolCall(
                    "dependency-call", "function", "getDependencyResearch",
                    "{\"path\":\"" + path + "\",\"direction\":\"OUTGOING\",\"maxDepth\":3,\"maxNodes\":20}");
            case String value when value.contains("срок хранения") -> new AssistantMessage.ToolCall(
                    "retention-call", "function", "getRecommendations",
                    "{\"status\":\"PENDING\",\"type\":\"ALL\",\"sort\":\"SIGNIFICANCE\",\"offset\":0,\"limit\":5}");
            default -> new AssistantMessage.ToolCall("report-call", "function", "getCollectionSummary", "{}");
        };
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().toolCalls(List.of(call)).build())));
    }

    private static ChatResponse answerFor(String prompt, String path) {
        String draft = switch (prompt) {
            case String value when value.contains("Проанализируй документ") -> """
                    {"claims":[{"tool":"getFileEvidence","pointer":"/metadata/path","subjectPointer":"/metadata/path","kind":"FACT"}]}
                    """;
            case String value when value.contains("историю использования") -> """
                    {"claims":[{"tool":"getUsageHistory","pointer":"/audit/quality","subjectPointer":"/path","kind":"LIMITATION"}]}
                    """;
            case String value when value.contains("Исследуй связи") -> """
                    {"claims":[{"tool":"getDependencyResearch","pointer":"/limitations/0","subjectPointer":"/sourcePath","kind":"LIMITATION"}]}
                    """;
            case String value when value.contains("срок хранения") -> """
                    {"claims":[{"tool":"getRecommendations","pointer":"/items/0/title","subjectPointer":"/items/0/id","kind":"RECOMMENDATION"}]}
                    """;
            default -> """
                    {"claims":[{"tool":"getCollectionSummary","pointer":"/totalFiles","kind":"FACT"}]}
                    """;
        };
        return new ChatResponse(List.of(new Generation(new AssistantMessage(draft))));
    }
}
