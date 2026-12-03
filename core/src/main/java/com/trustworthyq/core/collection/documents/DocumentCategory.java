package com.trustworthyq.core.collection.documents;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public enum DocumentCategory {
    CONTRACT("договор", "контракт", "contract"),
    ACT("акт", "acceptance", "акт выполненных работ", "акт приёмки", "акт приемки"),
    QUESTIONNAIRE("анкета", "questionnaire"),
    ORDER("приказ", "приказываю"),
    ACCOUNTING("учетная политика", "учётная политика", "счет-фактура", "invoice");

    private final String[] indicators;
    private final Pattern filenamePattern;
    private final Set<UUID> contentIds;

    DocumentCategory(String... indicators) {
        this.indicators = indicators;
        this.filenamePattern = Pattern.compile("(?<![\\p{L}\\p{N}])(?:"
                + Arrays.stream(indicators).map(Pattern::quote).collect(Collectors.joining("|"))
                + ")(?![\\p{L}\\p{N}])");
        this.contentIds = Arrays.stream(indicators).filter(term -> term.length() > 3)
                .map(this::ruleId).collect(Collectors.toUnmodifiableSet());
    }

    static void register(Map<UUID, String> rules) {
        for (var category : values()) for (String term : category.indicators) {
            if (term.length() > 3) rules.put(category.ruleId(term), term);
        }
    }

    UUID ruleId(String term) {
        return UUID.nameUUIDFromBytes(("dacs-document-category:" + name() + ":" + term).getBytes(StandardCharsets.UTF_8));
    }

    boolean sharesNameIndicator(String query, String filename) {
        var matches = filenamePattern.matcher(query.toLowerCase(Locale.ROOT)).results()
                .map(java.util.regex.MatchResult::group).collect(Collectors.toSet());
        return filenamePattern.matcher(filename.toLowerCase(Locale.ROOT)).results()
                .map(java.util.regex.MatchResult::group).anyMatch(matches::contains);
    }

    static Classification classify(String path, Set<UUID> evidence, DocumentCategory confirmed) {
        int separator = path.lastIndexOf('/');
        String normalized = path.substring(separator + 1).toLowerCase(Locale.ROOT);
        var directories = separator < 0 ? Set.<String>of()
                : Arrays.stream(path.substring(0, separator).toLowerCase(Locale.ROOT).split("/")).collect(Collectors.toSet());
        var matches = Arrays.stream(values()).map(category -> {
            boolean filename = category.filenamePattern.matcher(normalized).find();
            boolean content = category.contentIds.stream().anyMatch(evidence::contains);
            boolean folder = directories.contains(switch (category) {
                case CONTRACT -> "contracts";
                case ACT -> "acts";
                case QUESTIONNAIRE -> "questionnaires";
                case ORDER -> "orders";
                case ACCOUNTING -> "accounting";
            });
            return new Evidence(category, filename, folder, content);
        }).filter(match -> match.filename() || match.path() || match.content()).toList();
        if (confirmed != null) return new Classification(confirmed, State.CONFIRMED, matches);
        var named = matches.stream().filter(Evidence::filename).toList();
        var located = matches.stream().filter(Evidence::path).toList();
        var preferred = !named.isEmpty() ? named : !located.isEmpty() ? located : matches;
        return preferred.size() == 1 ? new Classification(preferred.getFirst().category(), State.SUGGESTED, matches)
                : new Classification(null, State.UNKNOWN, matches);
    }

    public enum State { SUGGESTED, CONFIRMED, UNKNOWN }
    public record Evidence(DocumentCategory category, boolean filename, boolean path, boolean content) {}
    public record Classification(DocumentCategory category, State state, java.util.List<Evidence> evidence) {}
}
