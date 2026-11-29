package com.trustworthyq.core.collection.scoring;

import com.trustworthyq.core.collection.repository.AgentResponseRepository.ScoringObject;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@Component
public class AgingCalculator {
    private final AgingRules rules;

    public AgingCalculator(AgingRules rules) {
        this.rules = rules;
    }

    public Assessment assess(ScoringObject input) {
        return analyze(input).assessment();
    }

    public Analysis analyze(ScoringObject input) {
        JsonNode object = input.object();
        String path = object.path("path").asString("");
        int slash = path.lastIndexOf('/');
        String name = path.substring(slash + 1).toLowerCase(Locale.ROOT);
        String prefix = path.startsWith("s3://") ? path.substring(5) : path;
        String[] folders = prefix.substring(0, Math.max(0, prefix.lastIndexOf('/'))).split("/");
        List<Signal> signals = new ArrayList<>();
        Instant modified = instant(object.path("modificationTime"));
        JsonNode ownerActive = object.path("ownerActive");
        JsonNode size = object.path("sizeBytes");
        boolean nameMarker = rules.nameMarkers().stream().anyMatch(name::contains);
        boolean folderMarker = Arrays.stream(folders).skip(1).map(f -> f.toLowerCase(Locale.ROOT))
                .anyMatch(rules.folderMarkers()::contains);
        boolean inactiveOwner = ownerActive.isBoolean() && !ownerActive.asBoolean();
        boolean oldModification = modified != null && modified.isBefore(input.asOf().atOffset(ZoneOffset.UTC)
                .minusYears(rules.oldYears()).toInstant());
        boolean validSize = size.isNumber() && size.asLong() >= 0;
        boolean smallFile = validSize && size.asLong() <= rules.smallBytes();
        add(signals, Boolean.TRUE.equals(input.newerDuplicate()), "NEWER_EXACT_DUPLICATE", rules.duplicateWeight());
        add(signals, nameMarker, "NAME_MARKER", rules.nameWeight());
        add(signals, folderMarker, "FOLDER_MARKER", rules.folderWeight());
        add(signals, inactiveOwner, "INACTIVE_OWNER", rules.ownerWeight());
        add(signals, oldModification, "OLD_MODIFICATION", rules.oldWeight());
        add(signals, smallFile, "SMALL_FILE", rules.smallWeight());

        List<RuleTrace> rotRules = List.of(
                new RuleTrace("NEWER_EXACT_DUPLICATE", Boolean.TRUE.equals(input.newerDuplicate()),
                        input.newerDuplicate() != null, rules.duplicateWeight(), input.newerDuplicate() == null
                        ? "Not evaluated: exact-hash or modification evidence is unavailable"
                        : "Source-level exact-hash duplicate comparison"),
                new RuleTrace("NAME_MARKER", nameMarker, rules.nameWeight(), "Configured filename markers"),
                new RuleTrace("FOLDER_MARKER", folderMarker, rules.folderWeight(), "Configured folder markers"),
                new RuleTrace("INACTIVE_OWNER", inactiveOwner, ownerActive.isBoolean(), rules.ownerWeight(), ownerActive.isBoolean()
                        ? "Owner activity evaluated" : "Not evaluated: owner activity is missing or invalid"),
                new RuleTrace("OLD_MODIFICATION", oldModification, modified != null, rules.oldWeight(), modified != null
                        ? "Modification date compared with the configured age window"
                        : "Not evaluated: modification time is missing or invalid"),
                new RuleTrace("SMALL_FILE", smallFile, validSize, rules.smallWeight(), validSize
                        ? "Non-negative size compared with the configured small-file limit"
                        : "Not evaluated: file size is missing, invalid, or negative"));

        List<String> unknownRotInputs = new ArrayList<>();
        if (!ownerActive.isBoolean()) unknownRotInputs.add("OWNER_ACTIVITY_UNKNOWN");
        if (input.newerDuplicate() == null) unknownRotInputs.add("EXACT_DUPLICATE_UNKNOWN");
        if (modified == null) unknownRotInputs.add("MODIFICATION_TIME_UNKNOWN");
        if (!size.isNumber()) unknownRotInputs.add("FILE_SIZE_UNKNOWN");
        else if (!validSize) unknownRotInputs.add("FILE_SIZE_INVALID");

        double b = Math.min(1, signals.stream().mapToDouble(Signal::weight).sum());
        var created = instant(object.path("creationTime"));
        if (created != null && created.isAfter(input.asOf())) created = null;
        var reportedLastAccess = instant(object.path("lastAccessTime"));
        var usage = usage(object.path("accessStatistics"), created, input.asOf());
        Double s = usage.value() == null ? null : 100 * usage.value() * (0.6 + 0.4 * b);
        String status = s == null ? "INSUFFICIENT_DATA"
                : s >= rules.obsoleteScore() ? "OBSOLETE" : s >= rules.coolingScore() ? "COOLING" : "ACTIVE";
        String recommendation = switch (status) {
            case "OBSOLETE" -> "REVIEW_FOR_ARCHIVE";
            case "ACTIVE" -> "KEEP";
            case "COOLING" -> "REVIEW_USAGE";
            default -> "COLLECT_ACCESS_HISTORY";
        };
        String pii = object.path("pii").path("status").asString("");
        boolean needsReview = "DETECTED".equals(pii) || "REVIEW_REQUIRED".equals(pii)
                || "PARTIAL".equals(pii) || "ERROR".equals(pii);
        ResponseState responseState = needsReview ? ResponseState.WARNING : switch (status) {
            case "ACTIVE" -> ResponseState.KEEP;
            case "OBSOLETE" -> usage.synthetic() ? ResponseState.WARNING : ResponseState.ARCHIVE_CONFIRMATION_REQUIRED;
            default -> ResponseState.WARNING;
        };
        List<String> limitations = new ArrayList<>(unknownRotInputs);
        if (usage.value() == null) limitations.add(usage.reason());
        if (!"VERIFIED".equals(usage.quality())) limitations.add("AUDIT_QUALITY_" + usage.quality());
        var evidence = new AssessmentEvidence(usage.basis().name(), usage.quality(), usage.coverageStart(),
                usage.coverageEnd(), usage.lastRead(), usage.successfulReads(), usage.value() != null,
                usage.reason(), List.copyOf(signals), b, s, status, List.copyOf(limitations),
                unknownRotInputs.isEmpty(), rules.coolingScore(), rules.obsoleteScore(),
                calculationTrace(path, object, usage, signals, rotRules, input.newerDuplicate(),
                        input.preferredPath(), b, s, status));
        var assessment = new Assessment(path, usage.value(), b, s, status, usage.reason(), signals,
                input.preferredPath(), recommendation, responseState, pii.isEmpty() ? null : pii, evidence);
        // A filesystem timestamp records no actor. Keep this flag for existing eligibility and decisions only.
        boolean recentFilesystemAccessHint = path.startsWith("file:///") && recent(reportedLastAccess, input.asOf())
                && (created != null || modified != null)
                && (created == null || reportedLastAccess.isAfter(created))
                && (modified == null || reportedLastAccess.isAfter(modified));
        return new Analysis(assessment, new UsageEvidence(usage.basis(), usage.lastRead(), usage.coverageStart(),
                usage.coverageEnd(), usage.inactiveDays(), reportedLastAccess, recentFilesystemAccessHint));
    }

