package com.trustworthyq.core.collection.documents;

import java.time.Year;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Machine evidence only. A preview never changes the confirmed retention calculation. */
public record RetentionEventEvidence(Status status, List<Integer> contentYears, List<Integer> filenameYears,
                                     DocumentIndex.RetentionCalculation preview) {
    private static final Pattern NAME_YEAR = Pattern.compile("(?<![\\p{L}\\p{N}])([12][0-9]{3})(?![\\p{L}\\p{N}])");

    public enum Status { MISSING, PROPOSED, CONFLICT }

    static RetentionEventEvidence from(RetentionCatalog.Policy policy, Set<Integer> values, String filename) {
        int currentYear = Year.now().getValue();
        var content = values.stream().filter(year -> year != null && year >= 1000 && year <= 2999).sorted().toList();
        var name = NAME_YEAR.matcher(filename).results().map(match -> Integer.parseInt(match.group(1)))
                .filter(year -> year <= currentYear).distinct().sorted().toList();
        if (content.isEmpty()) return new RetentionEventEvidence(Status.MISSING, List.of(), name, null);
        if (content.size() != 1 || content.getFirst() > currentYear || name.stream().anyMatch(year -> !content.contains(year))) {
            return new RetentionEventEvidence(Status.CONFLICT, content, name, null);
        }
        int year = content.getFirst();
        var start = policy.startDate(year);
        var preview = new DocumentIndex.RetentionCalculation(year, "DOCUMENT_EVENT_LABEL", start.toString(),
                start.plusYears(policy.minimumYears()).toString(), policy.minimumYears());
        return new RetentionEventEvidence(Status.PROPOSED, content, name, preview);
    }
}
