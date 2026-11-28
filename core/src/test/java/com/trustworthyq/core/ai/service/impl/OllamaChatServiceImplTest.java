package com.trustworthyq.core.ai.service.impl;

import com.trustworthyq.core.collection.pii.PiiResults;
import com.trustworthyq.core.collection.pii.PiiResults.Category;
import com.trustworthyq.core.collection.pii.PiiResults.File;
import com.trustworthyq.core.collection.pii.PiiResults.Filter;
import com.trustworthyq.core.collection.pii.PiiResults.Page;
import com.trustworthyq.core.collection.pii.PiiResults.Summary;
import com.trustworthyq.core.collection.recommendations.Recommendation;
import com.trustworthyq.core.collection.recommendations.Recommendation.*;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status;
import com.trustworthyq.core.collection.recommendations.RecommendationDecisionService;
import com.trustworthyq.core.collection.service.CollectionService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OllamaChatServiceImplTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final CollectionService collections = mock(CollectionService.class);
    private final RecommendationDecisionService recommendations = mock(RecommendationDecisionService.class);
    private final PiiResults piiResults = mock(PiiResults.class);
    private final ChatClient client = mock(ChatClient.class);

    @Test
    void detailedFileRequestsStayOnTheAgentToolPath() {
        assertThat(OllamaChatServiceImpl.wantsSpecificResults("Какие именно файлы можно удалить?"))
                .isTrue();
        assertThat(OllamaChatServiceImpl.wantsSpecificResults("Можно ли удалить второй экземпляр?"))
                .isTrue();
        assertThat(OllamaChatServiceImpl.wantsSpecificResults("Расскажи про первую рекомендацию"))
                .isTrue();
        assertThat(OllamaChatServiceImpl.wantsSpecificResults("Краткая сводка по рекомендациям и ПДн"))
                .isFalse();
        assertThat(OllamaChatServiceImpl.asksImmediateDeletionQuestion("Что конкретно можно удалить прямо сейчас?"))
                .isTrue();
        assertThat(OllamaChatServiceImpl.asksImmediateDeletionQuestion("Что именно найдено в этом файле?"))
                .isFalse();
        assertThat(OllamaChatServiceImpl.asksImmediateDeletionQuestion("Можно ли удалить второй экземпляр?"))
                .isFalse();
    }

    @Test
    void emptyCollectionDoesNotReportThatItsFilesAreInOrder() {
        when(collections.assess(owner, run, 0, 21)).thenReturn(Mono.just(List.of()));

        assertThat(reply()).containsExactly("В выбранном сборе нет файлов для проверки.");
        verifyNoInteractions(client);
    }

    @Test
    void recommendationToolReportsOnlyCoreFindingsAndExecutionReasons() {
        var restriction = Restriction.RETENTION_ACTIVE;
        var card = new Recommendation(UUID.randomUUID(), Type.DELETE, "Temporary candidate", "Why", "Check policy",
                1, 128L, 128L, null, 128L, 0L, null, null, Confidence.HIGH, 1, Eligibility.BLOCKED,
                List.of(restriction), Status.PENDING, Finding.EMPTY_TEMPORARY_FILE, Evidence.CONFIRMED,
                List.of(Check.VERIFY_RETENTION), new Execution(false, List.of(restriction), List.of(), List.of()), false);
        var summary = new Recommendation.Summary(1, Map.of(Type.DELETE, 1L), 128L, null, 128L, 0L,
                1, 1, 0, new VolumeUncertainty(0, 0, 0));
        var page = new Recommendation.Page(run, summary, List.of(card), null,
                Map.of(Status.PENDING, 1L, Status.APPROVED, 0L, Status.REJECTED, 0L, Status.POSTPONED, 0L), true);
        when(recommendations.page(owner, run, Status.PENDING, null, Sort.SIGNIFICANCE, 0, 8))
                .thenReturn(Mono.just(page));

        var result = tools().inspectRecommendations(0, 20);

        assertThat(result.pendingCount()).isEqualTo(1);
        assertThat(result.recommendations()).singleElement().satisfies(item -> {
            assertThat(item.type()).isEqualTo("кандидаты на устранение");
            assertThat(item.blockers()).containsExactly("действует срок хранения");
            assertThat(item.checksToDo()).containsExactly("проверить сроки хранения");
            assertThat(item.canAcceptAnalyticalProposal()).isFalse();
            assertThat(item.operationSupported()).isFalse();
        });
    }

    @Test
    void recommendationFileToolReturnsExactPathsAndPerFileRoles() {
        UUID recommendationId = UUID.randomUUID();
        var restriction = Restriction.SOURCE_DELETE_UNSUPPORTED;
        var card = new Recommendation(recommendationId, Type.REMOVE_DUPLICATES, "Проверить дубликаты", "Совпадает SHA-256",
                "Проверить экземпляры", 2, 200L, 100L, null, 100L, 0L, null, null, Confidence.HIGH, 1,
                Eligibility.UNSUPPORTED, List.of(restriction), Status.PENDING, Finding.IDENTICAL_CONTENT,
                Evidence.CONFIRMED, List.of(Check.VERIFY_RETENTION),
                new Execution(true, List.of(), List.of(), List.of(restriction)), false);
        var keeper = new Recommendation.ObjectFacts("file:///docs/copy-a.txt", 100L, "a".repeat(64), null,
                null, null, null, 0.1, null, null, null, List.of(), null, RetentionStatus.UNKNOWN,
                null, Role.KEEP, "Равноценные копии", null, List.of(), null,
                new DependencyAnalysis(false, DependencyCoverage.UNKNOWN));
        var candidate = new Recommendation.ObjectFacts("file:///docs/copy-b.txt", 100L, "a".repeat(64), null,
                null, null, null, 0.1, null, null, null, List.of(), null, RetentionStatus.UNKNOWN,
                null, Role.REMOVAL_CANDIDATE, "Совпадает с сохраняемым экземпляром", Eligibility.UNSUPPORTED,
                List.of(restriction), null, new DependencyAnalysis(false, DependencyCoverage.UNKNOWN));
        when(recommendations.detail(owner, run, recommendationId)).thenReturn(Mono.just(
                new Recommendation.Detail(card, List.of(keeper, candidate), List.of(), "fingerprint", null, 2)));

        var result = tools().inspectRecommendationFiles(recommendationId.toString(), 0, 10);

        assertThat(result.files()).hasSize(2);
        assertThat(result.files().getFirst().role()).isEqualTo("сохраняемый экземпляр");
        assertThat(result.files().getLast().path()).isEqualTo("file:///docs/copy-b.txt");
        assertThat(result.files().getLast().role()).isEqualTo("кандидат на устранение избыточности");
        assertThat(result.files().getLast().restrictions()).containsExactly("удаление через DACS для источника не поддерживается");
        assertThat(result.unsupportedReasons()).containsExactly("удаление через DACS для источника не поддерживается");
    }

    @Test
    void piiToolReturnsCategoriesWithoutDetectedValues() {
        when(piiResults.summary(owner, run)).thenReturn(Mono.just(new Summary(3, 1, 1,
                Map.of("DETECTED", 1L, "REVIEW_REQUIRED", 0L, "NOT_DETECTED", 1L, "NOT_SCANNED", 1L,
                        "PARTIAL", 0L, "UNSUPPORTED", 0L, "ERROR", 0L))));
        when(piiResults.files(owner, run, Filter.FINDINGS, null, 0, 5)).thenReturn(Mono.just(
                new Page(List.of(new File("document.txt", "/data/document.txt", "DETECTED", List.of("SNILS"),
                        List.of("SNILS"), true, "test", "UNKNOWN", null)), null)));

        var result = tools().inspectPii(0, 20);

        assertThat(result.totalFiles()).isEqualTo(3);
        assertThat(result.partiallyScanned()).isEqualTo(1);
        assertThat(result.notChecked()).isEqualTo(1);
        assertThat(result.findings()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo("найдены совпадения");
            assertThat(item.categories()).containsExactly("номер СНИЛС");
            assertThat(item.path()).isEqualTo("/data/document.txt");
        });
    }

    @Test
    void overviewUsesExactCoreCountersAndExplainsPiiCoverage() {
        var summary = new Recommendation.Summary(20, Map.of(
                Type.REMOVE_DUPLICATES, 8L, Type.REVIEW_SIMILAR_FILES, 3L,
                Type.REVIEW_REQUIRED, 9L, Type.DELETE, 0L, Type.ARCHIVE, 0L),
                4096L, null, 0L, 0L, 20, 20, 0, new VolumeUncertainty(0, 0, 0));
        var page = new Recommendation.Page(run, summary, List.of(), null,
                Map.of(Status.PENDING, 20L, Status.APPROVED, 0L, Status.REJECTED, 0L, Status.POSTPONED, 0L), true);
        when(recommendations.page(owner, run, Status.PENDING, null, Sort.SIGNIFICANCE, 0, 8))
                .thenReturn(Mono.just(page));
        when(piiResults.summary(owner, run)).thenReturn(Mono.just(new Summary(117, 0, 62,
                Map.of("DETECTED", 1L, "REVIEW_REQUIRED", 0L, "NOT_DETECTED", 54L,
                        "NOT_SCANNED", 0L, "PARTIAL", 0L, "UNSUPPORTED", 62L, "ERROR", 0L))));
        when(piiResults.files(owner, run, Filter.FINDINGS, null, 0, 5)).thenReturn(Mono.just(
                new Page(List.of(new File("pii.txt", "/data/pii.txt", "DETECTED", List.of("SNILS"),
                        List.of("SNILS"), true, "test", "UNKNOWN", null)), null)));

        var response = service().stream(List.of(),
                "Кратко проанализируй сбор: рекомендации, удаление и персональные данные",
                owner, run).collectList().block(Duration.ofSeconds(2));
        String answer = String.join("", response);

        assertThat(answer).contains("проверка точных дубликатов — 8", "проверка похожих документов — 3",
                "требуется дополнительная проверка — 9", "полностью проверено — 55", "совпадений нет у 54",
                "не проверено или формат не поддержан — 62", "/data/pii.txt — номер СНИЛС",
                "Надёжно подтвердить отсутствие персональных данных во всей коллекции нельзя");
        assertThat(answer).doesNotContain("Проверенные файлы в порядке", "123-456-789 00");
        verifyNoInteractions(client);
    }

    @Test
    void immediateDeletionQuestionUsesExactCorePathsAndRestrictionsWithoutLlm() {
        UUID recommendationId = UUID.randomUUID();
        var unsupported = Restriction.SOURCE_DELETE_UNSUPPORTED;
        var card = new Recommendation(recommendationId, Type.REMOVE_DUPLICATES, "Точные дубликаты", "Совпадает SHA-256",
                "Проверить экземпляры", 2, 200L, 100L, null, 100L, 0L, null, null, Confidence.HIGH, 1,
                Eligibility.UNSUPPORTED, List.of(unsupported), Status.PENDING, Finding.IDENTICAL_CONTENT,
                Evidence.CONFIRMED, List.of(Check.VERIFY_RETENTION),
                new Execution(true, List.of(), List.of(), List.of(unsupported)), false);
        var summary = new Recommendation.Summary(1, Map.of(Type.REMOVE_DUPLICATES, 1L, Type.DELETE, 0L),
                100L, null, 100L, 0L, 0, 0, 1, new VolumeUncertainty(0, 0, 0));
        var page = new Recommendation.Page(run, summary, List.of(card), null,
                Map.of(Status.PENDING, 1L, Status.APPROVED, 0L, Status.REJECTED, 0L, Status.POSTPONED, 0L), true);
        UUID approvedId = UUID.randomUUID();
        var approvedCard = new Recommendation(approvedId, Type.DELETE, "Одобренный временный файл", "Старая дата",
                "Проверить назначение", 1, 50L, 50L, null, 50L, 0L, null, null, Confidence.MEDIUM, 2,
                Eligibility.UNSUPPORTED, List.of(unsupported), Status.APPROVED, Finding.EMPTY_TEMPORARY_FILE,
                Evidence.CONFIRMED, List.of(Check.VERIFY_RETENTION),
                new Execution(true, List.of(), List.of(), List.of(unsupported)), false);
        var approvedSummary = new Recommendation.Summary(1, Map.of(Type.DELETE, 1L), 50L, null, 50L, 0L,
                0, 0, 1, new VolumeUncertainty(0, 0, 0));
        var approvedPage = new Recommendation.Page(run, approvedSummary, List.of(approvedCard), null,
                Map.of(Status.PENDING, 0L, Status.APPROVED, 1L, Status.REJECTED, 0L, Status.POSTPONED, 0L), true);
        var keeper = new Recommendation.ObjectFacts("file:///docs/copy-a.txt", 100L, "a".repeat(64), null,
                null, null, 0.1, 0.0, null, null, null, List.of(), null, RetentionStatus.UNKNOWN,
                null, Role.KEEP, "Сохраняемый экземпляр", null, List.of(), null,
                new DependencyAnalysis(false, DependencyCoverage.UNKNOWN));
        var candidate = new Recommendation.ObjectFacts("file:///docs/copy-b.txt", 100L, "a".repeat(64), null,
                null, null, 0.1, 0.0, null, null, null, List.of(), null, RetentionStatus.UNKNOWN,
                null, Role.REMOVAL_CANDIDATE, "Точный дубликат", Eligibility.UNSUPPORTED,
                List.of(unsupported), null, new DependencyAnalysis(false, DependencyCoverage.UNKNOWN));
        when(recommendations.page(owner, run, Status.PENDING, null, Sort.SIGNIFICANCE, 0, 100))
                .thenReturn(Mono.just(page));
        when(recommendations.page(owner, run, Status.APPROVED, null, Sort.SIGNIFICANCE, 0, 100))
                .thenReturn(Mono.just(approvedPage));
        when(recommendations.detail(owner, run, recommendationId)).thenReturn(Mono.just(
                new Recommendation.Detail(card, List.of(keeper, candidate), List.of(), "fingerprint", null, 2)));
        var approvedObject = new Recommendation.ObjectFacts("file:///tmp/approved.tmp", 50L, "b".repeat(64), null,
                null, null, 0.1, 0.0, null, null, null, List.of(), null, RetentionStatus.UNKNOWN,
                null, Role.REMOVAL_CANDIDATE, "Временный файл", Eligibility.UNSUPPORTED,
                List.of(unsupported), null, new DependencyAnalysis(false, DependencyCoverage.UNKNOWN));
        when(recommendations.detail(owner, run, approvedId)).thenReturn(Mono.just(
                new Recommendation.Detail(approvedCard, List.of(approvedObject), List.of(), "fingerprint", null, 2)));

        String answer = String.join("", service().stream(List.of(), "Что конкретно можно удалить прямо сейчас?", owner, run)
                .collectList().block(Duration.ofSeconds(2)));

        assertThat(answer).contains("В рекомендациях — 2 карточки кандидатов", "file:///docs/copy-a.txt — оставить",
                "file:///docs/copy-b.txt — кандидат на устранение избыточности",
                "file:///tmp/approved.tmp", "Согласие сохранено",
                "удаление через DACS для источника не поддерживается",
                "Технически исполнимая экономия: 0 Б", "Этот ответ не запускает удаление");
        assertThat(answer).doesNotContain("можно безопасно удалить");
        verifyNoInteractions(client);
    }

    private OllamaChatServiceImpl.ScoringTools tools() {
        return service().new ScoringTools(owner, run);
    }

    private OllamaChatServiceImpl service() {
        var builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(client);
        return new OllamaChatServiceImpl(builder, collections, recommendations, piiResults, 8192, 1024);
    }

    private List<String> reply() {
        return service().stream(List.of(), "Проверь файлы", owner, run).collectList().block(Duration.ofSeconds(2));
    }
}
