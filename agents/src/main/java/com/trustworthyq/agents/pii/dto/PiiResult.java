package com.trustworthyq.agents.pii.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Set;

public record PiiResult(Status status, Set<String> categories, Set<String> detectors,
                        @JsonProperty("scan_complete") boolean scanComplete,
                        @JsonProperty("scanner_version") String scannerVersion,
                        @JsonProperty("confirmed_categories") Set<String> confirmedCategories,
                        @JsonProperty("review_categories") Set<String> reviewCategories) {
    public enum Status {
        DETECTED, REVIEW_REQUIRED, NOT_DETECTED, PARTIAL, UNSUPPORTED, ERROR, NOT_SCANNED
    }
}
