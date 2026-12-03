package com.trustworthyq.core.collection.documents;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RetentionBatchTest {
    private final RetentionCatalog.Policy policy = RetentionCatalog.POLICIES.getFirst();

    @Test
    void previewsProposedAndCommonYearWithoutApplyingRetention() {
        var match = match(Set.of(2024), "акт 2024.txt");
        assertThat(match.calculation()).isNull();
        assertThat(match.blocksOperation()).isTrue();
        var row = RetentionBatch.row(match, "file", null, false);
        assertThat(row.status()).isEqualTo(RetentionBatch.Status.READY);
        assertThat(row.minimumUntil()).isEqualTo("2030-01-01");
        assertThat(RetentionBatch.row(match(Set.of(), "акт 2024.txt"), "file", null, false).status())
                .isEqualTo(RetentionBatch.Status.MISSING);
        assertThat(RetentionBatch.row(match(Set.of(), "акт 2024.txt"), "file", 2024, false).status())
                .isEqualTo(RetentionBatch.Status.READY);
        assertThat(RetentionBatch.row(match(Set.of(), "акт.txt"), "file", null, true).status())
                .isEqualTo(RetentionBatch.Status.READY_WITHOUT_YEAR);
    }

    @Test
    void doesNotOverrideConflictsOrConfirmedValues() {
        assertThat(RetentionBatch.row(match(Set.of(2024), "акт 2023.txt"), "file", 2024, false).status())
                .isEqualTo(RetentionBatch.Status.CONFLICT);
        assertThat(RetentionBatch.row(match(Set.of(2024, 2023), "акт.txt"), "file", 2024, false).status())
                .isEqualTo(RetentionBatch.Status.CONFLICT);
        assertThat(RetentionBatch.row(match(Set.of(2024), "акт.txt"), "file", 2023, false).status())
                .isEqualTo(RetentionBatch.Status.CONFLICT);
        assertThat(RetentionBatch.row(match(Set.of(), "акт 2024.txt"), "file", 2023, false).status())
                .isEqualTo(RetentionBatch.Status.CONFLICT);
        var confirmed = new DocumentIndex.Match(policy.id(), policy.category(), Instant.parse("2030-01-01T00:00:00Z"),
                true, policy, DocumentIndex.PolicyState.ACTIVE, 2024, false,
                RetentionEventEvidence.from(policy, Set.of(2023), "акт.txt"));
        var row = RetentionBatch.row(confirmed, "file", 2023, false);
        assertThat(row.status()).isEqualTo(RetentionBatch.Status.PRESERVED);
        assertThat(row.year()).isEqualTo(2024);
    }

    private DocumentIndex.Match match(Set<Integer> years, String filename) {
        return new DocumentIndex.Match(policy.id(), policy.category(), null, false, policy,
                DocumentIndex.PolicyState.SUGGESTED, null, false, RetentionEventEvidence.from(policy, years, filename));
    }
}
