package com.trustworthyq.core.collection.scoring;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgingRulesTest {
    @Test
    void acceptsOrderedWindowsAndFiniteUnitValues() {
        assertThatCode(AgingRulesTest::validRules).doesNotThrowAnyException();
    }

    @Test
    void rejectsInvalidWindowsWeightsAndThresholdsAtConfigurationBoundary() {
        assertThatThrownBy(() -> new AgingRules(30, 20, 180, 1, .1, .7, 1, 3, 32,
                .35, .15, .15, .2, .1, .05, 30, 60, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgingRules(30, 90, 180, 1, Double.NaN, .7, 1, 3, 32,
                .35, .15, .15, .2, .1, .05, 30, 60, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgingRules(30, 90, 180, 1, .1, .7, 1, 3, 32,
                -.01, .15, .15, .2, .1, .05, 30, 60, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgingRules(30, 90, 180, 1, .1, .7, 1, 3, 32,
                .35, .15, .15, .2, .1, .05, 60, 60, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void allowsRotWeightsWhoseCombinedValueIsCappedByTheCalculator() {
        assertThatCode(() -> new AgingRules(30, 90, 180, 1, .1, .7, 1, 3, 32,
                1, 1, 1, 1, 1, 1, 30, 60, List.of(), List.of())).doesNotThrowAnyException();
    }

    private static AgingRules validRules() {
        return new AgingRules(30, 90, 180, 1, .1, .7, 1, 3, 32,
                .35, .15, .15, .2, .1, .05, 30, 60, List.of("copy"), List.of("archive"));
    }
}
