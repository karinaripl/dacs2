package com.trustworthyq.core.collection.documents;

import com.trustworthyq.core.collection.documents.DocumentIndex.Node;
import com.trustworthyq.core.collection.documents.DocumentIndex.Related;

import java.util.*;

final class RelatedDocuments {
    private static final int MAX_POSTINGS = 32;
    static final int MAX_GRAPH_POSTINGS = 256;
    private static final int DEFAULT_PAGE_SIZE = 12;
    private static final String EMPTY_FILE_HASH = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private final Map<String, List<Node>> copies = new HashMap<>();
    private final Map<String, List<Node>> fingerprints = new HashMap<>();
    private final Set<String> truncatedFingerprints = new HashSet<>();
    private final int maxPostings;

    RelatedDocuments(Collection<Node> nodes, Collection<Node> selected) {
        this(nodes, selected, MAX_POSTINGS);
    }

    RelatedDocuments(Collection<Node> nodes, Collection<Node> selected, int maxPostings) {
        this.maxPostings = Math.max(1, maxPostings);
        for (Node node : selected) {
            if (node.hash() != null && !node.hash().equals(EMPTY_FILE_HASH)) {
                copies.putIfAbsent(node.hash(), new ArrayList<>());
            }
            node.fingerprints().forEach(hash -> fingerprints.putIfAbsent(hash, new ArrayList<>()));
        }
        for (Node node : nodes) {
            indexCopy(node);
            node.fingerprints().forEach(hash -> indexFingerprint(hash, node));
        }
    }

    private void indexCopy(Node node) {
        var postings = copies.get(node.hash());
        if (postings != null) postings.add(node);
    }

    private void indexFingerprint(String hash, Node node) {
        var postings = fingerprints.get(hash);
        if (postings == null) return;
        if (postings.size() < maxPostings) postings.add(node);
        else truncatedFingerprints.add(hash);
    }

    Result find(Node source, String relationType, long requestedOffset, int requestedLimit) {
        long offset = Math.max(0, requestedOffset);
        int limit = Math.clamp(requestedLimit, 1, 100);
        boolean textRelationshipsRequested = relationType == null || relationType.isBlank() || "ALL".equals(relationType)
                || "SHARED_IDENTIFIERS".equals(relationType) || "SHARED_FRAGMENTS".equals(relationType);
        boolean complete = !textRelationshipsRequested
                || source.fingerprints().stream().noneMatch(truncatedFingerprints::contains);
        Map<String, Related> results = new LinkedHashMap<>();

        List<Node> duplicateGroup = copies.getOrDefault(source.hash(), List.of());
        if (!EMPTY_FILE_HASH.equals(source.hash()) && source.hash() != null && duplicateGroup.size() > 1) {
            String preferred = duplicateGroup.stream().map(Node::preferredPath).filter(Objects::nonNull).findFirst().orElse(null);
            for (Node copy : duplicateGroup) {
                if (!copy.path().equals(source.path())) {
                    results.put(copy.path(), new Related(copy.path(), "IDENTICAL_CONTENT", 0,
                            "Совпадает SHA-256", "SHA-256", null, preferred,
                            "Более поздняя дата изменения; при равенстве — путь", duplicateGroup.size()));
                }
            }
        }

        Map<Node, Integer> sharedFragments = new IdentityHashMap<>();
        Map<Node, Integer> sharedIdentifiers = new IdentityHashMap<>();
        for (String hash : source.fingerprints()) {
            List<Node> postings = fingerprints.get(hash);
            if (postings == null) continue;
            if (truncatedFingerprints.contains(hash)) complete = false;
            for (Node target : postings) {
                if (target.path().equals(source.path()) || results.containsKey(target.path())
                        || source.hash() != null && source.hash().equals(target.hash())) continue;
                var matches = hash.startsWith("id:") ? sharedIdentifiers : sharedFragments;
                matches.merge(target, 1, Integer::sum);
            }
        }
        sharedIdentifiers.forEach((target, count) -> results.putIfAbsent(target.path(), new Related(target.path(),
                "SHARED_IDENTIFIERS", count, "Совпали отпечатки извлечённых идентификаторов",
                "DOCUMENT_IDENTIFIER_FINGERPRINT_V1", null, null, null, 0)));
        sharedFragments.forEach((target, count) -> {
            long smaller = Math.min(phraseCount(source), phraseCount(target));
            if (count >= 4 && count * 100L >= smaller * 20L) {
                results.putIfAbsent(target.path(), new Related(target.path(), "SHARED_FRAGMENTS", count,
                        "Совпали отпечатки четырёхсловных фрагментов; процент сходства не рассчитывается",
                        "FOUR_WORD_FINGERPRINT_V1", null, null, null, 0));
            }
        });

        var ordered = results.values().stream()
                .filter(link -> matchesFilter(link.kind(), relationType))
                .sorted(Comparator.comparingInt((Related link) -> switch (link.kind()) {
                            case "IDENTICAL_CONTENT" -> 0;
                            case "SHARED_IDENTIFIERS" -> 1;
                            default -> 2;
                        })
                        .thenComparing(Comparator.comparingInt(Related::sharedFragments).reversed())
                        .thenComparing(Related::path))
                .toList();
        int start = (int) Math.min(offset, ordered.size());
        int end = Math.min(ordered.size(), start + limit);
        Long next = end < ordered.size() ? (long) end : null;
        return new Result(ordered.subList(start, end), ordered.size(), next, complete);
    }

    List<Related> textMatches(Node source) {
        return find(source, "SHARED_FRAGMENTS", 0, DEFAULT_PAGE_SIZE).items();
    }

    private static boolean matchesFilter(String kind, String filter) {
        return filter == null || filter.isBlank() || "ALL".equals(filter) || kind.equals(filter);
    }

    private static long phraseCount(Node node) {
        return node.fingerprints().stream().filter(hash -> !hash.startsWith("id:")).count();
    }

    record Result(List<Related> items, int total, Long nextOffset, boolean complete) {
    }
}
