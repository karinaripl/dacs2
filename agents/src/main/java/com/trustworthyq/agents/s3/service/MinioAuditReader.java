package com.trustworthyq.agents.s3.service;

import com.trustworthyq.agents.collection.dto.ObjectMetadata;
import com.trustworthyq.agents.s3.config.S3SourceConfig;

import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

@Component
class MinioAuditReader {
    private static final int MAX_EVENT_EVIDENCE_IDS = 16;
    private final JsonMapper json;

    MinioAuditReader(JsonMapper json) {
        this.json = json;
    }

    AuditReadResult read(S3Client client, S3SourceConfig config) {
        if (config.auditLog() == null) {
            return new AuditReadResult(Map.of(), "NOT_PROVIDED", "AUDIT_LOG_NOT_CONFIGURED");
        }

        var log = config.auditLog();
        try (var body = client.getObject(request -> request.bucket(log.bucket()).key(log.key()));
             var lines = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            return parse(lines, config);
        } catch (RuntimeException | IOException exception) {
            return result(Map.of(), config, "INCOMPLETE", "AUDIT_LOG_UNAVAILABLE");
        }
    }

    AuditReadResult parse(BufferedReader lines, S3SourceConfig config) throws IOException {
        Map<String, ReadCount> counts = new HashMap<>();
        boolean invalid = false;
        String line;
        while (true) {
            try {
                line = lines.readLine();
            } catch (IOException exception) {
                return invalid
                        ? result(counts, config, "INVALID", "AUDIT_EVENTS_INVALID")
                        : result(counts, config, "INCOMPLETE", "AUDIT_STREAM_INTERRUPTED");
            }
            if (line == null) break;
            if (line.isBlank()) continue;
            try {
                if (!addRead(counts, json.readTree(line), config, line)) invalid = true;
            } catch (RuntimeException exception) {
                invalid = true;
            }
        }
        if (invalid) return result(counts, config, "INVALID", "AUDIT_EVENTS_INVALID");
        if (config.auditLog().coverageStart() == null || config.auditLog().coverageEnd() == null) {
            return result(counts, config, "INCOMPLETE", "AUDIT_COVERAGE_NOT_DECLARED");
        }
        // Declared coverage boundaries do not prove that MinIO audit delivery was continuous.
        // Keep the parsed events, but do not use an empty result as proof of inactivity.
        return result(counts, config, "INCOMPLETE", "AUDIT_COVERAGE_DECLARED_NOT_VERIFIED");
    }

    private boolean addRead(Map<String, ReadCount> counts, JsonNode event, S3SourceConfig config, String rawLine) {
        if (!event.isObject() || !event.path("api").isObject()) return false;
        Instant time = parseInstant(event.path("time"));
        if (time == null) return false;
        JsonNode api = event.path("api");
        String operation = api.path("name").asString("");
        int status = statusCode(api.path("statusCode"));
        if (operation.isBlank() || status < 0) return false;
        if (!"GetObject".equals(operation)) return true;
        String key = api.path("object").asString("");
        String bucket = api.path("bucket").asString("");
        if (key.isBlank() || bucket.isBlank()) return false;
        String configuredAccessKey = config.accessKey();
        if (isScannerRequest(event) || configuredAccessKey != null && !configuredAccessKey.isBlank()
                && configuredAccessKey.equals(event.path("accessKey").asString(""))) return true;
        if (status < 200 || status >= 300 || !config.bucket().equals(bucket) || !key.startsWith(config.prefix())) {
            return true;
        }
        if (config.auditLog() != null && config.auditLog().bucket().equals(bucket)
                && config.auditLog().key().equals(key)) return true;
        var coverageStart = config.auditLog().coverageStart();
        var coverageEnd = config.auditLog().coverageEnd();
        if ((coverageStart != null && time.isBefore(coverageStart))
                || (coverageEnd != null && time.isAfter(coverageEnd))) return true;
        String evidenceId = eventEvidenceId(rawLine);
        counts.compute(key, (unused, previous) -> previous == null
                ? ReadCount.first(time, evidenceId)
                : previous.add(time, evidenceId));
        return true;
    }

