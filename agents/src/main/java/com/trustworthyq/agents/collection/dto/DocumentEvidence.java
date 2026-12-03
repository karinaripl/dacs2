package com.trustworthyq.agents.collection.dto;

import java.util.Set;
import java.util.Map;
import java.util.UUID;

public record DocumentEvidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                               boolean complete, boolean text, String eTag, Set<String> textFingerprints,
                               Set<String> explicitLinks, Boolean contentRulesComplete,
                               Map<String, Set<Integer>> retentionEventYears) {
    public DocumentEvidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                            boolean complete, boolean text, String eTag, Set<String> textFingerprints,
                            Set<String> explicitLinks, Boolean contentRulesComplete) {
        this(references, evaluatedRules, matchingRules, complete, text, eTag, textFingerprints, explicitLinks, contentRulesComplete, Map.of());
    }
    public DocumentEvidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                            boolean complete, boolean text, String eTag, Set<String> textFingerprints) {
        this(references, evaluatedRules, matchingRules, complete, text, eTag, textFingerprints, Set.of(), null);
    }

    public DocumentEvidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                            boolean complete, boolean text, String eTag) {
        this(references, evaluatedRules, matchingRules, complete, text, eTag, Set.of(), Set.of(), null);
    }
}