    private Usage usage(JsonNode audit, Instant created, Instant asOf) {
        String quality = audit.isObject() ? audit.path("quality").asString("INCOMPLETE") : "NOT_PROVIDED";
        String qualityReason = audit.isObject() ? audit.path("qualityReason").asString("") : "";
        if ("VERIFIED".equals(quality)
                && !"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE".equals(qualityReason)) {
            // Historical payloads used VERIFIED for syntactically valid logs with declared bounds.
            // Without independent completeness evidence, they cannot establish inactivity.
            quality = "INCOMPLETE";
            qualityReason = "AUDIT_COMPLETENESS_UNPROVEN_LEGACY_VERIFIED";
        }
        if ("SYNTHETIC".equals(quality) && (!"AUDIT_SYNTHETIC_JOURNAL_PINNED".equals(qualityReason)
                || !audit.path("coverageEvidenceId").asString("").matches("sha256:[0-9a-f]{64}"))) {
            quality = "INVALID";
            qualityReason = "AUDIT_SYNTHETIC_NOT_VALIDATED";
        }
        var lastRead = instant(audit.path("lastReadTime"));
        var start = instant(audit.path("coverageStart"));
        var end = instant(audit.path("coverageEnd"));
        Long reads = audit.path("successfulReads").isNumber() ? audit.path("successfulReads").asLong() : null;
        if ("NOT_PROVIDED".equals(quality) || !audit.isObject()) {
            return new Usage(null, "AUDIT_LOG_NOT_PROVIDED", UsageBasis.NO_AUDIT, quality, lastRead, start, end, reads, null);
        }
        // A recent successful read is direct positive evidence even when full audit
        // coverage has not been independently verified. An absence of reads is not.
        boolean recentReadFromParsedJournal = ("INCOMPLETE".equals(quality) || "INVALID".equals(quality))
                && reads != null && reads > 0
                && lastRead != null && recent(lastRead, asOf)
                && ("AUDIT_COVERAGE_DECLARED_NOT_VERIFIED".equals(qualityReason)
                     || "AUDIT_COVERAGE_NOT_DECLARED".equals(qualityReason)
                     || "AUDIT_PARTIAL_HISTORY".equals(qualityReason)
                    || "AUDIT_STREAM_INTERRUPTED".equals(qualityReason)
                    || "AUDIT_EVENTS_INVALID".equals(qualityReason));
        if (!"VERIFIED".equals(quality) && !"SYNTHETIC".equals(quality) && !recentReadFromParsedJournal) {
            String reason = switch (qualityReason) {
                case "AUDIT_COVERAGE_NOT_DECLARED" -> "AUDIT_COVERAGE_NOT_DECLARED";
                case "AUDIT_COVERAGE_DECLARED_NOT_VERIFIED" -> "AUDIT_COVERAGE_NOT_VERIFIED";
                case "AUDIT_PARTIAL_HISTORY", "AUDIT_SYNTHETIC_NOT_ENABLED", "AUDIT_SYNTHETIC_NOT_VALIDATED" -> qualityReason;
                case "AUDIT_STREAM_INTERRUPTED" -> "AUDIT_STREAM_INTERRUPTED";
                case "AUDIT_LOG_UNAVAILABLE" -> "AUDIT_LOG_UNAVAILABLE";
                case "AUDIT_EVENTS_INVALID" -> "AUDIT_EVENTS_INVALID";
                case "AUDIT_COMPLETENESS_UNPROVEN_LEGACY_VERIFIED" -> "AUDIT_COVERAGE_NOT_VERIFIED";
                default -> "AUDIT_QUALITY_" + quality;
            };
            return new Usage(null, reason, UsageBasis.UNVERIFIED_AUDIT_COVERAGE,
                    quality, lastRead, start, end, reads, null);
        }
        // A validated positive event is evidence that the file was used even when
        // the journal cannot establish the absence of other events. Do not require
        // declared coverage to preserve that one-sided fact.
        if (recentReadFromParsedJournal && !lastRead.isAfter(asOf)
                && (created == null || !lastRead.isBefore(created))) {
            return new Usage(rules.recentUsage(), "RECENT_READ_PARTIAL_AUDIT",
                    UsageBasis.RECENT_AUDIT_READ, quality, lastRead, start, end, reads, null);
        }
        if (start == null || end == null || !start.isBefore(end) || end.isAfter(asOf)) {
            return new Usage(null, "AUDIT_COVERAGE_INVALID", UsageBasis.UNVERIFIED_AUDIT_COVERAGE,
                    "INVALID", lastRead, start, end, reads, null);
        }
        if (reads == null) {
            return new Usage(null, "AUDIT_READ_COUNT_MISSING", UsageBasis.UNVERIFIED_AUDIT_COVERAGE,
                    "INCOMPLETE", lastRead, start, end, null, null);
        }
        if (reads < 0 || (reads == 0 && lastRead != null) || (reads > 0 && lastRead == null)) {
            return new Usage(null, "AUDIT_READ_STATISTICS_INCONSISTENT", UsageBasis.UNVERIFIED_AUDIT_COVERAGE,
                    "INVALID", lastRead, start, end, reads, null);
        }
        if (lastRead != null && (lastRead.isBefore(start) || lastRead.isAfter(end)
                || (created != null && lastRead.isBefore(created)))) {
            return new Usage(null, "AUDIT_READ_OUTSIDE_COVERAGE", UsageBasis.UNVERIFIED_AUDIT_COVERAGE,
                    "INVALID", lastRead, start, end, reads, null);
        }
        if (lastRead != null && recent(lastRead, asOf)) {
            return new Usage(rules.recentUsage(), "RECENT_READ", UsageBasis.RECENT_AUDIT_READ,
                    quality, lastRead, start, end, reads, null);
        }
        if (end.isBefore(asOf.minus(Duration.ofDays(rules.auditLagDays())))) {
            return new Usage(null, "AUDIT_COVERAGE_STALE", UsageBasis.UNVERIFIED_AUDIT_COVERAGE,
                    "INCOMPLETE", lastRead, start, end, reads, null);
        }
        Instant inactiveSince = lastRead == null || lastRead.isBefore(start) ? start : lastRead;
        if (created != null && created.isAfter(inactiveSince)) inactiveSince = created;
        Long inactiveDays = inactiveSince.isAfter(end) ? null : Duration.between(inactiveSince, end).toDays();
        if (inactiveDays == null) {
            return new Usage(null, "NO_APPLICABLE_USAGE_RULE", UsageBasis.UNCLASSIFIED_AUDIT_WINDOW,
                    quality, lastRead, start, end, reads, null);
        }
        if (!inactiveSince.isAfter(end.minus(Duration.ofDays(rules.unusedDays())))) {
            return new Usage(rules.unusedUsage(), "NO_READS_OVER_UNUSED_WINDOW",
                    UsageBasis.AUDIT_INACTIVITY, quality, lastRead, start, end, reads, inactiveDays);
        }
        if (!inactiveSince.isAfter(end.minus(Duration.ofDays(rules.coolingDays())))) {
            return new Usage(rules.coolingUsage(), "NO_READS_OVER_COOLING_WINDOW",
                    UsageBasis.AUDIT_INACTIVITY, quality, lastRead, start, end, reads, inactiveDays);
        }
        return new Usage(null, "NO_APPLICABLE_USAGE_RULE", UsageBasis.UNCLASSIFIED_AUDIT_WINDOW,
                quality, lastRead, start, end, reads, inactiveDays);
    }

