package com.trustworthyq.core.collection.documents;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

public final class RetentionCatalog {
    private static final String SOURCE = "https://minjust.gov.ru/ru/documents/7616/";
    private static final LocalDate VERIFIED = LocalDate.of(2026, 12, 2);

    public static final List<Policy> POLICIES = List.of(
            new Policy(UUID.fromString("c1c81515-9c93-42a3-8db0-3fc0647641a1"),
                    "Первичные учётные документы", "Федеральный закон № 402-ФЗ, ст. 29 ч. 1",
                    SOURCE, 5, "Отчётный год",
                    "Документ используется экономическим субъектом как первичный учётный документ. Проверьте более длительные сроки по архивным правилам.",
                    VERIFIED, "акт выполненных работ", "REPORTING_YEAR"),
            new Policy(UUID.fromString("c1c81515-9c93-42a3-8db0-3fc0647641a2"),
                    "Документы учётной политики", "Федеральный закон № 402-ФЗ, ст. 29 ч. 2",
                    SOURCE, 5, "Год последнего использования для составления бухгалтерской (финансовой) отчётности",
                    "Документ входит в учётную политику экономического субъекта. Укажите год после подтверждения последнего использования.",
                    VERIFIED, "учетная политика", "LAST_ACCOUNTING_USE_YEAR"));

    private RetentionCatalog() {}

    public record Policy(UUID id, String category, String legalBasis, String sourceUrl, int minimumYears,
                         String startEvent, String applicability, LocalDate verifiedOn, String indicator, String eventType) {
        public LocalDate startDate(int eventYear) {
            return LocalDate.of(eventYear + 1, 1, 1);
        }

        Instant retainUntil(Integer eventYear) {
            return eventYear == null ? null : startDate(eventYear).plusYears(minimumYears).atStartOfDay().toInstant(ZoneOffset.UTC);
        }
    }
}
