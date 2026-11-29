package com.trustworthyq.core.collection.recommendations;

import com.trustworthyq.core.collection.documents.DocumentIndex.ConstraintFacts;
import com.trustworthyq.core.collection.documents.DocumentIndex.Similarity;
import com.trustworthyq.core.collection.scoring.AgingCalculator.Signal;
import com.trustworthyq.core.collection.scoring.AgingCalculator.UsageEvidence;
import com.trustworthyq.core.collection.scoring.AgingCalculator.CalculationTrace;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record Recommendation(UUID id, Type type, String title, String explanation, String action,
                             int objectCount, Long totalBytes, Long potentialSavingsBytes, Long archiveBytes,
                             Long theoreticalExcessBytes, Long executableSavingsBytes, Double agingScore, ScoreRange scoreRange,
                             Confidence confidence, int priority, Eligibility eligibility,
                             List<Restriction> restrictions, Status status, Finding finding, Evidence evidence,
                             List<Check> requiredChecks, Execution execution, boolean canApprove) {
    Recommendation withStatus(Status value) {
        return withDecisionState(value, canApprove);
    }

    Recommendation withDecisionState(Status value, boolean approvable) {
        return new Recommendation(id, type, title, explanation, action, objectCount, totalBytes, potentialSavingsBytes,
                archiveBytes, theoreticalExcessBytes, executableSavingsBytes, agingScore, scoreRange, confidence,
                priority, eligibility, restrictions, value, finding, evidence, requiredChecks, execution, approvable);
    }
    public enum Type { REMOVE_DUPLICATES, ARCHIVE, DELETE, REVIEW_SIMILAR_FILES, REVIEW_REQUIRED, KEEP }
    public enum Confidence { HIGH, MEDIUM, LOW }
    public enum Eligibility { AVAILABLE, NEEDS_REVIEW, BLOCKED, UNSUPPORTED }
    public enum Sort { SIGNIFICANCE, SAVINGS }
    public enum Role { KEEP, REMOVAL_CANDIDATE, ARCHIVE_CANDIDATE, REVIEW }
    public enum RetentionStatus { UNKNOWN, NEEDS_SCAN, ACTIVE, EXPIRED }
    public enum Finding {
        IDENTICAL_CONTENT, AUDITED_INACTIVITY, EMPTY_TEMPORARY_FILE, SMALL_OLD_TEMPORARY_FILE, SHARED_TEXT_FRAGMENTS,
        OLD_MODIFICATION, OLD_WITH_ROT, TEMPORARY_WITHOUT_HISTORY, RESCAN, AUDIT_COVERAGE, COOLING_USAGE,
        PROTECTED_WITHOUT_HISTORY
    }
    public enum Evidence { CONFIRMED, PRELIMINARY }
    public enum Check { VERIFY_RETENTION, VERIFY_DEPENDENCIES, VERIFY_USAGE, RESCAN_DOCUMENTS }
    public enum DependencyCoverage { SCANNED_CONTENT, LIMITED, UNKNOWN }

    public enum Restriction {
        RETENTION_ACTIVE(Eligibility.BLOCKED), DEPENDENCY(Eligibility.BLOCKED),
        GRAPH_INCOMPLETE(Eligibility.BLOCKED), RECENT_AUDIT_READ(Eligibility.NEEDS_REVIEW),
        SYNTHETIC_AUDIT(Eligibility.BLOCKED),
        RECENT_FILESYSTEM_ACCESS_HINT(Eligibility.NEEDS_REVIEW),
        RETENTION_UNKNOWN(Eligibility.NEEDS_REVIEW), RESCAN_REQUIRED(Eligibility.NEEDS_REVIEW),
        HISTORICAL_RUN(Eligibility.NEEDS_REVIEW), ARCHIVE_RECORD_REQUIRED(Eligibility.NEEDS_REVIEW),
        SOURCE_VERSION_UNVERIFIED(Eligibility.NEEDS_REVIEW),
        VERSIONED_SOURCE(Eligibility.NEEDS_REVIEW), ARCHIVE_DESTINATION_REQUIRED(Eligibility.NEEDS_REVIEW),
        SOURCE_SCOPE_CHANGED(Eligibility.NEEDS_REVIEW),
        RETENTION_DATE_UNVERIFIED(Eligibility.NEEDS_REVIEW),
        ARCHIVE_COPY_LIMIT(Eligibility.UNSUPPORTED), SOURCE_DELETE_UNSUPPORTED(Eligibility.UNSUPPORTED),
        SOURCE_ARCHIVE_UNSUPPORTED(Eligibility.UNSUPPORTED);

        private final Eligibility eligibility;

        Restriction(Eligibility eligibility) { this.eligibility = eligibility; }

        public Eligibility eligibility() { return eligibility; }
    }

    public record ScoreRange(double min, double max, long scoredObjects) {}
    public record DependencyAnalysis(boolean linksFound, DependencyCoverage coverage) {}
    public record Execution(boolean applicable, List<Restriction> prohibitions, List<Restriction> checks,
                            List<Restriction> unsupported) {}

    public record ObjectFacts(String path, Long sizeBytes, String sha256, String versionTag, Instant createdAt, Instant modifiedAt,
                              Double agingScore, double rotScore, String agingState, String usageReason,
                              UsageEvidence usage, List<Signal> signals, String piiStatus,
                              RetentionStatus retentionStatus, ConstraintFacts constraints,
                              Role role, String roleReason, Eligibility eligibility,
                              List<Restriction> restrictions, UUID archiveId, DependencyAnalysis dependencyAnalysis,
                              CalculationTrace calculationTrace) {
        public ObjectFacts(String path, Long sizeBytes, String sha256, String versionTag, Instant createdAt, Instant modifiedAt,
                           Double agingScore, double rotScore, String agingState, String usageReason,
                           UsageEvidence usage, List<Signal> signals, String piiStatus,
                           RetentionStatus retentionStatus, ConstraintFacts constraints,
                           Role role, String roleReason, Eligibility eligibility,
                           List<Restriction> restrictions, UUID archiveId, DependencyAnalysis dependencyAnalysis) {
            this(path, sizeBytes, sha256, versionTag, createdAt, modifiedAt, agingScore, rotScore, agingState,
                    usageReason, usage, signals, piiStatus, retentionStatus, constraints, role, roleReason,
                    eligibility, restrictions, archiveId, dependencyAnalysis, null);
        }
    }

    public record Detail(Recommendation recommendation, List<ObjectFacts> objects, List<Similarity> similarities,
                         String basisFingerprint, RecommendationDecision decision, Integer basisVersion) {}

    public record Summary(int total, Map<Type, Long> byType, Long potentialSavingsBytes, Long archiveBytes,
                          Long theoreticalExcessBytes, Long executableSavingsBytes,
                          long requiresReview, long blocked, long unsupported, VolumeUncertainty volumeUncertainty,
                          Long reviewBytes, long reviewUnknown, Long archiveReviewBytes, long archiveReviewUnknown) {
        public Summary(int total, Map<Type, Long> byType, Long potentialSavingsBytes, Long archiveBytes,
                       Long theoreticalExcessBytes, Long executableSavingsBytes,
                       long requiresReview, long blocked, long unsupported, VolumeUncertainty volumeUncertainty) {
            this(total, byType, potentialSavingsBytes, archiveBytes, theoreticalExcessBytes, executableSavingsBytes,
                    requiresReview, blocked, unsupported, volumeUncertainty, null, 0, null, 0);
        }
    }
    public record VolumeUncertainty(long potentialSavings, long executableSavings, long archive) {}

    public record Page(UUID requestId, Summary summary, List<Recommendation> items, Long nextOffset,
                       Map<Status, Long> byStatus, boolean decisionsWritable, Map<UUID, List<FilePreview>> filePreviews) {
        public Page(UUID requestId, Summary summary, List<Recommendation> items, Long nextOffset,
                    Map<Status, Long> byStatus, boolean decisionsWritable) {
            this(requestId, summary, items, nextOffset, byStatus, decisionsWritable, Map.of());
        }
    }
    public record FilePreview(String path, Long sizeBytes, Instant modifiedAt, Role role) {}
}
