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
