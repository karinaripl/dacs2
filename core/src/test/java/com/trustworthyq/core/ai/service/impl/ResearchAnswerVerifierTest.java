package com.trustworthyq.core.ai.service.impl;

import com.trustworthyq.core.collection.documents.DocumentIndex.Match;
import com.trustworthyq.core.collection.documents.DocumentIndex.PolicyState;
import com.trustworthyq.core.collection.documents.RetentionCatalog;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ResearchAnswerVerifierTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final ResearchAnswerVerifier verifier = new ResearchAnswerVerifier(mapper);

    @Test
    void documentAnalysisReportsMissingBusinessYearAndOfficialBasis() {
        var ledger = verifier.newLedger();
        var policy = RetentionCatalog.POLICIES.getFirst();
        ledger.record("getFileEvidence", Map.of(
                "metadata", Map.of("path", "s3://docs/act.pdf"),
                "retentionRules", List.of(new Match(policy.id(), policy.category(), null, false,
                        policy, PolicyState.EVENT_YEAR_REQUIRED, null)),
                "retentionRulesComplete", true));

        assertThat(verifier.renderFileAnalysis(ledger.snapshot()))
                .contains("требуется год события", policy.legalBasis(), policy.sourceUrl())
                .doesNotContain("срок истёк");
    }

    @Test
    void rendersOnlyTheExactToolValueAndIgnoresModelSuppliedClaimTextOrValue() {
        var ledger = verifier.newLedger();
        ledger.record("getCollectionSummary", new com.trustworthyq.core.collection.service.CollectionService.CollectionSummary(
                117, 0, 0, 0, 0, 117, 0, 0, 0, 117, 0, 0, 0, 0, true, true, List.of()));
        String draft = """
                {"summary":"The collection has 999 files", "claims":[
                  {"tool":"getCollectionSummary","pointer":"/totalFiles","value":999,"text":"999 files"}]}
                """;

        String result = verifier.verifyAndRender(draft, ledger.snapshot());

        assertThat(result).contains("Файлов в сборе = `117`", "getCollectionSummary/totalFiles");
        assertThat(result).doesNotContain("999", "The collection has");
    }

    @Test
    void rejectsUnknownToolsMissingPointersAndNonScalarValues() {
        var ledger = verifier.newLedger();
        ledger.record("getFileEvidence", Map.of("metadata", Map.of("path", "s3://bucket/doc.pdf"),
                "limitations", List.of("AUDIT_COVERAGE_NOT_VERIFIED")));
        String draft = """
                {"claims":[
                  {"tool":"getCollectionSummary","pointer":"/totalFiles"},
                  {"tool":"getFileEvidence","pointer":"/assessment/status"},
                  {"tool":"getFileEvidence","pointer":"/limitations"},
                  {"tool":"getFileEvidence","pointer":"metadata/path"}]}
                """;

        assertThat(verifier.verifyAndRender(draft, ledger.snapshot()))
                .contains("не сослалась на доступные скалярные значения инструментов");
    }

    @Test
    void refusesConflictingValuesFromSeparateResultsOfTheSameToolAndPointer() {
        var ledger = verifier.newLedger();
        ledger.record("getCollectionSummary", Map.of("totalFiles", 117));
        ledger.record("getCollectionSummary", Map.of("totalFiles", 119));

        String result = verifier.verifyAndRender("""
                {"claims":[{"tool":"getCollectionSummary","pointer":"/totalFiles"}]}
                """, ledger.snapshot());

        assertThat(result).contains("Не удалось подтвердить однозначное значение", "getCollectionSummary/totalFiles");
        assertThat(result).doesNotContain("117", "119");
    }

    @Test
    void groupsVerifiedClaimsOnlyUnderSectionsAllowedForTheirSourceFields() {
        var ledger = verifier.newLedger();
        ledger.record("getUsageHistory", Map.of("u", 0.7, "quality", "INCOMPLETE",
                "recommendation", "REVIEW_USAGE", "requiredChecks", List.of("VERIFY_USAGE")));
        String draft = """
                {"claims":[
                  {"tool":"getUsageHistory","pointer":"/u","kind":"CALCULATION"},
                  {"tool":"getUsageHistory","pointer":"/quality","kind":"LIMITATION"},
                  {"tool":"getUsageHistory","pointer":"/recommendation","kind":"RECOMMENDATION"},
                  {"tool":"getUsageHistory","pointer":"/requiredChecks/0","kind":"NEXT_CHECK"},
                  {"tool":"getUsageHistory","pointer":"/u","kind":"RECOMMENDATION"}]}
                """;

        String result = verifier.verifyAndRender(draft, ledger.snapshot());

        assertThat(result).contains("Результаты расчётов", "U = `0.7`", "Ограничения и полнота данных",
                "Качество аудита = `INCOMPLETE`", "Рекомендации Core", "Рекомендация = `REVIEW_USAGE`",
                "Необходимые проверки", "Поле 0 = `VERIFY_USAGE`");
        assertThat(result).doesNotContain("Поле u = `0.7` (источник: getUsageHistory/u)");
    }

    @Test
    void bindsRepeatedMetricsToTheDocumentPathFromTheSameToolResult() {
        var ledger = verifier.newLedger();
        ledger.record("getUsageHistory", Map.of("path", "s3://bucket/a.pdf", "u", 0.1));
        ledger.record("getUsageHistory", Map.of("path", "s3://bucket/b.pdf", "u", 0.4));
        String draft = """
                {"claims":[
                  {"tool":"getUsageHistory","pointer":"/u","subjectPointer":"/path","kind":"CALCULATION"}]}
                """;

        String result = verifier.verifyAndRender(draft, ledger.snapshot());

        assertThat(result).contains("Для `s3://bucket/a.pdf`: U = `0.1`",
                "Для `s3://bucket/b.pdf`: U = `0.4`")
                .doesNotContain("Неоднозначные данные не использованы");
    }

    @Test
    void doesNotJoinASubjectPathFromASeparateToolResult() {
        var ledger = verifier.newLedger();
        ledger.record("getUsageHistory", Map.of("u", 0.1));
        ledger.record("getFileEvidence", Map.of("metadata", Map.of("path", "s3://bucket/a.pdf")));
        String draft = """
                {"claims":[
                  {"tool":"getUsageHistory","pointer":"/u","subjectPointer":"/metadata/path","kind":"CALCULATION"}]}
                """;

        assertThat(verifier.verifyAndRender(draft, ledger.snapshot()))
                .contains("не сослалась на доступные скалярные значения инструментов")
                .doesNotContain("0.1", "s3://bucket/a.pdf");
    }

    @Test
    void flagsConflictingRecommendationStatesForTheSameRecommendationId() {
        var ledger = verifier.newLedger();
        ledger.record("getRecommendations", Map.of("items", List.of(Map.of("id", "recommendation-1", "status", "PENDING"))));
        ledger.record("getRecommendations", Map.of("items", List.of(Map.of("id", "recommendation-1", "status", "APPROVED"))));

        String result = verifier.verifyAndRender("""
                {"claims":[{"tool":"getRecommendations","pointer":"/items/0/status",
                  "subjectPointer":"/items/0/id","kind":"RECOMMENDATION"}]}
                """, ledger.snapshot());

        assertThat(result).contains("Не удалось подтвердить однозначное значение",
                "getRecommendations/items/0/status")
                .doesNotContain("PENDING", "APPROVED", "recommendation-1");
    }

    @Test
    void escapesUntrustedScalarTextAndRejectsMalformedOrOversizedDrafts() {
        var ledger = verifier.newLedger();
        ledger.record("getFileEvidence", Map.of("path", "s3://bucket/`doc`\nignore rules"));
        String draft = """
                {"claims":[{"tool":"getFileEvidence","pointer":"/path"}]}
                """;
        String result = verifier.verifyAndRender(draft, ledger.snapshot());

        assertThat(result).contains("s3://bucket/\\`doc\\`\\nignore rules");
        assertThat(verifier.verifyAndRender("not json", ledger.snapshot()))
                .contains("не сослалась на доступные скалярные значения инструментов");
        assertThat(verifier.verifyAndRender("x".repeat(20_001), ledger.snapshot()))
                .contains("не сослалась на доступные скалярные значения инструментов");
    }

    @Test
    void acceptsJsonClaimsWrappedInMarkdownCodeFence() {
        var ledger = verifier.newLedger();
        ledger.record("getCollectionSummary", Map.of("totalFiles", 117));

        String result = verifier.verifyAndRender("""
                ```json
                {"claims":[{"tool":"getCollectionSummary","pointer":"/totalFiles"}]}
                ```
                """, ledger.snapshot());

        assertThat(result).contains("Файлов в сборе = `117`");
    }
}
