package com.trustworthyq.core.collection.recommendations;

import com.trustworthyq.core.collection.documents.DocumentIndex.ConstraintFacts;
import com.trustworthyq.core.collection.documents.DocumentIndex.Match;
import com.trustworthyq.core.collection.documents.DocumentIndex.PolicyState;
import com.trustworthyq.core.collection.documents.RetentionCatalog;
import com.trustworthyq.core.collection.scoring.AgingCalculator.*;
import com.trustworthyq.core.collection.scoring.RecommendationFacts.Candidate;
import com.trustworthyq.core.collection.scoring.RecommendationFacts.Snapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.trustworthyq.core.collection.recommendations.Recommendation.*;
import static org.assertj.core.api.Assertions.assertThat;

class RecommendationRetentionTest {
    private static final String TEMP = "s3://source/tmp/report.tmp";
    private static final String EMPTY = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Test
    void suggestedPolicyKeepsDeletePreliminaryEvenWithConfirmedUsageHistory() {
        var result = onlyCard(candidate(TEMP, EMPTY, 0, true, PolicyState.SUGGESTED));
        assertThat(result.recommendation().type()).isEqualTo(Type.DELETE);
        assertThat(result.recommendation().evidence()).isEqualTo(Evidence.PRELIMINARY);
        assertThat(result.recommendation().requiredChecks()).contains(Check.VERIFY_RETENTION).doesNotContain(Check.VERIFY_USAGE);
        assertThat(result.recommendation().execution().checks()).contains(Restriction.RETENTION_UNKNOWN);
        assertThat(result.objects().getFirst().eligibility()).isNotEqualTo(Eligibility.AVAILABLE);
        assertThat(result.objects().getFirst().retentionStatus()).isEqualTo(RetentionStatus.UNKNOWN);
    }

    @Test
    void unknownRetentionWithoutSuggestionKeepsDeleteWithItsExistingExecutionCheck() {
        var result = onlyCard(candidate(TEMP, EMPTY, 0, true, null));
        assertThat(result.recommendation().type()).isEqualTo(Type.DELETE);
        assertThat(result.recommendation().evidence()).isEqualTo(Evidence.CONFIRMED);
        assertThat(result.recommendation().execution().checks()).contains(Restriction.RETENTION_UNKNOWN);
        assertThat(result.objects().getFirst().eligibility()).isNotEqualTo(Eligibility.AVAILABLE);
    }

    @ParameterizedTest
    @EnumSource(value = PolicyState.class, names = {"ACTIVE", "EVENT_YEAR_REQUIRED", "MINIMUM_EXPIRED"})
    void confirmedPolicyPreventsDeleteAndKeepsArchiveSubjectToRestrictions(PolicyState state) {
        var result = onlyCard(candidate(TEMP, EMPTY, 0, true, state));
        assertThat(result.recommendation().type()).isEqualTo(Type.ARCHIVE);
        assertThat(result.objects().getFirst().restrictions()).contains(
                state == PolicyState.ACTIVE ? Restriction.RETENTION_ACTIVE : Restriction.RETENTION_UNKNOWN);
        assertThat(result.objects().getFirst().eligibility()).isNotEqualTo(Eligibility.AVAILABLE);
    }

    @Test
    void regularArchiveAndDuplicateCardsSurviveAnUnconfirmedPolicy() {
        var archive = onlyCard(candidate("s3://source/reports/statement.txt", "a".repeat(64), 100, true, PolicyState.SUGGESTED));
        assertThat(archive.recommendation().type()).isEqualTo(Type.ARCHIVE);
        assertThat(archive.recommendation().execution().checks()).contains(Restriction.RETENTION_UNKNOWN);

        var duplicates = onlyCard(candidate("s3://source/documents/a.txt", "b".repeat(64), 100, true, PolicyState.SUGGESTED),
                candidate("s3://source/documents/b.txt", "b".repeat(64), 100, true, PolicyState.SUGGESTED));
        assertThat(duplicates.recommendation().type()).isEqualTo(Type.REMOVE_DUPLICATES);
        assertThat(duplicates.objects()).extracting(ObjectFacts::role).containsExactlyInAnyOrder(Role.KEEP, Role.REMOVAL_CANDIDATE);
        assertThat(duplicates.recommendation().execution().checks()).contains(Restriction.RETENTION_UNKNOWN);
    }

    @Test
    void filesystemWithoutHistoryKeepsPreliminaryReview() {
        var result = onlyCard(candidate("file:///tmp/report.tmp", EMPTY, 0, false, PolicyState.SUGGESTED));
        assertThat(result.recommendation().type()).isEqualTo(Type.REVIEW_REQUIRED);
        assertThat(result.recommendation().evidence()).isEqualTo(Evidence.PRELIMINARY);
        assertThat(result.recommendation().requiredChecks()).contains(Check.VERIFY_RETENTION);
        assertThat(result.recommendation().execution().applicable()).isFalse();
    }

    private static Detail onlyCard(Candidate... candidates) {
        var storage = new RecommendationService.Storage(true, "archive", "source", "", true, Map.of(), Set.of(), "test");
        var cards = RecommendationService.build(UUID.randomUUID(), UUID.randomUUID(),
                new Snapshot(List.of(candidates), List.of()), storage);
        assertThat(cards).hasSize(1);
        return cards.getFirst();
    }

    private static Candidate candidate(String path, String hash, int bytes, boolean audited, PolicyState state) {
        var metadata = MAPPER.createObjectNode().put("sha256", hash).put("sizeBytes", bytes)
                .put("modificationTime", "2020-01-01T00:00:00Z");
        metadata.putObject("documentEvidence").put("eTag", "etag").put("text", true).put("complete", true);
        var assessment = new Assessment(path, audited ? 1.0 : null, 0.2, audited ? 90.0 : null,
                audited ? "OBSOLETE" : "INSUFFICIENT_DATA",
                audited ? "NO_READS_OVER_UNUSED_WINDOW" : "AUDIT_LOG_NOT_PROVIDED",
                List.of(new Signal("SMALL_FILE", 0.1)), null, "", ResponseState.KEEP, null);
        var usage = new UsageEvidence(audited ? UsageBasis.AUDIT_INACTIVITY : UsageBasis.NO_AUDIT,
                null, null, null, audited ? 200L : null, null, false);
        var policy = RetentionCatalog.POLICIES.getFirst();
        Instant end = state == PolicyState.ACTIVE ? NOW.plusSeconds(10) : state == PolicyState.MINIMUM_EXPIRED ? NOW : null;
        List<Match> matches = state == null ? List.of() : List.of(
                new Match(policy.id(), policy.category(), end, state == PolicyState.ACTIVE, policy, state, null));
        var constraints = new ConstraintFacts(matches, false, state != null, true, Set.of(), Set.of(),
                state != null && state != PolicyState.SUGGESTED);
        return new Candidate(metadata, NOW, new Analysis(assessment, usage), Optional.of(constraints));
    }
}
