package com.trustworthyq.agents.s3.service;

import org.junit.jupiter.api.Test;
import com.trustworthyq.agents.s3.config.S3SourceConfig;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class MinioAuditReaderTest {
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
        var config = new S3SourceConfig(URI.create("http://localhost"), null, "data", "docs/",
                "dacs-reader", "secret", null,
                new S3SourceConfig.AuditLog("data", "docs/audit.jsonl",
                        Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-11-03T23:59:59Z")), null);
        var statistics = new MinioAuditReader(JsonMapper.builder().build())
                .read(new ByteArrayInputStream(events.getBytes(StandardCharsets.UTF_8)), config);

        assertThat(statistics).containsOnlyKeys("docs/report.txt");
        assertThat(statistics.get("docs/report.txt").successfulReads()).isEqualTo(1);
        assertThat(statistics.get("docs/report.txt").lastReadTime())
                .isEqualTo(Instant.parse("2026-11-01T10:00:00Z"));
    }
}
