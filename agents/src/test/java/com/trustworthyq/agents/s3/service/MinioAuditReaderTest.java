package com.trustworthyq.agents.s3.service;

import com.trustworthyq.agents.s3.config.S3SourceConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MinioAuditReaderTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-11-28T00:00:00Z");
    private final MinioAuditReader reader = new MinioAuditReader(JsonMapper.builder().build());
    private final S3SourceConfig config = config("team/");

    @Test
    void countsOnlySuccessfulHumanReadsWithinConfiguredCoverageAndScope() throws Exception {
        String events = """
                {"time":"2026-11-01T10:00:00Z","api":{"name":"GetObject","bucket":"data","object":"docs/report.txt","statusCode":200},"accessKey":"analyst"}
                {"time":"2026-11-02T10:00:00Z","api":{"name":"GetObject","bucket":"data","object":"docs/report.txt","statusCode":200},"accessKey":"dacs-reader"}
                {"time":"2026-11-03T10:00:00Z","api":{"name":"GetObject","bucket":"data","object":"docs/report.txt","statusCode":403},"accessKey":"analyst"}
                {"time":"2026-11-04T10:00:00Z","api":{"name":"GetObject","bucket":"data","object":"docs/report.txt","statusCode":200},"accessKey":"analyst"}
                {"time":"2026-11-05T10:00:00Z","api":{"name":"GetObject","bucket":"data","object":"private/report.txt","statusCode":200},"accessKey":"analyst"}
                {"time":"2026-11-06T10:00:00Z","api":{"name":"GetObject","bucket":"data","object":"docs/audit.jsonl","statusCode":200},"accessKey":"analyst"}
                """;
        var selected = new S3SourceConfig(URI.create("http://localhost"), null, "data", "docs/",
                "dacs-reader", "secret", null,
                new S3SourceConfig.AuditLog("data", "docs/audit.jsonl",
                        Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-11-03T23:59:59Z")), null);

        var result = parse(events, selected);

        assertThat(result.quality()).isEqualTo("INCOMPLETE");
        assertThat(result.byKey()).containsOnlyKeys("docs/report.txt");
        assertThat(result.forKey("docs/report.txt", selected).successfulReads()).isEqualTo(1);
        assertThat(result.forKey("docs/report.txt", selected).lastReadTime())
                .isEqualTo(Instant.parse("2026-11-01T10:00:00Z"));
    }

    @Test
    void parsesValidJsonlAndCountsOnlySuccessfulReadsInBucketPrefixAndCoverage() throws Exception {
        String log = event("2026-11-27T10:00:00Z", "docs", "team/report.docx", 200, "GetObject") + "\n"
                + event("2026-11-27T11:00:00Z", "other", "team/report.docx", 200, "GetObject") + "\n"
                + event("2026-11-27T12:00:00Z", "docs", "else/report.docx", 200, "GetObject") + "\n"
                + event("2026-11-27T13:00:00Z", "docs", "team/report.docx", 403, "GetObject") + "\n"
                + event("2026-11-27T14:00:00Z", "docs", "team/report.docx", 200, "PutObject");

        var result = parse(log, config);

        assertThat(result.quality()).isEqualTo("INCOMPLETE");

        assertThat(result.reason()).isEqualTo("AUDIT_COVERAGE_DECLARED_NOT_VERIFIED");
        assertThat(result.forKey("team/report.docx", config).successfulReads()).isEqualTo(1);
        assertThat(result.forKey("team/report.docx", config).lastReadTime())
                .isEqualTo(Instant.parse("2026-11-27T10:00:00Z"));
        assertThat(result.forKey("missing.docx", config).successfulReads()).isZero();
        assertThat(result.forKey("missing.docx", config).quality()).isEqualTo("INCOMPLETE");
    }

    @Test
    void treatsAnEmptyJournalAsIncompleteWithoutIndependentCoverageProof() throws Exception {
        var emptyWithDeclaredCoverage = parse("", config);
        assertThat(emptyWithDeclaredCoverage.quality()).isEqualTo("INCOMPLETE");
        assertThat(emptyWithDeclaredCoverage.reason()).isEqualTo("AUDIT_COVERAGE_DECLARED_NOT_VERIFIED");
        var noCoverage = parse("", withoutCoverage());
        assertThat(noCoverage.quality()).isEqualTo("INCOMPLETE");
        assertThat(noCoverage.forKey("team/report.docx", withoutCoverage()).quality()).isEqualTo("INCOMPLETE");
    }

    @Test
    void invalidJsonAndInvalidDatesMakeTheWholeJournalUnusableForAbsenceInference() throws Exception {
        assertThat(parse("{bad json", config).quality()).isEqualTo("INVALID");
        var badDate = parse(event("not-a-date", "docs", "team/report.docx", 200, "GetObject"), config);
        assertThat(badDate.quality()).isEqualTo("INVALID");
        assertThat(badDate.forKey("team/report.docx", config).quality()).isEqualTo("INVALID");
    }

    @Test
    void missingRequiredFieldsAndOutOfCoverageReadsAreNotSuccessfulReads() throws Exception {
        var missing = parse("{\"time\":\"2026-11-27T10:00:00Z\",\"api\":{\"name\":\"GetObject\",\"statusCode\":200}}", config);
        assertThat(missing.quality()).isEqualTo("INVALID");
        var outside = parse(event("2025-12-31T23:59:59Z", "docs", "team/report.docx", 200, "GetObject"), config);
        assertThat(outside.quality()).isEqualTo("INCOMPLETE");
        assertThat(outside.reason()).isEqualTo("AUDIT_COVERAGE_DECLARED_NOT_VERIFIED");
        assertThat(outside.forKey("team/report.docx", config).successfulReads()).isZero();
    }

    @Test
    void includesBothCoverageBoundariesAndKeepsLatestTimestampAcrossOutOfOrderEvents() throws Exception {
        String start = event(START.toString(), "docs", "team/report.docx", 200, "GetObject");
        String later = event("2026-06-01T00:00:00Z", "docs", "team/report.docx", 200, "GetObject");
        String end = event(END.toString(), "docs", "team/report.docx", 200, "GetObject")
                .replace("\"statusCode\":200", "\"statusCode\":\"200\"");

        var result = parse(end + "\n" + later + "\n" + start, config);

        assertThat(result.forKey("team/report.docx", config).successfulReads()).isEqualTo(3);
        assertThat(result.forKey("team/report.docx", config).lastReadTime()).isEqualTo(END);
        assertThat(result.quality()).isEqualTo("INCOMPLETE");
    }

    @Test
    void doesNotDeduplicateRepeatedReadsWithoutAProviderEventId() throws Exception {
        String read = event("2026-11-27T10:00:00Z", "docs", "team/report.docx", 200, "GetObject");

        var result = parse(read + "\n" + read, config);
        var statistics = result.forKey("team/report.docx", config);

        assertThat(statistics.successfulReads()).isEqualTo(2);
        assertThat(statistics.evidenceIds()).hasSize(1);
        assertThat(statistics.evidenceIdsTruncated()).isFalse();
    }

    @Test
    void rejectsHttpStatusCodesOutsideTheProtocolRangeAsInvalidEvents() throws Exception {
        var tooLow = parse(event("2026-11-27T10:00:00Z", "docs", "team/report.docx", 99, "GetObject"), config);
        var tooHigh = parse(event("2026-11-27T10:00:00Z", "docs", "team/report.docx", 600, "GetObject"), config);

        assertThat(tooLow.quality()).isEqualTo("INVALID");
        assertThat(tooHigh.quality()).isEqualTo("INVALID");
        assertThat(tooLow.forKey("team/report.docx", config).successfulReads()).isZero();
        assertThat(tooHigh.forKey("team/report.docx", config).successfulReads()).isZero();
    }

    @Test
    void preservesValidReadsButMarksTheJournalInvalidWhenAnotherEventIsMalformed() throws Exception {
        String valid = event("2026-11-27T10:00:00Z", "docs", "team/report.docx", 200, "GetObject");

        var result = parse(valid + "\n{bad json", config);

        assertThat(result.quality()).isEqualTo("INVALID");
        assertThat(result.reason()).isEqualTo("AUDIT_EVENTS_INVALID");
        assertThat(result.forKey("team/report.docx", config).successfulReads()).isEqualTo(1);
        assertThat(result.forKey("missing.docx", config).successfulReads()).isZero();
    }

    @Test
    void auditEvidenceIdsAreBoundedAndRetainTheLatestReadEvent() throws Exception {
        var log = new StringBuilder();
        Instant latest = null;
        for (int i = 1; i <= 20; i++) {
            latest = Instant.parse("2026-11-01T00:00:00Z").plusSeconds(i);
            if (!log.isEmpty()) log.append('\n');
            log.append(event(latest.toString(), "docs", "team/report.docx", 200, "GetObject"));
        }

        var result = parse(log.toString(), config);
        var statistics = result.forKey("team/report.docx", config);

        assertThat(statistics.successfulReads()).isEqualTo(20);
        assertThat(statistics.lastReadTime()).isEqualTo(latest);
        assertThat(statistics.evidenceIds()).hasSize(16).allMatch(id -> id.matches("sha256:[a-f0-9]{64}"));
        assertThat(statistics.evidenceIdsTruncated()).isTrue();
        assertThat(statistics.lastReadEvidenceId()).matches("sha256:[a-f0-9]{64}")
                .isIn(statistics.evidenceIds());
    }

    @Test
    void keepsPositiveReadsBeforeInterruptedStreamButMarksCoverageIncomplete() throws Exception {
        var interrupted = new BufferedReader(new StringReader("")) {
            private boolean eventReturned;

            @Override
            public String readLine() throws IOException {
                if (!eventReturned) {
                    eventReturned = true;
                    return event("2026-11-27T10:00:00Z", "docs", "team/report.docx", 200, "GetObject");
                }
                throw new IOException("simulated stream interruption");
            }
        };

        var result = reader.parse(interrupted, config);

        assertThat(result.quality()).isEqualTo("INCOMPLETE");
        assertThat(result.reason()).isEqualTo("AUDIT_STREAM_INTERRUPTED");
        assertThat(result.forKey("team/report.docx", config).successfulReads()).isEqualTo(1);
        assertThat(result.forKey("missing.docx", config).successfulReads()).isZero();
    }

    @Test
    void unavailableAuditObjectIsReportedAsIncompleteInsteadOfThrowing() {
        var client = mock(software.amazon.awssdk.services.s3.S3Client.class);
        when(client.getObject(any(GetObjectRequest.class))).thenThrow(new IllegalStateException("offline"));

        var result = reader.read(client, config);

        assertThat(result.quality()).isEqualTo("INCOMPLETE");
        assertThat(result.reason()).isEqualTo("AUDIT_LOG_UNAVAILABLE");
        assertThat(result.byKey()).isEmpty();
    }

    @Test
    void skipsServiceScannerGetEventsWhenTheyAreTaggedInTheAuditExport() throws Exception {
        String scanner = "{\"time\":\"2026-11-27T10:00:00Z\",\"requestUserAgent\":\"DACS-Collection-Scanner test\","
                + "\"api\":{\"name\":\"GetObject\",\"bucket\":\"docs\",\"object\":\"team/report.docx\",\"statusCode\":200}}";
        String headerScanner = "{\"time\":\"2026-11-27T10:01:00Z\",\"requestHeaders\":{\"User-Agent\":[\"DACS-Collection-Scanner test\"]},"
                + "\"api\":{\"name\":\"GetObject\",\"bucket\":\"docs\",\"object\":\"team/report.docx\",\"statusCode\":200}}";
        var result = parse(scanner + "\n" + headerScanner, config);
        assertThat(result.quality()).isEqualTo("INCOMPLETE");
        assertThat(result.reason()).isEqualTo("AUDIT_COVERAGE_DECLARED_NOT_VERIFIED");
        assertThat(result.forKey("team/report.docx", config).successfulReads()).isZero();
    }

    @Test
    void localTestKitV2GoldenManifestAndFullAuditRemainReadableWithoutSeeding() throws Exception {
        Path root = Path.of("..", "DACS_TestKit_v2");
        Path summaryPath = root.resolve("summary.json");
        Path manifestPath = root.resolve("manifest.json");
        Path configPath = root.resolve("sample/agent-source-config.full.example.json");
        Path auditPath = root.resolve("sample/minio_audit_full.jsonl");
        Assumptions.assumeTrue(Files.isRegularFile(summaryPath) && Files.isRegularFile(manifestPath)
                && Files.isDirectory(root.resolve("data")) && Files.isRegularFile(configPath)
                && Files.isRegularFile(auditPath), "TestKit v2 local fixture is not installed");

        JsonMapper mapper = JsonMapper.builder().build();
        JsonNode summary = mapper.readTree(Files.readString(summaryPath));
        JsonNode manifest = mapper.readTree(Files.readString(manifestPath));
        Map<String, Integer> expectedPayloads = new HashMap<>();
        for (JsonNode item : manifest) {
            String signature = item.path("bytes").asLong() + ":" + item.path("sha256").asString();
            expectedPayloads.merge(signature, 1, Integer::sum);
        }
        Map<String, Integer> actualPayloads = new HashMap<>();
        try (var payloads = Files.walk(root.resolve("data"))) {
            for (Path path : payloads.filter(Files::isRegularFile).toList()) {
                byte[] bytes = Files.readAllBytes(path);
                String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                actualPayloads.merge(bytes.length + ":" + sha256, 1, Integer::sum);
            }
        }
        JsonNode example = mapper.readTree(Files.readString(configPath));
        var auditNode = example.path("auditLog");
        var fixtureConfig = new S3SourceConfig(URI.create(example.path("endpoint").asString()),
                example.path("region").asString(), example.path("bucket").asString(), example.path("prefix").asString(),
                example.path("accessKey").asString(), example.path("secretKey").asString(), null,
                new S3SourceConfig.AuditLog(auditNode.path("bucket").asString(), auditNode.path("key").asString(),
                        Instant.parse(auditNode.path("coverageStart").asString()),
                        Instant.parse(auditNode.path("coverageEnd").asString())), null);
        MinioAuditReader.AuditReadResult audit;
        try (var lines = Files.newBufferedReader(auditPath)) {
            audit = reader.parse(lines, fixtureConfig);
        }

        assertThat(summary.path("objects").asInt()).isEqualTo(117);
        assertThat(manifest).hasSize(117);
        assertThat(actualPayloads).isEqualTo(expectedPayloads);
        assertThat(summary.path("duplicate_groups").size()).isEqualTo(9);
        assertThat(audit.quality()).isEqualTo("INCOMPLETE");
        assertThat(audit.reason()).isEqualTo("AUDIT_COVERAGE_DECLARED_NOT_VERIFIED");
        assertThat(audit.byKey()).isNotEmpty();
        assertThat(audit.byKey().values()).allMatch(item -> item.quality().equals("INCOMPLETE"));
    }

    private MinioAuditReader.AuditReadResult parse(String text, S3SourceConfig selected) throws Exception {
        try (var lines = new BufferedReader(new StringReader(text))) {
            return reader.parse(lines, selected);
        }
    }

    private static String event(String time, String bucket, String key, int status, String operation) {
        return "{\"time\":\"" + time + "\",\"api\":{\"name\":\"" + operation
                + "\",\"bucket\":\"" + bucket + "\",\"object\":\"" + key
                + "\",\"statusCode\":" + status + "}}";
    }

    private static S3SourceConfig config(String prefix) {
        return new S3SourceConfig(URI.create("http://localhost:9000"), "us-east-1", "docs", prefix,
                "test", "test", null, new S3SourceConfig.AuditLog("logs", "audit.jsonl", START, END), null);
    }

    private static S3SourceConfig withoutCoverage() {
        return new S3SourceConfig(URI.create("http://localhost:9000"), "us-east-1", "docs", "team/",
                "test", "test", null, new S3SourceConfig.AuditLog("logs", "audit.jsonl", null, null), null);
    }
}