    private static String eventEvidenceId(String rawLine) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawLine.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", impossible);
        }
    }

    private static Instant parseInstant(JsonNode node) {
        if (!node.isString() || node.asString().isBlank()) return null;
        try {
            return Instant.parse(node.asString());
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static int statusCode(JsonNode node) {
        if (node.isNumber()) return validStatusCode(node.asInt(-1));
        if (node.isString()) {
            try { return validStatusCode(Integer.parseInt(node.asString())); }
            catch (NumberFormatException ignored) { return -1; }
        }
        return -1;
    }

    private static int validStatusCode(int status) {
        return status >= 100 && status <= 599 ? status : -1;
    }

    private static boolean isScannerRequest(JsonNode event) {
        if (containsScannerAgent(event.path("requestUserAgent")) || containsScannerAgent(event.path("userAgent"))) return true;
        JsonNode headers = event.path("requestHeaders");
        if (!headers.isObject()) return false;
        var names = headers.properties();
        for (var header : names) {
            if ("user-agent".equalsIgnoreCase(header.getKey())
                    && containsScannerAgent(header.getValue())) return true;
        }
        return false;
    }

    private static boolean containsScannerAgent(JsonNode value) {
        if (value.isArray()) {
            for (JsonNode item : value) {
                if (item.asString("").contains("DACS-Collection-Scanner")) return true;
            }
            return false;
        }
        return value.asString("").contains("DACS-Collection-Scanner");
    }

    private static AuditReadResult result(Map<String, ReadCount> counts, S3SourceConfig config,
                                          String quality, String reason) {
        var start = config.auditLog().coverageStart();
        var end = config.auditLog().coverageEnd();
        Map<String, ObjectMetadata.AccessStatistics> statistics = new HashMap<>();
        counts.forEach((key, count) -> statistics.put(key, new ObjectMetadata.AccessStatistics(
                count.reads(), count.lastReadTime(), start, end, quality, reason,
                count.evidenceIds(), count.lastReadEvidenceId(), count.evidenceIdsTruncated())));
        return new AuditReadResult(Map.copyOf(statistics), quality, reason);
    }

    record AuditReadResult(Map<String, ObjectMetadata.AccessStatistics> byKey, String quality, String reason) {
        ObjectMetadata.AccessStatistics forKey(String key, S3SourceConfig config) {
            return byKey.getOrDefault(key, new ObjectMetadata.AccessStatistics(0, null,
                    config.auditLog() == null ? null : config.auditLog().coverageStart(),
                    config.auditLog() == null ? null : config.auditLog().coverageEnd(), quality, reason));
        }
    }

    private record ReadCount(long reads, Instant lastReadTime, List<String> evidenceIds,
                             String lastReadEvidenceId, boolean evidenceIdsTruncated) {
        static ReadCount first(Instant at, String evidenceId) {
            return new ReadCount(1, at, List.of(evidenceId), evidenceId, false);
        }

        ReadCount add(Instant at, String evidenceId) {
            var nextIds = new ArrayList<>(evidenceIds);
            boolean truncated = evidenceIdsTruncated;
            boolean newer = at.isAfter(lastReadTime);
            boolean sameTimeAndPreferredId = at.equals(lastReadTime) && evidenceId.compareTo(lastReadEvidenceId) < 0;
            if (!nextIds.contains(evidenceId)) {
                if (nextIds.size() < MAX_EVENT_EVIDENCE_IDS) nextIds.add(evidenceId);
                else {
                    truncated = true;
                    if (newer || sameTimeAndPreferredId) nextIds.set(MAX_EVENT_EVIDENCE_IDS - 1, evidenceId);
                }
            }
            return new ReadCount(reads + 1, newer ? at : lastReadTime, List.copyOf(nextIds),
                    newer || sameTimeAndPreferredId ? evidenceId : lastReadEvidenceId, truncated);
        }
    }
}