    private boolean recent(Instant time, Instant asOf) {
        return time != null && !time.isAfter(asOf) && !time.isBefore(asOf.minus(Duration.ofDays(rules.recentDays())));
    }

    private static void add(List<Signal> signals, boolean applies, String rule, double weight) {
        if (applies) {
            signals.add(new Signal(rule, weight));
        }
    }

    private CalculationTrace calculationTrace(String path, JsonNode object, Usage usage, List<Signal> signals,
                                              List<RuleTrace> rotRules, Boolean newerDuplicate, String preferredPath,
                                              double b, Double s, String status) {
        JsonNode audit = object.path("accessStatistics");
        List<String> auditEvidenceIds = stringValues(audit.path("evidenceIds"), path, "S3_AUDIT_EVENT_SHA256:");
        List<String> lastReadEvidenceIds = audit.path("lastReadEvidenceId").isString()
                ? List.of("S3_AUDIT_EVENT:" + path + ":" + audit.path("lastReadEvidenceId").asString())
                : List.of();
        ConfidenceState auditState = switch (usage.quality()) {
            case "VERIFIED" -> ConfidenceState.CONFIRMED;
            case "SYNTHETIC" -> ConfidenceState.INFERRED;
            case "INVALID" -> ConfidenceState.INVALID;
            case "NOT_PROVIDED" -> ConfidenceState.MISSING;
            default -> ConfidenceState.INCOMPLETE;
        };
        String auditSource = (usage.synthetic() ? "SYNTHETIC_S3_AUDIT_LOG:" : "S3_AUDIT_LOG:") + path;
        boolean hasCoverageEvidence = audit.path("coverageEvidenceId").isString();
        List<String> coverageEvidenceIds = hasCoverageEvidence
                ? List.of(audit.path("coverageEvidenceId").asString()) : auditEvidenceIds;
        var usageFacts = List.of(
                new FactEvidence("audit-quality", usage.quality(), auditSource, auditState,
                        usage.reason(), null, usage.coverageStart(), usage.coverageEnd(), coverageEvidenceIds,
                        !hasCoverageEvidence && audit.path("evidenceIdsTruncated").asBoolean(false)),
                new FactEvidence("successful-reads", usage.successfulReads() == null ? null
                        : usage.successfulReads().toString(), auditSource,
                        usage.value() != null && !usage.synthetic() ? ConfidenceState.CONFIRMED : auditState,
                        usage.reason(), null, usage.coverageStart(), usage.coverageEnd(), auditEvidenceIds,
                        audit.path("evidenceIdsTruncated").asBoolean(false)),
                new FactEvidence("last-read-time", usage.lastRead() == null ? null : usage.lastRead().toString(),
                        auditSource, usage.value() != null && !usage.synthetic() ? ConfidenceState.CONFIRMED : auditState,
                        usage.reason(), usage.lastRead(), usage.coverageStart(), usage.coverageEnd(), lastReadEvidenceIds,
                        false));
        var usageRules = List.of(
                new RuleTrace("RECENT_READ", usage.basis() == UsageBasis.RECENT_AUDIT_READ,
                        rules.recentUsage(), "U uses configured recent-usage constant for a validated read"),
                new RuleTrace("AUDIT_INACTIVITY", usage.basis() == UsageBasis.AUDIT_INACTIVITY,
                        usage.value() == null ? 0 : usage.value(), "Inactivity rules require usable audit coverage"));
        var usageTrace = new MetricTrace("U", "usage-v1", usageFacts, usageRules,
                usage.inactiveDays() == null ? List.of() : List.of(usage.inactiveDays().doubleValue()),
                usage.value(), usage.reason(), usage.value() == null ? List.of(usage.reason()) : List.of());

        String objectEvidenceId = objectEvidenceId(path, object);
        String objectSource = "OBJECT_METADATA:" + path
                + (objectEvidenceId == null ? "" : "#" + objectEvidenceId);
        List<String> objectEvidenceIds = objectEvidenceId == null ? List.of() : List.of(objectEvidenceId);
        var rotFacts = List.of(
                duplicateFact(path, object, newerDuplicate, preferredPath),
                fact("owner-activity", object.path("ownerActive"), objectSource, objectEvidenceIds),
                fact("modification-time", object.path("modificationTime"), objectSource, objectEvidenceIds),
                fact("size-bytes", object.path("sizeBytes"), objectSource, objectEvidenceIds));
        double rawB = signals.stream().mapToDouble(Signal::weight).sum();
        var rotTrace = new MetricTrace("B", "rot-v1", rotFacts, List.copyOf(rotRules),
                List.of(rawB, b), b, "B = min(1, sum(applied ROT weights))", List.of());
        double multiplier = 0.6 + 0.4 * b;
        var agingTrace = new MetricTrace("S", "aging-v1", List.of(
                new FactEvidence("U", usage.value() == null ? null : usage.value().toString(), "CORE_U", usage.value() == null
                        ? ConfidenceState.MISSING : usage.synthetic() ? ConfidenceState.INFERRED : ConfidenceState.CONFIRMED,
                        usage.reason(), null, null, null, usage.synthetic() ? coverageEvidenceIds : List.of(), false),
                new FactEvidence("B", Double.toString(b), "CORE_ROT", ConfidenceState.CONFIRMED,
                        "ROT weight sum capped at 1", null, null, null)),
                List.of(new RuleTrace("SCORE_FORMULA", s != null, multiplier,
                        "S = 100 * U * (0.6 + 0.4 * B)"),
                        new RuleTrace("COOLING_THRESHOLD", s != null && s >= rules.coolingScore(),
                                rules.coolingScore(), "Configured cooling threshold"),
                        new RuleTrace("OBSOLETE_THRESHOLD", s != null && s >= rules.obsoleteScore(),
                                rules.obsoleteScore(), "Configured obsolete threshold")),
                List.of(multiplier), s, status, s == null ? List.of("USAGE_UNKNOWN") : List.of());
        return new CalculationTrace(1, List.of(usageTrace, rotTrace, agingTrace));
    }

