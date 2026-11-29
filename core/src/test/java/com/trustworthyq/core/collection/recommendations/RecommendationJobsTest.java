package com.trustworthyq.core.collection.recommendations;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class RecommendationJobsTest {
    private final RecommendationJobs.Item first = new RecommendationJobs.Item(UUID.randomUUID(), "first");
    private final RecommendationJobs.Item second = new RecommendationJobs.Item(UUID.randomUUID(), "second");

    @Test
    void independentSelectionsCanBeProcessedWhileAnotherRecommendationIsRunning() {
        assertThat(RecommendationJobs.availableItems(List.of(second), Set.of(first.id()), false)).containsExactly(second);
    }

    @Test
    void exactSelectionRejectsOverlappingWorkInsteadOfChangingItsMeaning() {
        assertThatThrownBy(() -> RecommendationJobs.availableItems(List.of(first, second), Set.of(first.id()), false))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
    }

    @Test
    void allAvailableSkipsAlreadyRunningRecommendations() {
        assertThat(RecommendationJobs.availableItems(List.of(first, second), Set.of(first.id()), true)).containsExactly(second);
    }

    @Test
    void emptyWorkIsRejectedInsteadOfLeavingAZeroLengthJobRunningForever() {
        assertThatThrownBy(() -> RecommendationJobs.availableItems(List.of(first), Set.of(first.id()), true))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThatThrownBy(() -> RecommendationJobs.availableItems(List.of(), Set.of(), true))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
    }
}
