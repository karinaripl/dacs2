package com.trustworthyq.agents.collection.service;

import com.trustworthyq.agents.pii.config.PiiProperties;
import com.trustworthyq.agents.pii.dto.PiiResult;
import com.trustworthyq.agents.pii.service.PiiDetector;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentScannerPiiTest {
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final PiiProperties PII = new PiiProperties(true, 256, 100_000,
            Set.of("EMAIL", "PHONE_RU", "SNILS", "INN_12", "PASSPORT_RU"));

    @Test
    void scansTextExtractedFromPdf() throws Exception {
        byte[] bytes;
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var page = new PDPage();
            document.addPage(page);
            try (var content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(40, 700);
                content.showText("Contact: example@example.test");
                content.endText();
            }
            document.save(output);
            bytes = output.toByteArray();
        }

        assertThat(scan("pdf", "application/pdf", bytes).status()).isEqualTo(PiiResult.Status.DETECTED);
    }

    @Test
    void scansTextExtractedFromDocx() throws Exception {
        byte[] bytes;
        try (var output = new ByteArrayOutputStream(); var zip = new ZipOutputStream(output)) {
            addEntry(zip, "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>");
            addEntry(zip, "word/document.xml", "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>Contact example@example.test</w:t></w:r></w:p></w:body></w:document>");
            zip.finish();
            bytes = output.toByteArray();
        }

        assertThat(scan("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", bytes).status())
                .isEqualTo(PiiResult.Status.DETECTED);
    }

    @Test
    void doesNotJoinAdjacentCellsOrUseTheirLabelsForPassportConfirmation() throws Exception {
        byte[] bytes = workbook("""
                <row><c><v>500100</v></c><c><v>732259</v></c></row>
                <row><c><v>1234567890</v></c><c><v>1.500100732259</v></c></row>
                <row><c t="inlineStr"><is><t>Паспорт:</t></is></c>
                     <c t="inlineStr"><is><t>12 34 567890</t></is></c></row>
                """, null);
        var result = scan("xlsx", XLSX, bytes);
        assertThat(result.status()).isEqualTo(PiiResult.Status.REVIEW_REQUIRED);
        assertThat(result.confirmedCategories()).isEmpty();
        assertThat(result.reviewCategories()).containsExactly("PASSPORT_RU");
        assertThat(result.scanComplete()).isTrue();
    }

    @Test
    void resolvesOnlyUsedSharedStringsAndReadsRichTextWithinACell() throws Exception {
        byte[] bytes = workbook("""
                <row><c t="s"><v>1</v></c><c t="inlineStr"><is><r><t>Паспорт:</t></r>
                <r><t xml:space="preserve"> 12 34 567890</t></r></is></c></row>
                """, "<sst><si><t>+7 (999) 000-12-34</t></si><si><t>example@example.test</t></si></sst>");
        var result = scan("xlsx", XLSX, bytes);
        assertThat(result.confirmedCategories()).containsExactlyInAnyOrder("EMAIL", "PASSPORT_RU");
        assertThat(result.reviewCategories()).isEmpty();
    }

    @Test
    void distinguishesUnlabelledNumericCellsFromTextWithValidatedIdentifiers() throws Exception {
        byte[] bytes = workbook("""
                <row><c><v>500100732259</v></c><c t="inlineStr"><is><t>СНИЛС: 112-233-445 95</t></is></c></row>
                <row><c><f>500100732259</f><v>42</v></c></row>
                """, null);
        var result = scan("xlsx", XLSX, bytes);
        assertThat(result.confirmedCategories()).containsExactly("SNILS");
        assertThat(result.reviewCategories()).containsExactly("INN_12");
    }

    @Test
    void reportsMissingSharedStringsAsIncompleteAndUnsupportedBinarySeparately() throws Exception {
        var bytes = workbook("<row><c t=\"s\"><v>3</v></c></row>", "<sst/>");
        var partial = scan("xlsx", XLSX, bytes);
        assertThat(partial.status()).isEqualTo(PiiResult.Status.PARTIAL);
        assertThat(partial.scanComplete()).isFalse();
        assertThat(scan("xls", "application/vnd.ms-excel", new byte[]{1, 0, 3}).status())
                .isEqualTo(PiiResult.Status.UNSUPPORTED);
        assertThat(scan("xlsx", XLSX, workbook("<row><c><v>1.500100732259</v></c></row>", null)).status())
                .isEqualTo(PiiResult.Status.NOT_DETECTED);
    }

    private static byte[] workbook(String rows, String shared) throws Exception {
        try (var output = new ByteArrayOutputStream(); var zip = new ZipOutputStream(output)) {
            addEntry(zip, "[Content_Types].xml", "<Types/>");
            addEntry(zip, "xl/worksheets/sheet1.xml", "<worksheet><sheetData>" + rows + "</sheetData></worksheet>");
            if (shared != null) addEntry(zip, "xl/sharedStrings.xml", shared);
            zip.finish();
            return output.toByteArray();
        }
    }

    private PiiResult scan(String extension, String contentType, byte[] bytes) {
        var scanner = new DocumentScanner(extension, contentType, Map.of());
        scanner.feed(bytes, bytes.length);
        scanner.finish(null);
        var pii = new PiiDetector(PII, extension, contentType);
        pii.feed(bytes, bytes.length);
        pii.scanExtractedText(scanner.extractedText(), scanner.extractedTextComplete());
        return pii.finish();
    }

    private static void addEntry(ZipOutputStream zip, String name, String value) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(value.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