    private static FactEvidence duplicateFact(String path, JsonNode object, Boolean duplicate, String preferredPath) {
        String hash = object.path("sha256").asString("");
        List<String> evidenceIds = new ArrayList<>();
        if (!hash.isBlank() && duplicate != null) evidenceIds.add("COLLECTION_HASH_GROUP:" + hash);
        if (Boolean.TRUE.equals(duplicate)) {
            if (preferredPath != null && !preferredPath.isBlank()) {
                evidenceIds.add("NEWER_DUPLICATE_RELATION:" + path + ":" + preferredPath);
            }
        }
        return new FactEvidence("newer-exact-duplicate", duplicate == null ? null : duplicate.toString(),
                "COLLECTION_EXACT_DUPLICATE_ANALYSIS:" + path,
                duplicate == null ? ConfidenceState.INCOMPLETE : ConfidenceState.CONFIRMED,
                duplicate == null ? "Exact-hash or modification evidence unavailable" : "Compared against the selected collection",
                null, null, null, evidenceIds);
    }

    private static List<String> stringValues(JsonNode array, String path, String prefix) {
        if (!array.isArray()) return List.of();
        List<String> ids = new ArrayList<>();
        for (JsonNode value : array) {
            if (value.isString() && !value.asString().isBlank()) {
                ids.add(prefix + path + ":" + value.asString());
            }
        }
        return List.copyOf(ids);
    }

