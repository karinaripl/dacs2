package com.trustworthyq.core.collection.documents;

import com.trustworthyq.core.collection.documents.DocumentTemplates.Template;
import com.trustworthyq.core.collection.repository.AgentResponseRepository.ScoringObject;
import com.trustworthyq.core.collection.scoring.AgingCalculator;
import com.trustworthyq.core.source.service.ImplService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class DocumentIndex {
    private final DatabaseClient database;
    private final JsonMapper json;
    private final ImplService implementations;
    private final DocumentTemplates templates;
    private final AgingCalculator aging;

    public Mono<Index> load(UUID owner, UUID impl, UUID run) {
        return load(owner, impl, run, false);
    }

    public Mono<Index> loadWithSimilarity(UUID owner, UUID impl, UUID run) {
        return load(owner, impl, run, true);
    }

    Mono<Index> load(UUID owner, UUID impl, UUID run, boolean includeSimilarity) {
        var lookup = database.sql("""
                SELECT r.id FROM collection_runs r
                JOIN agent_response_batches b ON b.request_id = r.id AND b.implementation_id = r.implementation_id
                WHERE r.owner_id = :owner AND r.implementation_id = :impl AND NOT r.dispatch_failed
                  AND (:run IS NULL OR r.id = :run)
                GROUP BY r.id
                HAVING count(*) FILTER (WHERE b.status = 'FAILED') = 0
                   AND max(b.batch_index) FILTER (WHERE b.status = 'COMPLETED')
                       = count(*) FILTER (WHERE b.status = 'BATCH')
                ORDER BY r.created_at DESC, r.id DESC LIMIT 1
                """).bind("owner", owner).bind("impl", impl);
        var bound = run == null ? lookup.bindNull("run", UUID.class) : lookup.bind("run", run);
        return implementations.findById(owner, impl).then(bound.map((row, ignored) -> row.get("id", UUID.class)).one())
                .switchIfEmpty(Mono.error(conflict("Выполните сбор документов для этого подключения.")))
                .flatMap(snapshot -> templates.list(owner).collectList().flatMap(rules -> database.sql("""
                        WITH objects AS (
                            SELECT metadata AS object, metadata->>'path' AS path,
                                   metadata->>'sha256' AS hash,
                                   (metadata->>'modificationTime')::timestamptz AS modified,
                                   batch_index, position, created_at
                            FROM visible_collection_objects
                            WHERE request_id = :run AND owner_id = :owner
                        ), ranked AS (
                            SELECT *, max(modified) OVER duplicates AS newest,
                                   count(*) OVER duplicates AS copies,
                                   first_value(path) OVER (
                                       PARTITION BY hash ORDER BY modified DESC NULLS LAST, path, batch_index, position
                                   ) AS preferred
                            FROM objects
                            WINDOW duplicates AS (PARTITION BY hash)
                        )
                        SELECT object::text AS object, created_at,
                               hash IS NOT NULL AND modified < newest AS newer_duplicate,
                               CASE WHEN hash IS NOT NULL AND copies > 1 THEN preferred END AS preferred
                        FROM ranked ORDER BY path
                        """).bind("run", snapshot).bind("owner", owner).map((row, ignored) -> {
                    var metadata = json.readTree(row.get("object", String.class));
                    var evidenceNode = metadata.path("documentEvidence");
                    if (evidenceNode.isObject() && !includeSimilarity) {
                        var reduced = evidenceNode.deepCopy();
                        if (reduced instanceof tools.jackson.databind.node.ObjectNode objectNode) {
                            objectNode.remove("textFingerprints");
                        }
                        evidenceNode = reduced;
                    }
                    var evidence = evidenceNode.isObject()
                            ? json.readValue(evidenceNode.toString(), Evidence.class) : null;
                    var createdAt = row.get("created_at", OffsetDateTime.class);
                    Instant asOf = createdAt == null ? Instant.now() : createdAt.toInstant();
                    boolean newerDuplicate = Boolean.TRUE.equals(row.get("newer_duplicate", Boolean.class));
                    String preferred = row.get("preferred", String.class);
                    var assessment = aging.assess(new ScoringObject(metadata, asOf, newerDuplicate, preferred));
                    return new Document(metadata.path("path").asString(null), instant(metadata.path("modificationTime")),
                            evidence, metadata.path("sha256").asString(null), fileFacts(metadata), assessment, preferred);
                }).all().collectList().map(files -> build(snapshot, rules, files, Instant.now()))));
    }

    private static Instant instant(tools.jackson.databind.JsonNode node) {
        if (!node.isString()) return null;
        try {
            return Instant.parse(node.asString());
        } catch (java.time.format.DateTimeParseException ignored) {
            return null;
        }
    }

    private static FileFacts fileFacts(tools.jackson.databind.JsonNode metadata) {
        var ownerNode = metadata.path("owner");
        Owner owner = ownerNode.isObject() ? new Owner(ownerNode.path("id").asString(null),
                ownerNode.path("displayName").asString(null)) : null;
        var rightsNode = metadata.path("accessRights");
        List<AccessGrant> rights = null;
        if (rightsNode.isArray()) {
            rights = new ArrayList<>();
            for (var item : rightsNode) {
                rights.add(new AccessGrant(item.path("type").asString(null),
                        item.path("principal").asString(null), item.path("permission").asString(null)));
            }
        }
        var accessNode = metadata.path("accessStatistics");
        AccessStatistics access = accessNode.isObject() ? new AccessStatistics(
                accessNode.path("successfulReads").isNumber() ? accessNode.path("successfulReads").asLong() : null,
                instant(accessNode.path("lastReadTime")), instant(accessNode.path("coverageStart")),
                instant(accessNode.path("coverageEnd"))) : null;
        var size = metadata.path("sizeBytes");
        return new FileFacts(metadata.path("extension").asString(null), size.isNumber() ? size.asLong() : null,
                instant(metadata.path("creationTime")), instant(metadata.path("modificationTime")),
                instant(metadata.path("lastAccessTime")), owner,
                rights, access, metadata.path("sha256").asString(null), metadata.path("simhash").asString(null));
    }

    static Index build(UUID snapshot, List<Template> rules, List<Document> files, Instant now) {
        Map<String, Document> documents = new LinkedHashMap<>();
        Map<String, List<String>> names = new HashMap<>();
        for (Document file : files) {
            if (file.path() != null && documents.putIfAbsent(file.path(), file) == null) {
                names.computeIfAbsent(filename(file.path()), ignored -> new ArrayList<>()).add(file.path());
            }
        }
        Map<String, Node> nodes = new LinkedHashMap<>();
        Map<String, Set<String>> incoming = new HashMap<>();
        Set<String> protectedPaths = new LinkedHashSet<>();
        boolean complete = true;
        for (Document file : documents.values()) {
            var evidence = file.evidence();
            complete &= evidence != null && evidence.complete() && evidence.text() && evidence.references() != null
                    && evidence.explicitLinks() != null;
            List<Match> matches = new ArrayList<>();
            boolean pending = false;
            for (Template rule : rules) {
                if (!contains(file.path(), rule.pathContains()) || !contains(filename(file.path()), rule.nameContains())) {
                    continue;
                }
                if (!rule.contentContains().isEmpty()) {
                    Set<UUID> evaluatedRules = evidence == null || evidence.evaluatedRules() == null
                            ? Set.of() : evidence.evaluatedRules();
                    Set<UUID> matchingRules = evidence == null || evidence.matchingRules() == null
                            ? Set.of() : evidence.matchingRules();
                    if (!evaluatedRules.contains(rule.id())) {
                        pending = true;
                        continue;
                    }
                    if (!matchingRules.contains(rule.id())) {
                        pending |= !evidence.complete();
                        continue;
                    }
                }
                Instant until = rule.retainUntil(file.modified());
                matches.add(new Match(rule.id(), rule.name(), until, until == null || now.isBefore(until)));
            }
            Set<String> links = new LinkedHashSet<>();
            Map<String, List<ReferenceProof>> linkEvidence = new LinkedHashMap<>();
            if (evidence != null) {
                Set<String> explicitLinks = evidence.explicitLinks() == null ? Set.of() : evidence.explicitLinks();
                Set<String> references = evidence.references() == null ? Set.of() : evidence.references();
                for (String reference : references) {
                    // A filename mentioned in prose is not proof of a directed dependency.
                    // Older records lack explicitLinks; keep their edges visible but mark them unclassified.
                    if (evidence.explicitLinks() != null && !explicitLinks.contains(reference)) continue;
                    String resolved = resolve(file.path(), reference, documents, names);
                    if (resolved != null && !resolved.equals(file.path())) {
                        if (links.add(resolved)) {
                            incoming.computeIfAbsent(resolved, ignored -> new LinkedHashSet<>()).add(file.path());
                        }
                        var proof = new ReferenceProof(reference,
                                evidence.explicitLinks() == null ? "REFERENCE_SOURCE_UNKNOWN"
                                        : explicitLinks.contains(reference) ? "DOCUMENT_LINK" : "FILE_MENTION");
                        var proofs = linkEvidence.computeIfAbsent(resolved, ignored -> new ArrayList<>());
                        if (!proofs.contains(proof)) proofs.add(proof);
                    }
                }
            }
            if (pending || matches.stream().anyMatch(Match::active)) protectedPaths.add(file.path());
            Set<String> fingerprints = evidence == null || evidence.textFingerprints() == null ? Set.of() : evidence.textFingerprints();
            nodes.put(file.path(), new Node(file.path(), matches, pending, links,
                    evidence == null ? null : evidence.eTag(), file.modified(), file.hash(), fingerprints,
                    linkEvidence, file.facts(), file.aging(), file.preferredPath()));
        }
        Set<String> blocked = closure(protectedPaths, incoming);
        return new Index(snapshot, nodes, incoming, blocked, complete);
    }

    private static boolean contains(String value, String term) {
        return value.toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT));
    }

    private static String filename(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static String resolve(String source, String reference, Map<String, Document> documents,
                                  Map<String, List<String>> names) {
        String target = reference.split("[?#]", 2)[0].replace('\\', '/');
        if (target.isBlank() || target.startsWith("//")) return null;
        if (documents.containsKey(target)) return target;
        if (target.contains("%")) {
            try {
                target = URLDecoder.decode(target.replace("+", "%2B"), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
            if (documents.containsKey(target)) return target;
        }
        if (target.contains(":")) return null;
        String root = source.startsWith("file:///") ? "file:///" : source.substring(0, source.indexOf('/', 5) + 1);
        String parent = source.substring(root.length(), source.lastIndexOf('/') + 1);
        var parts = new ArrayDeque<String>();
        for (String part : (target.startsWith("/") ? target : parent + target).split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                if (parts.isEmpty()) return null;
                parts.removeLast();
            } else parts.addLast(part);
        }
        String candidate = root + String.join("/", parts);
        if (documents.containsKey(candidate)) return candidate;
        List<String> byName = names.get(target);
        return byName != null && byName.size() == 1 ? byName.getFirst() : null;
    }

    private static Set<String> closure(Collection<String> initial, Map<String, Set<String>> incoming) {
        Set<String> seen = new LinkedHashSet<>(initial);
        var queue = new ArrayDeque<>(initial);
        while (!queue.isEmpty()) {
            for (String parent : incoming.getOrDefault(queue.removeFirst(), Set.of())) {
                if (seen.add(parent)) queue.addLast(parent);
            }
        }
        return seen;
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    record Document(String path, Instant modified, Evidence evidence, String hash, FileFacts facts,
                    AgingCalculator.Assessment aging, String preferredPath) {
        Document(String path, Instant modified, Evidence evidence, String hash) {
            this(path, modified, evidence, hash, null, null, null);
        }
    }
    record Evidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                    boolean complete, boolean text, String eTag, Set<String> textFingerprints,
                    Set<String> explicitLinks) {
        Evidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                 boolean complete, boolean text, String eTag, Set<String> textFingerprints) {
            this(references, evaluatedRules, matchingRules, complete, text, eTag, textFingerprints, Set.of());
        }
        Evidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                 boolean complete, boolean text, String eTag) {
            this(references, evaluatedRules, matchingRules, complete, text, eTag, Set.of(), Set.of());
        }
    }
    record Node(String path, List<Match> matches, boolean pending, Set<String> links, String eTag,
                Instant modified, String hash, Set<String> fingerprints,
                Map<String, List<ReferenceProof>> linkEvidence, FileFacts facts,
                AgingCalculator.Assessment aging, String preferredPath) {}
    public record Match(UUID id, String name, Instant retainUntil, boolean active) {}
    public record Owner(String id, String displayName) {}
    public record AccessGrant(String type, String principal, String permission) {}
    public record AccessStatistics(Long successfulReads, Instant lastReadTime, Instant coverageStart, Instant coverageEnd) {}
    public record FileFacts(String extension, Long sizeBytes, Instant creationTime, Instant modificationTime,
                           Instant lastAccessTime,
                           Owner owner, List<AccessGrant> accessRights, AccessStatistics accessStatistics,
                           String sha256, String simhash) {}
    public record ReferenceProof(String value, String kind) {}
    public record ReferenceEdge(String fromPath, String toPath, String direction, String algorithm,
                                List<ReferenceProof> evidence) {}
    public record Item(String path, List<Match> templates, boolean needsScan, boolean deleteBlocked,
                       Set<String> references, Set<String> referencedBy, List<Related> related,
                       FileFacts facts, AgingCalculator.Assessment aging, String preferredPath,
                       List<ReferenceEdge> referenceEdges, int relatedTotal, Long relatedNextOffset,
                       boolean relatedComplete) {}
    public record Related(String path, String kind, int sharedFragments, String basis, String algorithm,
                          Double similarityPercent, String preferredPath, String preferredReason, int groupSize) {}
    public record Similarity(String firstPath, String secondPath, int sharedFragments) {}
    public record Page(UUID runId, List<Item> items, Long nextOffset, boolean complete) {}
    public record Graph(UUID runId, List<Item> items, List<GraphEdge> edges, boolean complete) {}
    public record GraphEdge(String fromPath, String toPath, String kind, boolean directed,
                            int sharedFragments, String basis, String algorithm,
                            List<ReferenceProof> evidence) {}

    public record ConstraintFacts(List<Match> templates, boolean needsScan, boolean protectedByRetentionOrDependency,
                                  boolean graphComplete, Set<String> references, Set<String> referencedBy) {}

    public record Index(UUID runId, Map<String, Node> nodes, Map<String, Set<String>> incoming,
                        Set<String> blocked, boolean complete) {
        public Graph graph() {
            var relationIndex = new RelatedDocuments(nodes.values(), nodes.values(),
                    Math.min(RelatedDocuments.MAX_GRAPH_POSTINGS, nodes.size()));
            Map<String, GraphEdge> edges = new TreeMap<>();
            boolean graphComplete = complete;

            for (Node node : nodes.values()) {
                node.linkEvidence().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                    List<ReferenceProof> evidence = entry.getValue().stream()
                            .filter(proof -> "DOCUMENT_LINK".equals(proof.kind())).toList();
                    if (!evidence.isEmpty()) {
                        var edge = new GraphEdge(node.path(), entry.getKey(), "DOCUMENT_REFERENCE", true,
                                0, "Явная ссылка в документе", "DOCUMENT_REFERENCE_EXTRACTION_V1", evidence);
                        edges.put(edgeKey(edge), edge);
                    }
                });

                long offset = 0;
                RelatedDocuments.Result page;
                do {
                    page = relationIndex.find(node, "ALL", offset, 100);
                    graphComplete &= page.complete();
                    for (Related related : page.items()) {
                        String first = node.path().compareTo(related.path()) < 0 ? node.path() : related.path();
                        String second = first.equals(node.path()) ? related.path() : node.path();
                        var edge = new GraphEdge(first, second, related.kind(), false, related.sharedFragments(),
                                related.basis(), related.algorithm(), List.of());
                        edges.putIfAbsent(edgeKey(edge), edge);
                    }
                    Long next = page.nextOffset();
                    if (next == null || next <= offset) break;
                    offset = next;
                } while (true);
            }

            boolean resultComplete = graphComplete;
            List<Item> items = nodes.values().stream().map(node -> {
                Set<String> inbound = incoming.getOrDefault(node.path(), Set.of());
                return new Item(node.path(), List.copyOf(node.matches()), node.pending(), blocked.contains(node.path()),
                        Set.copyOf(node.links()), Set.copyOf(inbound), List.of(), node.facts(), node.aging(),
                        node.preferredPath(), referenceEdges(node, inbound), 0, null, resultComplete);
            }).toList();
            return new Graph(runId, items, List.copyOf(edges.values()), resultComplete);
        }

        private static String edgeKey(GraphEdge edge) {
            String first = edge.directed() ? edge.fromPath()
                    : edge.fromPath().compareTo(edge.toPath()) <= 0 ? edge.fromPath() : edge.toPath();
            String second = edge.directed() ? edge.toPath()
                    : first.equals(edge.fromPath()) ? edge.toPath() : edge.fromPath();
            return edge.kind() + "\u0000" + first + "\u0000" + second;
        }

        public Optional<ConstraintFacts> constraintFacts(String path) {
            return Optional.ofNullable(nodes.get(path)).map(node -> new ConstraintFacts(
                    List.copyOf(node.matches()), node.pending(), blocked.contains(path), complete,
                    Set.copyOf(node.links()), Set.copyOf(incoming.getOrDefault(path, Set.of()))));
        }

        public List<Similarity> similarDocuments() {
            var selected = nodes.values().stream().filter(node -> !node.fingerprints().isEmpty()).toList();
            var related = new RelatedDocuments(nodes.values(), selected);
            Set<Similarity> pairs = new LinkedHashSet<>();
            for (Node node : selected) {
                for (Related match : related.textMatches(node)) {
                    String first = node.path().compareTo(match.path()) < 0 ? node.path() : match.path();
                    String second = first.equals(node.path()) ? match.path() : node.path();
                    pairs.add(new Similarity(first, second, match.sharedFragments()));
                }
            }
            return List.copyOf(pairs);
        }

        public Page page(String search, String mode, long offset, int requestedLimit) {
            return page(search, mode, offset, requestedLimit, 0, "ALL");
        }

        public Page page(String search, String mode, long offset, int requestedLimit,
                         long relatedOffset, String relationType) {
            int limit = Math.clamp(requestedLimit, 1, 100);
            long start = Math.max(0, offset);
            boolean graph = "graph".equals(mode) || "linked".equals(mode);
            var matching = nodes.values().stream().filter(node -> contains(node.path(), search))
                    .filter(node -> !"matched".equals(mode) || node.pending() || !node.matches().isEmpty())
                    .filter(node -> !"linked".equals(mode) || !node.links().isEmpty() || incoming.containsKey(node.path()));
            if ("graph".equals(mode)) {
                matching = matching.sorted(Comparator.comparingInt(node ->
                        !node.links().isEmpty() || incoming.containsKey(node.path()) ? 0 : !node.fingerprints().isEmpty() ? 1 : 2));
            }
            var selected = matching.skip(start).limit(limit + 1L).toList();
            RelatedDocuments related = graph && !selected.isEmpty() ? new RelatedDocuments(nodes.values(), selected) : null;
            var items = selected.stream()
                    .map(node -> {
                        Set<String> inbound = incoming.getOrDefault(node.path(), Set.of());
                        RelatedDocuments.Result relatedResult = new RelatedDocuments.Result(List.of(), 0, null, true);
                        if (related != null) {
                            relatedResult = related.find(node, relationType, relatedOffset, 12);
                        }
                        return new Item(node.path(), node.matches(), node.pending(), blocked.contains(node.path()),
                                node.links(), inbound, relatedResult.items(), graph ? node.facts() : null,
                                graph ? node.aging() : null, graph ? node.preferredPath() : null,
                                graph ? referenceEdges(node, inbound) : List.of(), relatedResult.total(), relatedResult.nextOffset(),
                                relatedResult.complete());
                    }).toList();
            return new Page(runId, items.stream().limit(limit).toList(), items.size() > limit ? start + limit : null, complete);
        }

        private List<ReferenceEdge> referenceEdges(Node node, Set<String> inbound) {
            var edges = new ArrayList<ReferenceEdge>();
            node.linkEvidence().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                    edges.add(new ReferenceEdge(node.path(), entry.getKey(), "OUTGOING",
                            "DOCUMENT_REFERENCE_EXTRACTION_V1", List.copyOf(entry.getValue()))));
            inbound.stream().sorted().forEach(sourcePath -> {
                Node source = nodes.get(sourcePath);
                if (source == null) return;
                var proofs = source.linkEvidence().get(node.path());
                if (proofs != null) edges.add(new ReferenceEdge(sourcePath, node.path(), "INCOMING",
                        "DOCUMENT_REFERENCE_EXTRACTION_V1", List.copyOf(proofs)));
            });
            return List.copyOf(edges);
        }

        public void requireArchivable(String path, String eTag) {
            checkRetention(requireCurrent(path, eTag));
        }

        public FileVersion fileVersionForArchive(String path) {
            Node node = nodes.get(path);
            if (node == null || node.hash() == null || node.modified() == null) {
                throw conflict("Файл отсутствует в последнем сборе. Запустите сбор заново.");
            }
            checkRetention(node);
            return new FileVersion(node.hash(), node.modified());
        }

        private void checkRetention(Node node) {
            if (node.pending() || node.matches().stream().anyMatch(Match::active)) {
                throw conflict("Документ защищён сроком хранения или ожидает проверки по шаблону.");
            }
        }

        public Set<String> deletionPaths(String path, String eTag, boolean cascade) {
            requireCurrent(path, eTag);
            if (!complete) throw conflict("Сбор ссылок неполный. Удаление заблокировано.");
            Set<String> related = cascade ? closure(List.of(path), incoming) : Set.of(path);
            if (related.stream().anyMatch(blocked::contains)) {
                throw conflict("Срок хранения блокирует удаление документа или связанных документов.");
            }
            return related;
        }

        public Instant scannedModification(String path, String eTag) {
            return requireCurrent(path, eTag).modified();
        }

        private Node requireCurrent(String path, String eTag) {
            Node node = nodes.get(path);
            if (node == null || node.eTag() == null || !Objects.equals(node.eTag(), eTag)) {
                throw conflict("Документ изменился или отсутствует в последнем сборе. Запустите сбор заново.");
            }
            return node;
        }
    }

    public record FileVersion(String sha256, Instant modified) {}
}
