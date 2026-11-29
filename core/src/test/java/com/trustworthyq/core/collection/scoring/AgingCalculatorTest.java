package com.trustworthyq.core.collection.scoring;

import com.trustworthyq.core.collection.repository.AgentResponseRepository.ScoringObject;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class AgingCalculatorTest {
    private static final Instant AS_OF = Instant.parse("2026-11-19T00:00:00Z");
    private final AgingCalculator calculator = new AgingCalculator(new AgingRules(
            30, 90, 180, 1, 0.1, 0.7, 1, 3, 32, 0.35, 0.15, 0.15, 0.20, 0.10, 0.05,
            30, 60, List.of("copy"), List.of("archive")));
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void doesNotInferInactivityFromZeroReadsWithoutCoverage() {
        var result = assess("""
                {"accessStatistics":{"successfulReads":0}}
                """);
        assertThat(result.u()).isNull();
        assertThat(result.s()).isNull();
        assertThat(result.status()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(result.responseState()).isEqualTo(AgingCalculator.ResponseState.WARNING);
    }

    @Test
    void explainsWeightsForAnUnusedDuplicate() {
        var result = assess("""
                {"path":"s3://docs/archive/report_copy.txt","sizeBytes":10,
                 "accessStatistics":{"successfulReads":0,"coverageStart":"2026-01-01T00:00:00Z",
                                     "coverageEnd":"2026-11-19T00:00:00Z","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """);
        assertThat(result.u()).isEqualTo(1.0);
        assertThat(result.b()).isCloseTo(0.70, within(0.00001));
        assertThat(result.s()).isCloseTo(88.0, within(0.00001));
        assertThat(result.status()).isEqualTo("OBSOLETE");
        assertThat(result.responseState()).isEqualTo(AgingCalculator.ResponseState.ARCHIVE_CONFIRMATION_REQUIRED);
        assertThat(result.signals()).extracting(AgingCalculator.Signal::rule)
                .containsExactly("NEWER_EXACT_DUPLICATE", "NAME_MARKER", "FOLDER_MARKER", "SMALL_FILE");
        assertThat(result.evidence().usageKnown()).isTrue();
        assertThat(result.evidence().auditQuality()).isEqualTo("VERIFIED");
        assertThat(result.evidence().b()).isEqualTo(result.b());
        assertThat(result.evidence().s()).isEqualTo(result.s());
        assertThat(result.evidence().status()).isEqualTo(result.status());
        assertThat(result.evidence().trace().schemaVersion()).isEqualTo(1);
        assertThat(result.evidence().trace().metrics()).extracting(AgingCalculator.MetricTrace::metric)
                .containsExactly("U", "B", "S");
        assertThat(result.evidence().trace().metrics().get(2).result()).isEqualTo(result.s());
    }

    @Test
    void traceRecordsAppliedAndNonAppliedRotRulesWithObjectProvenance() throws Exception {
        var result = calculator.assess(new ScoringObject(mapper.readTree("""
                {"path":"s3://docs/report.txt","sourceVersionId":"version-42","sha256":"same-hash","ownerActive":true,"sizeBytes":4096,
                 "modificationTime":"2026-11-01T00:00:00Z",
                 "accessStatistics":{"successfulReads":1,"lastReadTime":"2026-11-01T00:00:00Z",
                   "coverageStart":"2026-10-01T00:00:00Z","coverageEnd":"2026-11-19T00:00:00Z",
                   "quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE",
                   "evidenceIds":["sha256:audit-record"],"lastReadEvidenceId":"sha256:audit-record",
                   "evidenceIdsTruncated":true}}
                """), AS_OF, false, null));
        var rot = result.evidence().trace().metrics().get(1);

        assertThat(rot.rules()).hasSize(6).allSatisfy(rule -> assertThat(rule.applied()).isFalse());
        assertThat(rot.rules()).extracting(AgingCalculator.RuleTrace::ruleId).containsExactly(
                "NEWER_EXACT_DUPLICATE", "NAME_MARKER", "FOLDER_MARKER", "INACTIVE_OWNER",
                "OLD_MODIFICATION", "SMALL_FILE");
        assertThat(rot.inputs()).filteredOn(fact -> !"newer-exact-duplicate".equals(fact.id())).allSatisfy(fact -> {
            assertThat(fact.source()).isEqualTo("OBJECT_METADATA:s3://docs/report.txt#S3_VERSION:s3://docs/report.txt:version-42");
            assertThat(fact.evidenceIds()).containsExactly("S3_VERSION:s3://docs/report.txt:version-42");
        });
        assertThat(rot.inputs()).filteredOn(fact -> "newer-exact-duplicate".equals(fact.id()))
                .singleElement().satisfies(fact -> {
                    assertThat(fact.value()).isEqualTo("false");
                    assertThat(fact.confidence()).isEqualTo(AgingCalculator.ConfidenceState.CONFIRMED);
                    assertThat(fact.evidenceIds()).containsExactly("COLLECTION_HASH_GROUP:same-hash");
                });
        assertThat(result.evidence().trace().metrics().getFirst().inputs())
                .allSatisfy(fact -> assertThat(fact.source()).isEqualTo("S3_AUDIT_LOG:s3://docs/report.txt"));
        assertThat(result.evidence().trace().metrics().getFirst().inputs())
                .filteredOn(fact -> "audit-quality".equals(fact.id()))
                .singleElement().satisfies(fact -> {
                    assertThat(fact.evidenceIds()).containsExactly("S3_AUDIT_EVENT_SHA256:s3://docs/report.txt:sha256:audit-record");
                    assertThat(fact.evidenceIdsTruncated()).isTrue();
                });
        assertThat(result.evidence().trace().metrics().getFirst().inputs())
                .filteredOn(fact -> "last-read-time".equals(fact.id()))
                .singleElement().satisfies(fact -> assertThat(fact.evidenceIds())
                        .containsExactly("S3_AUDIT_EVENT:s3://docs/report.txt:sha256:audit-record"));
    }

    @Test
    void negativeFileSizeDoesNotContributeSmallFileSignalAndIsMarkedInvalid() throws Exception {
        var result = calculator.assess(new ScoringObject(mapper.readTree("""
                {"path":"s3://docs/report.txt","sizeBytes":-1,
                 "accessStatistics":{"successfulReads":1,"lastReadTime":"2026-11-01T00:00:00Z",
                   "coverageStart":"2026-10-01T00:00:00Z","coverageEnd":"2026-11-19T00:00:00Z",
                   "quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """), AS_OF, false, null));

        assertThat(result.signals()).extracting(AgingCalculator.Signal::rule).doesNotContain("SMALL_FILE");
        assertThat(result.evidence().limitations()).contains("FILE_SIZE_INVALID");
        assertThat(result.evidence().trace().metrics().get(1).inputs())
                .anySatisfy(fact -> assertThat(fact.confidence()).isEqualTo(AgingCalculator.ConfidenceState.INVALID));
        assertThat(result.evidence().trace().metrics().get(1).rules())
                .filteredOn(rule -> "SMALL_FILE".equals(rule.ruleId()))
                .singleElement().satisfies(rule -> assertThat(rule.explanation()).contains("negative"));
    }

    @Test
    void unknownExactDuplicateEvaluationIsNotReportedAsConfirmedNoDuplicate() throws Exception {
        var result = calculator.assess(new ScoringObject(mapper.readTree("""
                {"path":"s3://docs/report.txt","sizeBytes":4096,
                 "modificationTime":"2026-11-01T00:00:00Z",
                 "accessStatistics":{"successfulReads":1,"lastReadTime":"2026-11-01T00:00:00Z",
                   "coverageStart":"2026-10-01T00:00:00Z","coverageEnd":"2026-11-19T00:00:00Z",
                   "quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """), AS_OF, null, null));

        assertThat(result.signals()).extracting(AgingCalculator.Signal::rule)
                .doesNotContain("NEWER_EXACT_DUPLICATE");
        assertThat(result.evidence().limitations()).contains("EXACT_DUPLICATE_UNKNOWN");
        assertThat(result.evidence().trace().metrics().get(1).inputs())
                .filteredOn(fact -> "newer-exact-duplicate".equals(fact.id()))
                .singleElement().satisfies(fact -> {
                    assertThat(fact.value()).isNull();
                    assertThat(fact.confidence()).isEqualTo(AgingCalculator.ConfidenceState.INCOMPLETE);
                    assertThat(fact.evidenceIds()).isEmpty();
                });
        assertThat(result.evidence().trace().metrics().get(1).rules())
                .filteredOn(rule -> "NEWER_EXACT_DUPLICATE".equals(rule.ruleId()))
                .singleElement().satisfies(rule -> {
                    assertThat(rule.applied()).isFalse();
                    assertThat(rule.evaluated()).isFalse();
                    assertThat(rule.explanation()).contains("unavailable");
                });
    }

    @Test
    void recognizesRecentReadWithoutInferringMissingHistory() {
        var result = assess("""
                {"accessStatistics":{"successfulReads":1,"lastReadTime":"2026-11-01T00:00:00Z",
                  "coverageStart":"2026-10-01T00:00:00Z","coverageEnd":"2026-11-19T00:00:00Z",
                  "quality":"INCOMPLETE","qualityReason":"AUDIT_COVERAGE_DECLARED_NOT_VERIFIED"}}
                """);
        assertThat(result.u()).isEqualTo(0.1);
        assertThat(result.status()).isEqualTo("ACTIVE");
        assertThat(result.responseState()).isEqualTo(AgingCalculator.ResponseState.KEEP);
    }

    @Test
    void respectsRecentAndInactivityBoundaries() {
        var recentBoundary = AS_OF.minus(Duration.ofDays(30));
        var recent = assess("""
                {"accessStatistics":{"lastReadTime":"%s","coverageStart":"2026-01-01T00:00:00Z",
                                     "coverageEnd":"%s"}}
                """.formatted(recentBoundary, AS_OF.minus(Duration.ofDays(1))));
        assertThat(recent.u()).isEqualTo(0.1);

        assertThat(assessInactivity(90).u()).isEqualTo(0.7);
        assertThat(assessInactivity(180).u()).isEqualTo(1.0);
        assertThat(assessInactivity(31).u()).isNull();
    }

    private AgingCalculator.Assessment assessInactivity(long days) {
        Instant end = AS_OF.minus(Duration.ofDays(1));
        Instant lastRead = end.minus(Duration.ofDays(days));
        return assess("""
                {"accessStatistics":{"lastReadTime":"%s","coverageStart":"2026-01-01T00:00:00Z",
                                     "coverageEnd":"%s"}}
                """.formatted(lastRead, end));
    }

    @Test
    void preservesAValidatedRecentReadEvenWhenOtherAuditRowsAreInvalidOrCoverageIsUnknown() {
        var partial = assess("""
                {"accessStatistics":{"successfulReads":2,"lastReadTime":"2026-11-01T00:00:00Z",
                  "quality":"INVALID","qualityReason":"AUDIT_EVENTS_INVALID"}}
                """);
        assertThat(partial.u()).isEqualTo(0.1);
        assertThat(partial.s()).isNotNull();
        assertThat(partial.status()).isEqualTo("ACTIVE");
        assertThat(partial.evidence().auditQuality()).isEqualTo("INVALID");
        assertThat(partial.evidence().trace().metrics().getFirst().inputs())
                .anySatisfy(fact -> assertThat(fact.confidence()).isEqualTo(AgingCalculator.ConfidenceState.CONFIRMED));
        assertThat(partial.usageReason()).isEqualTo("RECENT_READ_PARTIAL_AUDIT");

        var interrupted = assess("""
                {"accessStatistics":{"successfulReads":1,"lastReadTime":"2026-11-01T00:00:00Z",
                  "quality":"INCOMPLETE","qualityReason":"AUDIT_STREAM_INTERRUPTED"}}
                """);
        assertThat(interrupted.u()).isEqualTo(0.1);
        assertThat(interrupted.usageReason()).isEqualTo("RECENT_READ_PARTIAL_AUDIT");

        var invalidWithoutRead = assess("""
                {"accessStatistics":{"successfulReads":0,"quality":"INVALID","qualityReason":"AUDIT_EVENTS_INVALID"}}
                """);
        assertUnknown(invalidWithoutRead);
    }

    @Test
    void incompleteOrInvalidAuditCannotCreatePositiveOrNegativeUsageEvidence() {
        var incomplete = assess("""
                {"accessStatistics":{"successfulReads":0,"coverageStart":"2026-01-01T00:00:00Z",
                  "coverageEnd":"2026-11-19T00:00:00Z","quality":"INCOMPLETE"}}
                """);
        var invalid = assess("""
                {"accessStatistics":{"successfulReads":0,"coverageStart":"2026-01-01T00:00:00Z",
                  "coverageEnd":"2026-11-19T00:00:00Z","quality":"INVALID"}}
                """);
        assertUnknown(incomplete);
        assertUnknown(invalid);
        assertThat(incomplete.evidence().limitations()).contains("AUDIT_QUALITY_INCOMPLETE");
    }

    @Test
    void legacyVerifiedLabelWithoutIndependentCompletenessProofCannotProveInactivity() {
        var legacy = assess("""
                {"accessStatistics":{"successfulReads":0,"coverageStart":"2026-01-01T00:00:00Z",
                  "coverageEnd":"2026-11-19T00:00:00Z","quality":"VERIFIED"}}
                """);
        assertUnknown(legacy);
        assertThat(legacy.evidence().auditQuality()).isEqualTo("INCOMPLETE");
        assertThat(legacy.usageReason()).isEqualTo("AUDIT_COVERAGE_NOT_VERIFIED");
    }

    @Test
    void requiresDeclaredCurrentCoverageAndReadWithinCoverage() {
        var missingStart = assess("""
                {"accessStatistics":{"successfulReads":0,"coverageEnd":"2026-11-19T00:00:00Z","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """);
        var futureEnd = assess("""
                {"accessStatistics":{"successfulReads":0,"coverageStart":"2026-01-01T00:00:00Z",
                  "coverageEnd":"2026-11-20T00:00:00Z","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """);
        var stale = assess("""
                {"accessStatistics":{"successfulReads":0,"coverageStart":"2026-01-01T00:00:00Z",
                  "coverageEnd":"2026-11-17T00:00:00Z","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """);
        var outside = assess("""
                {"accessStatistics":{"successfulReads":1,"lastReadTime":"2025-12-31T00:00:00Z",
                  "coverageStart":"2026-01-01T00:00:00Z","coverageEnd":"2026-11-19T00:00:00Z","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """);
        var missingCount = assess("""
                {"accessStatistics":{"coverageStart":"2026-01-01T00:00:00Z",
                  "coverageEnd":"2026-11-19T00:00:00Z","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """);
        assertUnknown(missingStart);
        assertUnknown(futureEnd);
        assertUnknown(stale);
        assertUnknown(outside);
        assertUnknown(missingCount);
    }

    @Test
    void absentAuditAndEmptyButVerifiedAuditHaveDifferentEvidence() {
        var absent = assess("{}");
        var emptyVerified = assess("""
                {"accessStatistics":{"successfulReads":0,"coverageStart":"2026-01-01T00:00:00Z",
                  "coverageEnd":"2026-11-19T00:00:00Z","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """);
        assertUnknown(absent);
        assertThat(absent.evidence().auditQuality()).isEqualTo("NOT_PROVIDED");
        assertThat(emptyVerified.u()).isEqualTo(1.0);
        assertThat(emptyVerified.s()).isNotNull();
        assertThat(emptyVerified.status()).isEqualTo("OBSOLETE");
    }

    @Test
    void unknownRotInputsAreMarkedAsLimitationsInsteadOfImpliedNegativeSignals() {
        var result = calculator.assess(new ScoringObject(mapper.readTree("""
                {"path":"s3://docs/report.txt","accessStatistics":{"successfulReads":1,
                  "lastReadTime":"2026-11-01T00:00:00Z","coverageStart":"2026-10-01T00:00:00Z",
                  "coverageEnd":"2026-11-19T00:00:00Z","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """), AS_OF, false, null));
        assertThat(result.evidence().rotEvidenceComplete()).isFalse();
        assertThat(result.evidence().limitations()).contains("OWNER_ACTIVITY_UNKNOWN", "MODIFICATION_TIME_UNKNOWN", "FILE_SIZE_UNKNOWN");
    }

    @Test
    void calculationTraceSerializesAsPartOfTheAssessmentContract() throws Exception {
        var result = assess("""
                {"accessStatistics":{"successfulReads":1,"lastReadTime":"2026-11-01T00:00:00Z",
                  "coverageStart":"2026-10-01T00:00:00Z","coverageEnd":"2026-11-19T00:00:00Z","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"}}
                """);

        var serialized = mapper.readTree(mapper.writeValueAsString(result));
        assertThat(serialized.path("evidence").path("trace").path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(serialized.path("evidence").path("trace").path("metrics")).hasSize(3);
        assertThat(serialized.path("evidence").path("trace").path("metrics").get(2).path("metric").asString())
                .isEqualTo("S");
    }

    private static void assertUnknown(AgingCalculator.Assessment result) {
        assertThat(result.u()).isNull();
        assertThat(result.s()).isNull();
        assertThat(result.status()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(result.responseState()).isEqualTo(AgingCalculator.ResponseState.WARNING);
    }

    private AgingCalculator.Assessment assess(String object) {
        return calculator.assess(new ScoringObject(mapper.readTree(object), AS_OF, true, "preferred.txt"));
    }
}