    private static String objectEvidenceId(String path, JsonNode object) {
        String versionId = object.path("sourceVersionId").asString("");
        if (!versionId.isBlank()) return "S3_VERSION:" + path + ":" + versionId;
        String eTag = object.path("documentEvidence").path("eTag").asString("");
        if (!eTag.isBlank()) return "S3_ETAG:" + path + ":" + eTag;
        String sha256 = object.path("sha256").asString("");
        return sha256.isBlank() ? null : "CONTENT_SHA256:" + path + ":" + sha256;
    }

    private static FactEvidence fact(String id, JsonNode value, String source, List<String> evidenceIds) {
        ConfidenceState state = value.isMissingNode() || value.isNull() ? ConfidenceState.MISSING
                : value.isNumber() || value.isBoolean() || value.isString() ? ConfidenceState.CONFIRMED
                : ConfidenceState.INVALID;
        if ("size-bytes".equals(id) && value.isNumber() && value.asLong() < 0) state = ConfidenceState.INVALID;
        if ("modification-time".equals(id) && value.isString() && instant(value) == null) state = ConfidenceState.INVALID;
        if ("owner-activity".equals(id) && !value.isBoolean() && !value.isMissingNode() && !value.isNull()) {
            state = ConfidenceState.INVALID;
        }
        String text = value.isMissingNode() || value.isNull() ? null : value.toString();
        return new FactEvidence(id, text, source, state, state.name(), null, null, null, evidenceIds);
    }

