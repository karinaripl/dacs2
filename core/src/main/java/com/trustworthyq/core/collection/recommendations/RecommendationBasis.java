package com.trustworthyq.core.collection.recommendations;

import com.trustworthyq.core.collection.documents.DocumentIndex.ConstraintFacts;
import com.trustworthyq.core.collection.documents.DocumentIndex.Match;
import com.trustworthyq.core.collection.documents.DocumentIndex.Similarity;
import com.trustworthyq.core.collection.recommendations.Recommendation.*;
import com.trustworthyq.core.collection.scoring.AgingCalculator.UsageBasis;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
class RecommendationBasis {
    static final int VERSION = 2;
    private final JsonMapper json;

    String fingerprint(Detail detail) {
        var card = detail.recommendation();
        var files = detail.objects().stream().sorted(Comparator.comparing(ObjectFacts::path))
                .map(file -> analyticalObject(card.type(), file)).toList();
        return digest(new AnalyticalBasis(VERSION, card.type(), card.finding(), card.evidence(),
                files, orderedSimilarities(detail)));
    }

    boolean matches(Detail detail, String storageBasis, String stored, String current) {
        if (stored.equals(current)) return true;
        boolean compatible = switch (detail.recommendation().finding()) {
            case IDENTICAL_CONTENT, AUDITED_INACTIVITY, EMPTY_TEMPORARY_FILE, SHARED_TEXT_FRAGMENTS,
                    RESCAN, AUDIT_COVERAGE, COOLING_USAGE -> true;
            default -> false;
        };
        return compatible && stored.equals(legacyFingerprint(detail, storageBasis));
    }

    private static AnalyticalObject analyticalObject(Type type, ObjectFacts file) {
        boolean similarity = type == Type.REVIEW_SIMILAR_FILES;
        var version = new Version(file.sha256(), file.versionTag(), similarity ? null : file.modifiedAt(), file.sizeBytes());
        var usage = similarity ? null : new AnalyticalUsage(file.usage().basis(), file.usageReason(), file.agingState());
        var constraints = file.constraints();
        var protection = similarity ? null : new AnalyticalProtection(file.retentionStatus(),
                file.dependencyAnalysis().coverage(),
                constraints == null ? List.of() : constraints.templates().stream().sorted(Comparator.comparing(Match::id))
                        .map(match -> new Retention(match.id(), match.retainUntil(), match.active())).toList(),
                constraints == null ? List.of() : constraints.references().stream().sorted().toList(),
                constraints == null ? List.of() : constraints.referencedBy().stream().sorted().toList());
        List<String> signals = similarity ? List.of() : file.signals().stream().map(signal -> signal.rule()).sorted().toList();
        return new AnalyticalObject(file.path(), version, usage, protection, file.role(), signals);
    }

    private static List<Similarity> orderedSimilarities(Detail detail) {
        return detail.similarities().stream().sorted(Comparator.comparing(Similarity::firstPath)
                .thenComparing(Similarity::secondPath).thenComparingInt(Similarity::sharedFragments)).toList();
    }

    private String legacyFingerprint(Detail detail, String storageBasis) {
        Recommendation card = detail.recommendation();
        var objects = detail.objects().stream().sorted(Comparator.comparing(ObjectFacts::path))
                .map(file -> objectBasis(card.type(), file)).toList();
        return digest(new Basis(card.type(), card.eligibility(), card.confidence(),
                physical(card.type()) ? storageBasis : null, objects, orderedSimilarities(detail)));
    }

    private String digest(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static ObjectBasis objectBasis(Type type, ObjectFacts file) {
        boolean physical = physical(type);
        var version = physical || type == Type.REVIEW_SIMILAR_FILES
                ? new Version(file.sha256(), file.versionTag(), physical ? file.modifiedAt() : null, file.sizeBytes())
                : null;
        var usage = type == Type.REVIEW_SIMILAR_FILES ? null : new Usage(file.usage().basis(), file.usageReason(),
                file.agingState(), file.usage().recentFilesystemAccessHint(),
                physical && file.usage().basis() == UsageBasis.RECENT_AUDIT_READ ? file.usage().lastAuditRead() : null);
        boolean similarity = type == Type.REVIEW_SIMILAR_FILES;
        boolean retentionReview = !similarity && file.restrictions().contains(Restriction.RESCAN_REQUIRED);
        var protection = physical || retentionReview ? protection(file) : null;
        // Before review conditions were displayed, the legacy basis only included rescan for manual cards.
        List<Restriction> restrictions = List.of();
        if (type == Type.REVIEW_REQUIRED && retentionReview) {
            restrictions = List.of(Restriction.RESCAN_REQUIRED);
        } else if (physical && file.role() != Role.KEEP) {
            restrictions = file.restrictions().stream().sorted().toList();
        }
        return new ObjectBasis(file.path(), version, usage, protection, file.role(), file.eligibility(),
                restrictions,
                file.role() == Role.REMOVAL_CANDIDATE ? file.archiveId() : null);
    }

    private static boolean physical(Type type) {
        return type == Type.ARCHIVE || type == Type.DELETE || type == Type.REMOVE_DUPLICATES;
    }

    private static Protection protection(ObjectFacts file) {
        ConstraintFacts facts = file.constraints();
        if (facts == null) return new Protection(file.retentionStatus(), null, null, null, List.of(), List.of(), List.of());
        var legacyRetention = facts.templates().stream().anyMatch(Match::active) ? RetentionStatus.ACTIVE : file.retentionStatus();
        return new Protection(legacyRetention, facts.needsScan(), facts.protectedByRetentionOrDependency(),
                facts.graphComplete(), facts.templates().stream().sorted(Comparator.comparing(Match::id))
                        .map(match -> new Retention(match.id(), match.retainUntil(), match.active())).toList(),
                facts.references().stream().sorted().toList(), facts.referencedBy().stream().sorted().toList());
    }

    private record Basis(Type type, Eligibility eligibility, Confidence confidence, String storage, List<ObjectBasis> objects,
                         List<Similarity> similarities) {}
    private record ObjectBasis(String path, Version version, Usage usage, Protection protection,
                               Role role, Eligibility eligibility, List<Restriction> restrictions, UUID archiveId) {}
    private record Version(String sha256, String eTag, Instant modified, Long sizeBytes) {}
    private record Usage(UsageBasis basis, String reason, String agingState, boolean filesystemHint, Instant recentAuditRead) {}
    private record Protection(RetentionStatus retentionStatus, Boolean needsScan, Boolean protectedByGraph, Boolean graphComplete,
                              List<Retention> templates, List<String> references, List<String> referencedBy) {}
    private record Retention(UUID id, Instant until, boolean active) {}
    private record AnalyticalBasis(int version, Type type, Finding finding, Evidence evidence,
                                   List<AnalyticalObject> objects, List<Similarity> similarities) {}
    private record AnalyticalObject(String path, Version version, AnalyticalUsage usage, AnalyticalProtection protection,
                                    Role role, List<String> signals) {}
    private record AnalyticalUsage(UsageBasis basis, String reason, String agingState) {}
    private record AnalyticalProtection(RetentionStatus retention, DependencyCoverage dependencyCoverage,
                                        List<Retention> templates, List<String> references, List<String> referencedBy) {}
}
