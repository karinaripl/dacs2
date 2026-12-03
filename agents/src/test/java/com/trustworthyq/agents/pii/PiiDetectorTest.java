package com.trustworthyq.agents.pii;

import com.trustworthyq.agents.pii.config.PiiProperties;
import com.trustworthyq.agents.pii.dto.PiiResult;
import com.trustworthyq.agents.pii.service.PiiDetector;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import static com.trustworthyq.agents.pii.dto.PiiResult.Status.*;
import static org.assertj.core.api.Assertions.assertThat;

class PiiDetectorTest {
    private static final Set<String> RULES = Set.of("EMAIL", "PHONE_RU", "SNILS", "INN_12", "PASSPORT_RU");

    @Test
    void scansEveryByteBoundaryIncludingUtf8AndBom() {
        var result = scan("\uFEFFПаспорт: 12 34 567890; example@example.test; +7 (999) 000-12-34;"
                + " 112-233-445 95; 500100732259", "txt", 10_000);
        assertThat(result.status()).isEqualTo(DETECTED);
        assertThat(result.scanComplete()).isTrue();
        assertThat(result.categories()).containsExactlyInAnyOrderElementsOf(RULES);
        assertThat(JsonMapper.builder().build().writeValueAsString(result))
                .contains("scan_complete", "scanner_version")
                .doesNotContain("example@example.test", "567890", "445 95", "500100732259", "000-12-34");
    }

    @Test
    void rejectsBadChecksumsAndMalformedAddresses() {
        var result = scan("112-233-445 96; 500100732258; bad..name@example.test; +7 (999 000-12-34",
                "csv", 10_000);
        assertThat(result.status()).isEqualTo(NOT_DETECTED);
        assertThat(result.categories()).isEmpty();
    }

    @Test
    void recognizesEmailBeforeSentencePunctuationWithoutAcceptingMalformedAddresses() {
        assertThat(scan("Контакт: test@example.org. Следующее предложение.", "txt", 10_000).status())
                .isEqualTo(DETECTED);
        assertThat(scan("Контакт: test@example.org.", "txt", 10_000).categories()).containsExactly("EMAIL");
        for (String invalid : Set.of("bad..name@example.org", ".test@example.org", "test@example..org", "test@example.org..", "test@example.org-")) {
            assertThat(scan(invalid, "txt", 10_000).status()).as(invalid).isEqualTo(NOT_DETECTED);
        }
    }

    @Test
    void requestsReviewForPassportWithoutContext() {
        assertThat(scan("order 12 34 567890", "json", 10_000).status()).isEqualTo(REVIEW_REQUIRED);
    }

    @Test
    void ignoresUnlabelledMetricsAndTechnicalIdentifiers() {
        var result = scan("Паспорт проекта: 1234567890; Серия партии: 2034567890; "
                + "инв. № 500100732259; SKU: 112-233-445 95; asset_id_500100732259; "
                + "6.500100732259; 9087654321.25", "txt", 10_000);
        assertThat(result.status()).isEqualTo(NOT_DETECTED);
        assertThat(result.categories()).isEmpty();
    }

    @Test
    void distinguishesConfirmedCategoriesFromSuspicionInTheSameFile() {
        var result = scan("Contact: example@example.test; Серия выпуска: 12 34 567890", "txt", 10_000);
        assertThat(result.status()).isEqualTo(DETECTED);
        assertThat(result.confirmedCategories()).containsExactly("EMAIL");
        assertThat(result.reviewCategories()).containsExactly("PASSPORT_RU");
        assertThat(scan("Паспорт: 1234567890", "txt", 10_000).confirmedCategories()).containsExactly("PASSPORT_RU");
    }

    @Test
    void scansSafelyExtractedOfficeAndPdfTextWithoutKeepingValues() {
        var detector = new PiiDetector(new PiiProperties(true, 256, 10_000, RULES),
                "pdf", "application/pdf");
        byte[] pdfBytes = "%PDF bytes are inspected by the document extractor".getBytes(StandardCharsets.UTF_8);
        detector.feed(pdfBytes, pdfBytes.length);
        detector.scanExtractedText("Контакт: example@example.test", true);

        var result = detector.finish();
        assertThat(result.status()).isEqualTo(DETECTED);
        assertThat(result.categories()).containsExactly("EMAIL");
        assertThat(result.scanComplete()).isTrue();
        assertThat(JsonMapper.builder().build().writeValueAsString(result)).doesNotContain("example@example.test");
    }

    @Test
    void incompleteOrEmptyDocumentExtractionCannotBecomeANegativeResult() {
        var detector = new PiiDetector(new PiiProperties(true, 256, 10_000, RULES),
                "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        detector.scanExtractedText("", true);

        assertThat(detector.finish().status()).isEqualTo(PARTIAL);
    }

    @Test
    void classifiesEmptyUnsupportedAndDisabledInputs() {
        assertThat(scan("", "xml", 100).status()).isEqualTo(NOT_DETECTED);
        assertThat(scan("x@example.test", "pdf", 100).status()).isEqualTo(UNSUPPORTED);
        assertThat(scan("\u0000x@example.test", "txt", 100).status()).isEqualTo(UNSUPPORTED);
        var detector = new PiiDetector(new PiiProperties(true, 256, 100, RULES), "txt", "text/plain");
        byte[] content = "x@example.test".getBytes(StandardCharsets.UTF_16);
        detector.feed(content, content.length);
        assertThat(detector.finish().status()).isEqualTo(UNSUPPORTED);
        assertThat(new PiiDetector(new PiiProperties(false, 256, 100, RULES), "txt", null).finish().status())
                .isEqualTo(NOT_SCANNED);
    }

    @Test
    void keepsConfirmedMatchesWhenLimited() {
        String content = "example@example.test; " + "x ".repeat(10_000);
        var found = scan(content, "txt", 100);
        assertThat(found.status()).isEqualTo(DETECTED);
        assertThat(found.scanComplete()).isFalse();
        assertThat(scan(content, "txt", 15).status()).isEqualTo(PARTIAL);
        assertThat(scan("x ".repeat(10_000), "txt", 100_000).status()).isEqualTo(NOT_DETECTED);
    }

    @Test
    void reportsDetectorErrorWithoutText() {
        var detector = new PiiDetector(new PiiProperties(true, 256, 100, RULES), "txt", null);
        detector.feed(new byte[0], 1);
        assertThat(detector.finish().status()).isEqualTo(ERROR);
    }

    @Test
    void retainsContextWhileSlidingAndAcceptsAnObjectExactlyAtTheLimit() {
        String text = "x ".repeat(300) + "Паспорт: 12 34 567890; " + "x ".repeat(300);
        var result = scan(text, "txt", text.getBytes(StandardCharsets.UTF_8).length);
        assertThat(result.status()).isEqualTo(DETECTED);
        assertThat(result.scanComplete()).isTrue();
        assertThat(result.categories()).containsExactly("PASSPORT_RU");
    }

    @Test
    void acceptsInnWithLeadingZeroInRegionCode() {
        assertThat(scan("010000000102", "txt", 100).categories()).containsExactly("INN_12");
    }

    private PiiResult scan(String text, String extension, long limit) {
        var detector = new PiiDetector(new PiiProperties(true, 256, limit, RULES), extension, null);
        for (byte value : text.getBytes(StandardCharsets.UTF_8)) {
            detector.feed(new byte[]{value}, 1);
        }
        return detector.finish();
    }
}
