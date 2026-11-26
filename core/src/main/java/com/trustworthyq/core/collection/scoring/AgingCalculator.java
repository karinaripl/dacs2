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
        add(signals, input.newerDuplicate(), "NEWER_EXACT_DUPLICATE", rules.duplicateWeight());
        add(signals, rules.nameMarkers().stream().anyMatch(name::contains), "NAME_MARKER", rules.nameWeight());
        add(signals, Arrays.stream(folders).skip(1).map(f -> f.toLowerCase(Locale.ROOT))
                .anyMatch(rules.folderMarkers()::contains), "FOLDER_MARKER", rules.folderWeight());
        JsonNode ownerActive = object.path("ownerActive");
        add(signals, ownerActive.isBoolean() && !ownerActive.asBoolean(), "INACTIVE_OWNER", rules.ownerWeight());
        add(signals, modified != null && modified.isBefore(input.asOf().atOffset(ZoneOffset.UTC)
                .minusYears(rules.oldYears()).toInstant()), "OLD_MODIFICATION", rules.oldWeight());
        JsonNode size = object.path("sizeBytes");
        add(signals, size.isNumber() && size.asLong() <= rules.smallBytes(), "SMALL_FILE", rules.smallWeight());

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
            case "OBSOLETE" -> ResponseState.ARCHIVE_CONFIRMATION_REQUIRED;
            default -> ResponseState.WARNING;
        };
        var assessment = new Assessment(path, usage.value(), b, s, status, usage.reason(), signals,
                input.preferredPath(), recommendation, responseState, pii.isEmpty() ? null : pii);
        // A filesystem timestamp records no actor. Keep this flag for existing eligibility and decisions only.
        boolean recentFilesystemAccessHint = path.startsWith("file:///") && recent(reportedLastAccess, input.asOf())
                && (created != null || modified != null)
                && (created == null || reportedLastAccess.isAfter(created))
                && (modified == null || reportedLastAccess.isAfter(modified));
        return new Analysis(assessment, new UsageEvidence(usage.basis(), usage.lastRead(), usage.coverageStart(),
                usage.coverageEnd(), usage.inactiveDays(), reportedLastAccess, recentFilesystemAccessHint));
    }

    private Usage usage(JsonNode audit, Instant created, Instant asOf) {
        var lastRead = instant(audit.path("lastReadTime"));
        var start = instant(audit.path("coverageStart"));
        var end = instant(audit.path("coverageEnd"));
        if (lastRead != null && created != null && lastRead.isBefore(created)) lastRead = null;
        if (recent(lastRead, asOf)) {
            return new Usage(rules.recentUsage(), "RECENT_READ", UsageBasis.RECENT_AUDIT_READ, lastRead, start, end, null);
        }
        if (start == null || end == null || !start.isBefore(end) || end.isAfter(asOf)
                || end.isBefore(asOf.minus(Duration.ofDays(rules.auditLagDays())))
                || (lastRead != null && lastRead.isAfter(end))) {
            var basis = audit.isObject() ? UsageBasis.UNVERIFIED_AUDIT_COVERAGE : UsageBasis.NO_AUDIT;
            return new Usage(null, "AUDIT_COVERAGE_UNVERIFIED", basis, lastRead, start, end, null);
        }
        Instant inactiveSince = lastRead == null || lastRead.isBefore(start) ? start : lastRead;
        if (created != null && created.isAfter(inactiveSince)) inactiveSince = created;
        Long inactiveDays = inactiveSince.isAfter(end) ? null : Duration.between(inactiveSince, end).toDays();
        if (!inactiveSince.isAfter(end.minus(Duration.ofDays(rules.unusedDays())))) {
            return new Usage(rules.unusedUsage(), "NO_READS_OVER_UNUSED_WINDOW",
                    UsageBasis.AUDIT_INACTIVITY, lastRead, start, end, inactiveDays);
        }
        if (!inactiveSince.isAfter(end.minus(Duration.ofDays(rules.coolingDays())))) {
            return new Usage(rules.coolingUsage(), "NO_READS_OVER_COOLING_WINDOW",
                    UsageBasis.AUDIT_INACTIVITY, lastRead, start, end, inactiveDays);
        }
        return new Usage(null, "NO_APPLICABLE_USAGE_RULE", UsageBasis.UNCLASSIFIED_AUDIT_WINDOW,
                lastRead, start, end, inactiveDays);
    }

    private boolean recent(Instant time, Instant asOf) {
        return time != null && !time.isAfter(asOf) && !time.isBefore(asOf.minus(Duration.ofDays(rules.recentDays())));
    }

    private static void add(List<Signal> signals, boolean applies, String rule, double weight) {
        if (applies) {
            signals.add(new Signal(rule, weight));
        }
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

    private record Usage(Double value, String reason, UsageBasis basis, Instant lastRead,
                         Instant coverageStart, Instant coverageEnd, Long inactiveDays) {}

    public enum UsageBasis {
        RECENT_AUDIT_READ, AUDIT_INACTIVITY, NO_AUDIT, UNVERIFIED_AUDIT_COVERAGE, UNCLASSIFIED_AUDIT_WINDOW
    }

    public record UsageEvidence(UsageBasis basis, Instant lastAuditRead, Instant auditCoverageStart,
                                Instant auditCoverageEnd, Long inactiveDays, Instant reportedLastAccess,
                                boolean recentFilesystemAccessHint) {}

    public record Analysis(Assessment assessment, UsageEvidence usage) {}

    public record Signal(String rule, double weight) {
    }

    public enum ResponseState {
        KEEP, WARNING, ARCHIVE_CONFIRMATION_REQUIRED
    }

    public record Assessment(String path, Double u, double b, Double s, String status,
                             String usageReason, List<Signal> signals, String preferredPath,
                             String recommendation, ResponseState responseState, String piiStatus) {
    }
}