    private static Instant instant(JsonNode node) {
        if (!node.isString()) {
            return null;
        }
        try {
            return Instant.parse(node.asString());
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private record Usage(Double value, String reason, UsageBasis basis, String quality, Instant lastRead,
                         Instant coverageStart, Instant coverageEnd, Long successfulReads, Long inactiveDays) {
        boolean synthetic() { return "SYNTHETIC".equals(quality); }
    }

    public enum UsageBasis {
        RECENT_AUDIT_READ, AUDIT_INACTIVITY, NO_AUDIT, UNVERIFIED_AUDIT_COVERAGE, UNCLASSIFIED_AUDIT_WINDOW
    }

    public record UsageEvidence(UsageBasis basis, Instant lastAuditRead, Instant auditCoverageStart,
                                Instant auditCoverageEnd, Long inactiveDays, Instant reportedLastAccess,
                                boolean recentFilesystemAccessHint) {}

    public record AssessmentEvidence(String usageBasis, String auditQuality, Instant coverageStart,
                                     Instant coverageEnd, Instant lastReadTime, Long successfulReads,
                                     boolean usageKnown, String usageReason, List<Signal> rotSignals,
                                     double b, Double s, String status, List<String> limitations,
                                     boolean rotEvidenceComplete, int coolingThreshold, int obsoleteThreshold,
                                     CalculationTrace trace) {
        public AssessmentEvidence(String usageBasis, String auditQuality, Instant coverageStart,
                                  Instant coverageEnd, Instant lastReadTime, Long successfulReads,
                                  boolean usageKnown, String usageReason, List<Signal> rotSignals,
                                  double b, Double s, String status, List<String> limitations,
                                  boolean rotEvidenceComplete, int coolingThreshold, int obsoleteThreshold) {
            this(usageBasis, auditQuality, coverageStart, coverageEnd, lastReadTime, successfulReads,
                    usageKnown, usageReason, rotSignals, b, s, status, limitations,
                    rotEvidenceComplete, coolingThreshold, obsoleteThreshold, null);
        }
    }

    public enum ConfidenceState { CONFIRMED, INFERRED, MISSING, INCOMPLETE, INVALID, CONFLICTING }
    public record FactEvidence(String id, String value, String source, ConfidenceState confidence,
                               String reason, Instant observedAt, Instant validFrom, Instant validUntil,
                               List<String> evidenceIds, boolean evidenceIdsTruncated) {
        public FactEvidence {
            evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
        }

        public FactEvidence(String id, String value, String source, ConfidenceState confidence,
                            String reason, Instant observedAt, Instant validFrom, Instant validUntil) {
            this(id, value, source, confidence, reason, observedAt, validFrom, validUntil, List.of(), false);
        }

        public FactEvidence(String id, String value, String source, ConfidenceState confidence,
                            String reason, Instant observedAt, Instant validFrom, Instant validUntil,
                            List<String> evidenceIds) {
            this(id, value, source, confidence, reason, observedAt, validFrom, validUntil, evidenceIds, false);
        }
    }
    public record RuleTrace(String ruleId, boolean applied, boolean evaluated, double coefficient, String explanation) {
        public RuleTrace(String ruleId, boolean applied, double coefficient, String explanation) {
            this(ruleId, applied, true, coefficient, explanation);
        }
    }
    public record MetricTrace(String metric, String formulaVersion, List<FactEvidence> inputs,
                              List<RuleTrace> rules, List<Double> intermediateValues,
                              Double result, String classification, List<String> limitations) {}
    public record CalculationTrace(int schemaVersion, List<MetricTrace> metrics) {}

    public record Analysis(Assessment assessment, UsageEvidence usage) {}

    public record Signal(String rule, double weight) {
    }

    public enum ResponseState {
        KEEP, WARNING, ARCHIVE_CONFIRMATION_REQUIRED
    }

    public record Assessment(String path, Double u, double b, Double s, String status,
                             String usageReason, List<Signal> signals, String preferredPath,
                             String recommendation, ResponseState responseState, String piiStatus,
                             AssessmentEvidence evidence) {
        public Assessment(String path, Double u, double b, Double s, String status,
                          String usageReason, List<Signal> signals, String preferredPath,
                          String recommendation, ResponseState responseState, String piiStatus) {
            this(path, u, b, s, status, usageReason, signals, preferredPath, recommendation,
                    responseState, piiStatus, null);
        }
    }
}
