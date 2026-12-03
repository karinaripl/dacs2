package com.trustworthyq.agents.collection.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RetentionEventsTest {
    @Test
    void extractsOnlyLabeledYearsAndKeepsDifferentEventTypesSeparate() {
        var text = """
                Дата составления 15.01.2025. Инвентарный номер 2022.
                Отчётный год: 2024
                Год последнего использования для составления бухгалтерской (финансовой) отчётности: 2023
                """;
        assertThat(scan(text)).isEqualTo(Map.of(
                "REPORTING_YEAR", Set.of(2024), "LAST_ACCOUNTING_USE_YEAR", Set.of(2023)));
        assertThat(scan("Паспорт 1234 999999. Изменено 20.05.2024. Отчётный год\n2024"))
                .isEmpty();
    }

    @Test
    void keepsConflictingYearsWithoutReturningText() {
        assertThat(scan("Отчётный год: 2024\nОтчетный период — 2023"))
                .containsEntry("REPORTING_YEAR", Set.of(2023, 2024));
        assertThat(scan("Отчётный период: 2023–2024")).containsEntry("REPORTING_YEAR", Set.of(2023, 2024));
        assertThat(scan("Отчётный год: 2024.01.12")).isEmpty();
    }

    private static Map<String, Set<Integer>> scan(String content) {
        var scanner = new DocumentScanner("txt", "text/plain", Map.of());
        var bytes = content.getBytes(StandardCharsets.UTF_8);
        scanner.feed(bytes, bytes.length);
        return scanner.finish(null).retentionEventYears();
    }
}
