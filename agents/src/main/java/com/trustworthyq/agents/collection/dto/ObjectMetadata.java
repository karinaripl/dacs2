package com.trustworthyq.agents.collection.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.trustworthyq.agents.pii.dto.PiiResult;

import java.time.Instant;
import java.util.List;

public record ObjectMetadata(String path, String extension, long sizeBytes, Instant creationTime,
                      Instant modificationTime, Instant lastAccessTime, Owner owner,
                      List<AccessGrant> accessRights, String sha256, String simhash,
                      AccessStatistics accessStatistics,
                      @JsonInclude(JsonInclude.Include.NON_NULL) PiiResult pii, DocumentEvidence documentEvidence,
                      @JsonInclude(JsonInclude.Include.NON_NULL) String sourceVersionId) {
    public ObjectMetadata(String path, String extension, long sizeBytes, Instant creationTime,
                          Instant modificationTime, Instant lastAccessTime, Owner owner,
                          List<AccessGrant> accessRights, String sha256, String simhash,
                          AccessStatistics accessStatistics, PiiResult pii, DocumentEvidence documentEvidence) {
        this(path, extension, sizeBytes, creationTime, modificationTime, lastAccessTime, owner, accessRights,
                sha256, simhash, accessStatistics, pii, documentEvidence, null);
    }

    public record Owner(String id, String displayName) {
    }

    public record AccessGrant(String type, String principal, String permission) {
    }

    public record AccessStatistics(long successfulReads, Instant lastReadTime, Instant coverageStart, Instant coverageEnd,
                                   String quality, String qualityReason,
                                   @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> evidenceIds,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) String lastReadEvidenceId,
                                   boolean evidenceIdsTruncated,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) String coverageEvidenceId) {
        public AccessStatistics {
            evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
        }

        public AccessStatistics(long successfulReads, Instant lastReadTime, Instant coverageStart, Instant coverageEnd,
                                String quality, String qualityReason, List<String> evidenceIds,
                                String lastReadEvidenceId, boolean evidenceIdsTruncated) {
            this(successfulReads, lastReadTime, coverageStart, coverageEnd, quality, qualityReason, evidenceIds,
                    lastReadEvidenceId, evidenceIdsTruncated, null);
        }

        public AccessStatistics(long successfulReads, Instant lastReadTime, Instant coverageStart, Instant coverageEnd,
                                String quality, String qualityReason) {
            this(successfulReads, lastReadTime, coverageStart, coverageEnd, quality, qualityReason, List.of(), null, false);
        }

        public AccessStatistics(long successfulReads, Instant lastReadTime, Instant coverageStart, Instant coverageEnd) {
            this(successfulReads, lastReadTime, coverageStart, coverageEnd,
                    "INCOMPLETE", "AUDIT_QUALITY_NOT_RECORDED", List.of(), null, false);
        }
    }
}
