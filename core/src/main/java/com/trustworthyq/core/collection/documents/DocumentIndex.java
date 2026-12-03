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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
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
                               CASE WHEN hash IS NULL OR modified IS NULL THEN NULL ELSE modified < newest END AS newer_duplicate,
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
                    Boolean newerDuplicate = row.get("newer_duplicate", Boolean.class);
                    String preferred = row.get("preferred", String.class);
                    var assessment = aging.assess(new ScoringObject(metadata, asOf, newerDuplicate, preferred));
                    return new Document(metadata.path("path").asString(null), instant(metadata.path("modificationTime")),
                            evidence, metadata.path("sha256").asString(null), fileFacts(metadata), assessment, preferred);
                }).all().collectList().zipWith(confirmations(owner, impl)).zipWith(categories(owner, impl))
                        .map(result -> build(snapshot, rules, result.getT1().getT1(), Instant.now(),
                                result.getT1().getT2(), result.getT2()))));
    }

    record CategoryKey(String pathKey, String hash) {}

    private Mono<Map<CategoryKey, DocumentCategory>> categories(UUID owner, UUID impl) {
        return database.sql("""
                SELECT path_key, sha256, category FROM document_categories
                WHERE owner_id = :owner AND implementation_id = :impl
                """).bind("owner", owner).bind("impl", impl)
                .map((row, ignored) -> Map.entry(new CategoryKey(row.get("path_key", String.class),
                        row.get("sha256", String.class)), DocumentCategory.valueOf(row.get("category", String.class))))
                .all().collectMap(Map.Entry::getKey, Map.Entry::getValue);
    }

    Mono<Void> confirmCategory(UUID owner, UUID impl, UUID run, String path, DocumentCategory category) {
        if (run == null || path == null || category == null) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите сбор, документ и категорию."));
        }
        return load(owner, impl, run).flatMap(index -> {
            var node = index.nodes().get(path);
            if (node == null || node.hash() == null || !node.hash().matches("[0-9a-fA-F]{64}")) {
                return Mono.error(conflict("Для подтверждения нужен документ с SHA-256 в выбранном сборе."));
            }
            return database.sql("""
                    INSERT INTO document_categories (owner_id, implementation_id, path_key, sha256, category)
                    VALUES (:owner, :impl, :path, :hash, :category)
                    ON CONFLICT (owner_id, implementation_id, path_key, sha256)
                    DO UPDATE SET category = EXCLUDED.category
                    """).bind("owner", owner).bind("impl", impl).bind("path", pathKey(path))
                    .bind("hash", node.hash()).bind("category", category.name()).fetch().rowsUpdated().then();
        });
    }

    private Mono<Map<ConfirmationKey, Confirmation>> confirmations(UUID owner, UUID impl) {
        return database.sql("""
                SELECT path_key, sha256, policy_id, event_year
                FROM document_retention_confirmations WHERE owner_id = :owner AND implementation_id = :impl
                """).bind("owner", owner).bind("impl", impl).map((row, ignored) -> new Confirmation(
                new ConfirmationKey(row.get("path_key", String.class), row.get("sha256", String.class),
                        row.get("policy_id", UUID.class)), row.get("event_year", Integer.class)))
                .all().collectMap(Confirmation::key);
    }

    Mono<Void> confirmPolicy(UUID owner, UUID impl, UUID run, String path, UUID policyId, Integer eventYear) {
        if (path == null || path.isBlank() || policyId == null || run == null
                || RetentionCatalog.POLICIES.stream().noneMatch(policy -> policy.id().equals(policyId))
                || (eventYear != null && (eventYear < 1 || eventYear > java.time.Year.now().getValue()))) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Проверьте выбранную политику и год события."));
        }
        return load(owner, impl, run).flatMap(index -> {
            Node node = index.nodes().get(path);
            if (node == null || node.hash() == null || !node.hash().matches("[0-9a-fA-F]{64}")) {
                return Mono.error(conflict("Для подтверждения нужен документ с SHA-256 в выбранном сборе."));
            }
            var statement = database.sql("""
                    INSERT INTO document_retention_confirmations
                        (owner_id, implementation_id, path_key, sha256, policy_id, event_year)
                    VALUES (:owner, :impl, :path, :hash, :policy, :year)
                    ON CONFLICT (owner_id, implementation_id, path_key, sha256, policy_id)
                    DO UPDATE SET event_year = COALESCE(EXCLUDED.event_year, document_retention_confirmations.event_year)
                    """).bind("owner", owner).bind("impl", impl).bind("path", pathKey(path))
                    .bind("hash", node.hash()).bind("policy", policyId);
            return (eventYear == null ? statement.bindNull("year", Integer.class) : statement.bind("year", eventYear))
                    .fetch().rowsUpdated().then();
        });
    }

    static String pathKey(String path) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(path.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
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
                instant(accessNode.path("coverageEnd")), accessNode.path("quality").asString("INCOMPLETE"),
                accessNode.path("qualityReason").asString(null)) : null;
        var size = metadata.path("sizeBytes");
        return new FileFacts(metadata.path("extension").asString(null), size.isNumber() ? size.asLong() : null,
                instant(metadata.path("creationTime")), instant(metadata.path("modificationTime")),
                instant(metadata.path("lastAccessTime")), owner,
                rights, access, metadata.path("sha256").asString(null), metadata.path("simhash").asString(null));
    }

    static Index build(UUID snapshot, List<Template> rules, List<Document> files, Instant now) {
        return build(snapshot, rules, files, now, Map.of());
    }

    static Index build(UUID snapshot, List<Template> rules, List<Document> files, Instant now,
                       Map<ConfirmationKey, Confirmation> confirmations) {
        return build(snapshot, rules, files, now, confirmations, Map.of());
    }

    static Index build(UUID snapshot, List<Template> rules, List<Document> files, Instant now,
                       Map<ConfirmationKey, Confirmation> confirmations, Map<CategoryKey, DocumentCategory> categories) {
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
        Set<String> pathsProtectedBeyondSuggestions = new LinkedHashSet<>();
        boolean complete = true;
        for (Document file : documents.values()) {
            var evidence = file.evidence();
            var classification = DocumentCategory.classify(file.path(),
                    evidence == null || evidence.matchingRules() == null ? Set.of() : evidence.matchingRules(),
                    categories.isEmpty() ? null : categories.get(new CategoryKey(pathKey(file.path()), file.hash())));
            complete &= evidence != null && evidence.complete() && evidence.text() && evidence.references() != null
                    && evidence.explicitLinks() != null;
            List<Match> matches = new ArrayList<>();
            boolean pending = false;
            for (Template rule : rules) {
                if (rule.category() != null && rule.category() != classification.category()) continue;
                if (!contains(file.path(), rule.pathContains()) || !contains(filename(file.path()), rule.nameContains())) {
                    continue;
                }
                if (!rule.contentContains().isEmpty()) {
                    if (file.hasVerifiedEmptyContent()) continue;
                    Set<UUID> evaluatedRules = evidence == null || evidence.evaluatedRules() == null
                            ? Set.of() : evidence.evaluatedRules();
                    Set<UUID> matchingRules = evidence == null || evidence.matchingRules() == null
                            ? Set.of() : evidence.matchingRules();
                    if (!evaluatedRules.contains(rule.id())) {
                        pending = true;
                        continue;
                    }
                    if (!matchingRules.contains(rule.id())) {
                        pending |= !evidence.contentRulesFullyChecked();
                        continue;
                    }
                }
                Instant until = rule.category() != null && classification.state() == DocumentCategory.State.SUGGESTED
                        ? null : rule.retainUntil(file.modified());
                matches.add(new Match(rule.id(), rule.name(), until, until == null || now.isBefore(until),
                        null, null, null, rule.category() != null && classification.state() == DocumentCategory.State.SUGGESTED));
            }
            addNormativeMatches(file, matches, confirmations, now);
            Set<String> links = new LinkedHashSet<>();
            Map<String, List<ReferenceProof>> linkEvidence = new LinkedHashMap<>();
            if (evidence != null) {
                Set<String> explicitLinks = evidence.explicitLinks() == null ? Set.of() : evidence.explicitLinks();
                Set<String> references = evidence.references() == null ? Set.of() : evidence.references();
                for (String reference : references) {
                    // A filename mentioned in prose is not proof of a directed dependency.
                    // Older records lack explicitLinks; keep their edges visible but mark them unclassified.
                    if (evidence.explicitLinks() != null && !explicitLinks.contains(reference)) continue;
                    String resolved = resolve(file.path(), reference, documents, names, evidence.explicitLinks() == null);
                    if (resolved != null && !resolved.equals(file.path())) {
                        if (links.add(resolved)) {
                            incoming.computeIfAbsent(resolved, ignored -> new LinkedHashSet<>()).add(file.path());
                        }
                        var proof = new ReferenceProof(reference,
                                evidence.explicitLinks() == null ? "REFERENCE_SOURCE_UNKNOWN" : "DOCUMENT_LINK");
                        var proofs = linkEvidence.computeIfAbsent(resolved, ignored -> new ArrayList<>());
                        if (!proofs.contains(proof)) proofs.add(proof);
                    }
                }
            }
            if (pending || matches.stream().anyMatch(Match::blocksOperation)) protectedPaths.add(file.path());
            if (pending || matches.stream().anyMatch(match -> match.blocksOperation() && !match.suggested())) {
                pathsProtectedBeyondSuggestions.add(file.path());
            }
            Set<String> fingerprints = evidence == null || evidence.textFingerprints() == null ? Set.of() : evidence.textFingerprints();
            nodes.put(file.path(), new Node(file.path(), matches, pending, links,
                    evidence == null ? null : evidence.eTag(), file.modified(), file.hash(), fingerprints,
                    linkEvidence, file.facts(), file.aging(), file.preferredPath(), classification));
        }
        Set<String> blocked = closure(protectedPaths, incoming);
        return new Index(snapshot, nodes, incoming, blocked, complete, closure(pathsProtectedBeyondSuggestions, incoming));
    }

    private static void addNormativeMatches(Document file, List<Match> matches,
                                            Map<ConfirmationKey, Confirmation> confirmations, Instant now) {
        var evidence = file.evidence();
        var indicators = evidence == null || evidence.matchingRules() == null
                ? Set.<UUID>of() : evidence.matchingRules();
        String metadata = filename(file.path()).toLowerCase(Locale.ROOT).replace('ё', 'е')
                .replace('_', ' ').replace('-', ' ');
        String key = confirmations.isEmpty() ? null : pathKey(file.path());
        for (var policy : RetentionCatalog.POLICIES) {
            var confirmation = key == null ? null : confirmations.get(new ConfirmationKey(key, file.hash(), policy.id()));
            boolean alternative = switch (policy.indicator()) {
                case "акт выполненных работ" -> metadata.startsWith("acceptance.")
                        || (metadata.startsWith("акт ") && (indicators.contains(DocumentCategory.ACT.ruleId("акт приёмки"))
                        || indicators.contains(DocumentCategory.ACT.ruleId("акт приемки"))));
                case "учетная политика" -> indicators.contains(DocumentCategory.ACCOUNTING.ruleId("учётная политика"));
                default -> false;
            };
            if (confirmation == null && !indicators.contains(policy.id()) && !metadata.contains(policy.indicator()) && !alternative) continue;
            Instant until = confirmation == null ? null : policy.retainUntil(confirmation.eventYear());
            boolean active = until != null && now.isBefore(until);
            var state = confirmation == null ? PolicyState.SUGGESTED : until == null ? PolicyState.EVENT_YEAR_REQUIRED
                    : active ? PolicyState.ACTIVE : PolicyState.MINIMUM_EXPIRED;
            var years = evidence == null || evidence.retentionEventYears() == null
                    ? Set.<Integer>of() : evidence.retentionEventYears().getOrDefault(policy.eventType(), Set.of());
            matches.add(new Match(policy.id(), policy.category(), until, active, policy, state,
                    confirmation == null ? null : confirmation.eventYear(), false,
                    RetentionEventEvidence.from(policy, years, filename(file.path()))));
        }
    }

    private static boolean contains(String value, String term) {
        return value.toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT));
    }

    private static String filename(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static String resolve(String source, String reference, Map<String, Document> documents,
                                  Map<String, List<String>> names, boolean legacy) {
        String target = reference.split("[?#]", 2)[0].replace('\\', '/');
        if (source.startsWith("file:///")) return resolveFile(source, target, documents, names, legacy);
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

    private static String resolveFile(String source, String target, Map<String, Document> documents,
                                      Map<String, List<String>> names, boolean legacy) {
        if (target.isBlank() || target.startsWith("//")) return null;
        if (target.startsWith("file:///") && documents.containsKey(target)) return target;
        try {
            if (target.contains("%")) {
                target = URLDecoder.decode(target.replace("+", "%2B"), StandardCharsets.UTF_8).replace('\\', '/');
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        String root = "file:///";
        boolean collectionUri = target.startsWith(root);
        boolean legacyRooted = legacy && target.startsWith("/");
        boolean rooted = collectionUri || legacyRooted;
        String relative = collectionUri ? target.substring(root.length()) : legacyRooted ? target.substring(1) : target;
        if (relative.startsWith("/") || relative.indexOf(':') >= 0 || relative.indexOf(0) >= 0) return null;
        String parent = source.substring(root.length(), source.lastIndexOf('/') + 1);
        var parts = new ArrayDeque<String>();
        for (String part : (rooted ? relative : parent + relative).split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                if (parts.isEmpty()) return null;
                parts.removeLast();
            } else parts.addLast(part);
        }
        String candidate = root + String.join("/", parts);
        if (documents.containsKey(candidate)) return candidate;
        if (!legacy || rooted) return null;
        List<String> byName = names.get(relative);
        return byName != null && byName.size() == 1 && byName.getFirst().startsWith(root) ? byName.getFirst() : null;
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

        boolean hasVerifiedEmptyContent() {
            return facts != null && Long.valueOf(0).equals(facts.sizeBytes())
                    && "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855".equals(hash);
        }
    }
    record Evidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                    boolean complete, boolean text, String eTag, Set<String> textFingerprints,
                    Set<String> explicitLinks, Boolean contentRulesComplete, Map<String, Set<Integer>> retentionEventYears) {
        Evidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                 boolean complete, boolean text, String eTag, Set<String> textFingerprints,
                 Set<String> explicitLinks, Boolean contentRulesComplete) {
            this(references, evaluatedRules, matchingRules, complete, text, eTag, textFingerprints, explicitLinks,
                    contentRulesComplete, null);
        }
        Evidence(Set<String> references, Set<UUID> evaluatedRules, Set<UUID> matchingRules,
                 boolean complete, boolean text, String eTag, Set<String> textFingerprints,
                 Set<String> explicitLinks) {
            this(references, evaluatedRules, matchingRules, complete, text, eTag, textFingerprints, explicitLinks, null);
        }

        boolean contentRulesFullyChecked() {
            return contentRulesComplete == null ? complete : contentRulesComplete;
        }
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
                AgingCalculator.Assessment aging, String preferredPath, DocumentCategory.Classification classification) {
        Node(String path, List<Match> matches, boolean pending, Set<String> links, String eTag,
             Instant modified, String hash, Set<String> fingerprints, Map<String, List<ReferenceProof>> linkEvidence,
             FileFacts facts, AgingCalculator.Assessment aging, String preferredPath) {
            this(path, matches, pending, links, eTag, modified, hash, fingerprints, linkEvidence, facts, aging,
                    preferredPath, new DocumentCategory.Classification(null, DocumentCategory.State.UNKNOWN, List.of()));
        }
    }
    record ConfirmationKey(String pathKey, String hash, UUID policyId) {}
    record Confirmation(ConfirmationKey key, Integer eventYear) {}
    public enum PolicyState { SUGGESTED, EVENT_YEAR_REQUIRED, ACTIVE, MINIMUM_EXPIRED }
    public record Match(UUID id, String name, Instant retainUntil, boolean active,
                        RetentionCatalog.Policy policy, PolicyState policyState, Integer eventYear, boolean categoryPending,
                        RetentionEventEvidence eventEvidence) {
        public Match(UUID id, String name, Instant retainUntil, boolean active, RetentionCatalog.Policy policy,
                     PolicyState policyState, Integer eventYear, boolean categoryPending) {
            this(id, name, retainUntil, active, policy, policyState, eventYear, categoryPending, null);
        }
        public Match(UUID id, String name, Instant retainUntil, boolean active) {
            this(id, name, retainUntil, active, null, null, null, false);
        }
        public Match(UUID id, String name, Instant retainUntil, boolean active,
                     RetentionCatalog.Policy policy, PolicyState policyState, Integer eventYear) {
            this(id, name, retainUntil, active, policy, policyState, eventYear, false);
        }

        public boolean requiresRetentionReview() {
            return policyState != null && policyState != PolicyState.ACTIVE;
        }

        public boolean suggested() {
            return policyState == PolicyState.SUGGESTED;
        }

        public boolean blocksOperation() {
            return active || requiresRetentionReview();
        }

        @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
        public RetentionCalculation calculation() {
            return policy == null || eventYear == null || retainUntil == null ? null
                    : new RetentionCalculation(eventYear, "USER_CONFIRMED", policy.startDate(eventYear).toString(),
                    retainUntil.atOffset(java.time.ZoneOffset.UTC).toLocalDate().toString(), policy.minimumYears());
        }
    }
    public record RetentionCalculation(int eventYear, String source, String startDate, String minimumUntil, int minimumYears) {}
    public record Owner(String id, String displayName) {}
    public record AccessGrant(String type, String principal, String permission) {}
    public record AccessStatistics(Long successfulReads, Instant lastReadTime, Instant coverageStart, Instant coverageEnd,
                                   String quality, String qualityReason) {}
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
                       boolean relatedComplete, DocumentCategory.Classification classification) {}
    public record Related(String path, String kind, int sharedFragments, String basis, String algorithm,
                          Double similarityPercent, String preferredPath, String preferredReason, int groupSize) {}
    public record FileRelations(List<ReferenceEdge> directLinks, int directLinkCount, boolean directLinksComplete,
                                List<Related> relationships, int relationshipCount, boolean relationshipsComplete,
                                List<Match> retentionRules, int retentionRuleCount,
                                boolean retentionRulesComplete, boolean scanPending) {}
    public record FileData(FileFacts facts, AgingCalculator.Assessment aging, String preferredPath,
                           FileRelations relations) {}
    public record CollectionFileData(FileFacts facts, AgingCalculator.Assessment aging) {}
    public record Similarity(String firstPath, String secondPath, int sharedFragments) {}
    public record Page(UUID runId, List<Item> items, Long nextOffset, boolean complete, Long total) {
        public Page(UUID runId, List<Item> items, Long nextOffset, boolean complete) { this(runId, items, nextOffset, complete, null); }
    }
    public record Graph(UUID runId, List<Item> items, List<GraphEdge> edges, boolean complete) {}
    public record RuleCounts(long suggested, long confirmed, long missingYear, long active, long expired, long total) {}
    public record RetentionDocument(String path, DocumentCategory.Classification classification, List<Match> rules,
                                    String piiStatus, boolean blocked, boolean needsScan, int incomingReferences) {}
    public record RetentionResearch(String selectedPath, boolean ambiguous, int total, List<RetentionDocument> documents) {}
    public record GraphEdge(String fromPath, String toPath, String kind, boolean directed,
                            int sharedFragments, String basis, String algorithm,
                            List<ReferenceProof> evidence) {}
    public record DependencyEdge(String traversalFrom, String traversalTo, String direction,
                                 String referenceFromPath, String referenceToPath, String algorithm,
                                 List<ReferenceProof> evidence) {}
    public record DependencyPath(String targetPath, int depth, List<DependencyEdge> edges, boolean cycle) {}
    public record DependencyResearch(String sourcePath, String direction, int maxDepth, int maxNodes,
                                     int visitedNodes, List<DependencyPath> paths, boolean complete,
                                     boolean sourceGraphComplete, boolean cyclesDetected,
                                     List<String> limitations) {}
    public record DocumentComparison(String firstPath, String secondPath, Boolean exactBinaryDuplicate,
                                      String binaryHashAlgorithm, int sharedTextFingerprints,
                                      int firstFingerprintCount, int secondFingerprintCount,
                                      Double fingerprintJaccard, String textComparisonMethod,
                                      List<ReferenceProof> directReferenceEvidence,
                                      boolean textComparisonAvailable, List<String> limitations) {}

    public record ConstraintFacts(List<Match> templates, boolean needsScan, boolean protectedByRetentionOrDependency,
                                  boolean graphComplete, Set<String> references, Set<String> referencedBy,
                                  boolean protectedBeyondSuggestions) {
        public ConstraintFacts(List<Match> templates, boolean needsScan, boolean protectedByRetentionOrDependency,
                               boolean graphComplete, Set<String> references, Set<String> referencedBy) {
            this(templates, needsScan, protectedByRetentionOrDependency, graphComplete, references, referencedBy,
                    protectedByRetentionOrDependency);
        }
    }

    public record Index(UUID runId, Map<String, Node> nodes, Map<String, Set<String>> incoming,
                        Set<String> blocked, boolean complete, Set<String> protectedBeyondSuggestions) {
        public Index(UUID runId, Map<String, Node> nodes, Map<String, Set<String>> incoming,
                     Set<String> blocked, boolean complete) {
            this(runId, nodes, incoming, blocked, complete, blocked);
        }
        public Optional<DocumentComparison> compare(String firstPath, String secondPath) {
            Node first = nodes.get(firstPath);
            Node second = nodes.get(secondPath);
            if (first == null || second == null) return Optional.empty();
            String firstHash = first.hash();
            String secondHash = second.hash();
            Boolean exact = firstHash == null || firstHash.isBlank() || secondHash == null || secondHash.isBlank()
                    ? null : firstHash.equalsIgnoreCase(secondHash);
            Set<String> firstTokens = first.fingerprints();
            Set<String> secondTokens = second.fingerprints();
            Set<String> shared = new HashSet<>(firstTokens);
            shared.retainAll(secondTokens);
            Set<String> union = new HashSet<>(firstTokens);
            union.addAll(secondTokens);
            boolean textAvailable = !firstTokens.isEmpty() && !secondTokens.isEmpty();
            Double jaccard = textAvailable && !union.isEmpty() ? (double) shared.size() / union.size() : null;
            List<ReferenceProof> references = new ArrayList<>();
            references.addAll(first.linkEvidence().getOrDefault(secondPath, List.of()));
            references.addAll(second.linkEvidence().getOrDefault(firstPath, List.of()));
            List<String> limitations = new ArrayList<>();
            if (exact == null) limitations.add("BINARY_HASH_MISSING");
            if (!textAvailable) limitations.add("TEXT_FINGERPRINTS_UNAVAILABLE");
            if (!complete) limitations.add("COLLECTION_ANALYSIS_INCOMPLETE");
            return Optional.of(new DocumentComparison(firstPath, secondPath, exact, "SHA-256",
                    shared.size(), firstTokens.size(), secondTokens.size(), jaccard,
                    textAvailable ? "JACCARD_TEXT_FINGERPRINTS_V1" : null,
                    List.copyOf(references), textAvailable, List.copyOf(limitations)));
        }

        public Optional<DependencyResearch> dependencyResearch(String sourcePath, String direction,
                                                               int requestedDepth, int requestedNodes) {
            if (!nodes.containsKey(sourcePath)) return Optional.empty();
            String mode = direction == null ? "" : direction.trim().toUpperCase(Locale.ROOT);
            if (!Set.of("OUTGOING", "INCOMING", "BOTH").contains(mode)) {
                throw new IllegalArgumentException("direction must be OUTGOING, INCOMING, or BOTH");
            }
            int maxDepth = Math.clamp(requestedDepth, 1, 5);
            int maxNodes = Math.clamp(requestedNodes, 1, 50);
            Map<String, List<DependencyEdge>> adjacency = new HashMap<>();
            for (Node node : nodes.values()) {
                node.linkEvidence().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                    List<ReferenceProof> proof = entry.getValue().stream().limit(5).toList();
                    if (proof.isEmpty()) return;
                    if ("OUTGOING".equals(mode) || "BOTH".equals(mode)) {
                        adjacency.computeIfAbsent(node.path(), ignored -> new ArrayList<>()).add(
                                new DependencyEdge(node.path(), entry.getKey(), "OUTGOING", node.path(), entry.getKey(),
                                        "DOCUMENT_REFERENCE_EXTRACTION_V1", proof));
                    }
                    if ("INCOMING".equals(mode) || "BOTH".equals(mode)) {
                        adjacency.computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>()).add(
                                new DependencyEdge(entry.getKey(), node.path(), "INCOMING", node.path(), entry.getKey(),
                                        "DOCUMENT_REFERENCE_EXTRACTION_V1", proof));
                    }
                });
            }
            record Visit(String path, List<DependencyEdge> route, Set<String> ancestry) {}
            var queue = new ArrayDeque<Visit>();
            queue.add(new Visit(sourcePath, List.of(), Set.of(sourcePath)));
            Set<String> expanded = new HashSet<>(Set.of(sourcePath));
            List<DependencyPath> paths = new ArrayList<>();
            boolean cycle = false;
            boolean truncated = false;
            while (!queue.isEmpty()) {
                Visit visit = queue.removeFirst();
                List<DependencyEdge> neighbors = adjacency.getOrDefault(visit.path(), List.of());
                if (visit.route().size() >= maxDepth) {
                    truncated |= !neighbors.isEmpty();
                    continue;
                }
                for (DependencyEdge edge : neighbors) {
                    String next = edge.traversalTo();
                    List<DependencyEdge> route = new ArrayList<>(visit.route());
                    route.add(edge);
                    if (visit.ancestry().contains(next)) {
                        cycle = true;
                        paths.add(new DependencyPath(next, route.size(), List.copyOf(route), true));
                        continue;
                    }
                    if (!expanded.add(next)) continue;
                    if (expanded.size() > maxNodes) {
                        expanded.remove(next);
                        truncated = true;
                        continue;
                    }
                    paths.add(new DependencyPath(next, route.size(), List.copyOf(route), false));
                    if (route.size() < maxDepth) {
                        Set<String> ancestry = new HashSet<>(visit.ancestry());
                        ancestry.add(next);
                        queue.addLast(new Visit(next, List.copyOf(route), Set.copyOf(ancestry)));
                    } else {
                        truncated |= !adjacency.getOrDefault(next, List.of()).isEmpty();
                    }
                }
            }
            List<String> limitations = new ArrayList<>();
            if (!complete) limitations.add("SOURCE_GRAPH_INCOMPLETE");
            if (truncated) limitations.add("TRAVERSAL_LIMIT_REACHED");
            if (cycle) limitations.add("CYCLE_DETECTED");
            return Optional.of(new DependencyResearch(sourcePath, mode, maxDepth, maxNodes,
                    expanded.size(), List.copyOf(paths), !truncated && complete, complete, cycle,
                    List.copyOf(limitations)));
        }

        public Graph graph() {
            var relationIndex = new RelatedDocuments(nodes.values(), nodes.values(),
                    Math.min(RelatedDocuments.MAX_GRAPH_POSTINGS, nodes.size()));
            Map<String, GraphEdge> edges = new TreeMap<>();
            boolean graphComplete = complete;

            for (Node node : nodes.values()) {
                node.linkEvidence().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                    List<ReferenceProof> evidence = List.copyOf(entry.getValue());
                    if (!evidence.isEmpty()) {
                        boolean confirmed = evidence.stream().anyMatch(proof -> "DOCUMENT_LINK".equals(proof.kind()));
                        var edge = new GraphEdge(node.path(), entry.getKey(),
                                confirmed ? "DOCUMENT_REFERENCE" : "REFERENCE_SOURCE_UNKNOWN", true,
                                0, confirmed ? "Явная ссылка в документе" : "Связь из старого сбора с неизвестным происхождением",
                                "DOCUMENT_REFERENCE_EXTRACTION_V1", evidence);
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
                        node.preferredPath(), referenceEdges(node, inbound), 0, null, resultComplete, node.classification());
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
                    Set.copyOf(node.links()), Set.copyOf(incoming.getOrDefault(path, Set.of())),
                    protectedBeyondSuggestions.contains(path)));
        }

        public Optional<FileRelations> fileRelations(String path) {
            Node node = nodes.get(path);
            if (node == null) return Optional.empty();
            var related = new RelatedDocuments(nodes.values(), List.of(node)).find(node, "ALL", 0, 30);
            Set<String> inbound = incoming.getOrDefault(path, Set.of());
            var allLinks = referenceEdges(node, inbound);
            var links = allLinks.stream().limit(30).map(edge -> new ReferenceEdge(edge.fromPath(), edge.toPath(),
                    edge.direction(), edge.algorithm(), edge.evidence().stream().limit(5).toList())).toList();
            var rules = node.matches().stream().limit(50).toList();
            return Optional.of(new FileRelations(links, allLinks.size(), allLinks.size() <= 30,
                    related.items(), related.total(), related.complete(), rules, node.matches().size(),
                    node.matches().size() <= 50, node.pending()));
        }

        public Optional<FileData> fileData(String path) {
            Node node = nodes.get(path);
            if (node == null) return Optional.empty();
            return fileRelations(path).map(relations -> new FileData(node.facts(), node.aging(),
                    node.preferredPath(), relations));
        }

        public List<CollectionFileData> collectionFileData() {
            return nodes.values().stream().map(node -> new CollectionFileData(node.facts(), node.aging())).toList();
        }

        public int fileCount() {
            return nodes.size();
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
            boolean graph = "graph".equals(mode) || "linked".equals(mode) || "document".equals(mode);
            String[] ruleFilter = mode.startsWith("rule:") ? mode.split(":", 3) : null;
            var matching = nodes.values().stream().filter(node -> "document".equals(mode) ? node.path().equals(search) : contains(node.path(), search))
                    .filter(node -> ruleFilter == null || node.matches().stream().anyMatch(rule ->
                            rule.id().toString().equals(ruleFilter[1]) && (ruleFilter.length < 3
                                    || ("suggested".equals(ruleFilter[2]) ? rule.suggested() : !rule.suggested()))))
                    .filter(node -> !"matched".equals(mode) || node.pending() || !node.matches().isEmpty())
                    .filter(node -> !"active".equals(mode) || node.matches().stream().anyMatch(Match::active))
                    .filter(node -> !"expired".equals(mode) || !node.pending() && node.matches().stream().noneMatch(Match::active)
                            && node.matches().stream().anyMatch(match -> match.policyState() == null
                            || match.policyState() == PolicyState.MINIMUM_EXPIRED))
                    .filter(node -> !"unclassified".equals(mode) || !node.pending() && node.matches().isEmpty())
                    .filter(node -> !"blocked".equals(mode) || blocked.contains(node.path()))
                    .filter(node -> !"linked".equals(mode) || !node.links().isEmpty() || incoming.containsKey(node.path()));
            if ("graph".equals(mode)) {
                matching = matching.sorted(Comparator.comparingInt(node ->
                        !node.links().isEmpty() || incoming.containsKey(node.path()) ? 0 : !node.fingerprints().isEmpty() ? 1 : 2));
            }
            var allMatches = matching.toList();
            var selected = allMatches.stream().skip(start).limit(limit + 1L).toList();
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
                                relatedResult.complete(), node.classification());
                    }).toList();
            return new Page(runId, items.stream().limit(limit).toList(), items.size() > limit ? start + limit : null, complete, (long) allMatches.size());
        }

        public Map<UUID, RuleCounts> ruleCounts() {
            Map<UUID, long[]> totals = new HashMap<>();
            for (var node : nodes.values()) for (var match : node.matches()) {
                var count = totals.computeIfAbsent(match.id(), ignored -> new long[6]);
                count[5]++;
                if (match.suggested()) count[0]++;
                else if (match.policyState() != null) count[1]++;
                if (match.policyState() == PolicyState.EVENT_YEAR_REQUIRED) count[2]++;
                if (match.policyState() == PolicyState.ACTIVE) count[3]++;
                if (match.policyState() == PolicyState.MINIMUM_EXPIRED) count[4]++;
            }
            Map<UUID, RuleCounts> result = new HashMap<>();
            totals.forEach((id, c) -> result.put(id, new RuleCounts(c[0], c[1], c[2], c[3], c[4], c[5])));
            return result;
        }

        public RetentionResearch retentionResearch(String exactPath, String question, String excludedDocument, boolean normativeOnly,
                                                    boolean piiOnly, boolean oldOnly, boolean activeOnly) {
            var matches = nodes.values().stream().filter(node -> exactPath != null ? node.path().equals(exactPath)
                    : namesDocument(question, node.path())).toList();
            if (matches.isEmpty() && exactPath == null) matches = matchDocumentByRetentionYear(question);
            if (matches.size() > 1) return new RetentionResearch(null, true, matches.size(), List.of());
            if (matches.size() == 1) {
                var match = matches.getFirst();
                return new RetentionResearch(match.path(), false, 1, List.of(retentionDocument(match)));
            }
            if (exactPath != null) return new RetentionResearch(exactPath, false, 0, List.of());
            var selected = nodes.values().stream()
                    .filter(node -> !namesDocument(excludedDocument, node.path()))
                    .filter(node -> !oldOnly || node.aging() != null && node.aging().signals().stream()
                            .anyMatch(signal -> "OLD_MODIFICATION".equals(signal.rule())))
                    .filter(node -> !piiOnly || node.aging() != null && ("DETECTED".equals(node.aging().piiStatus())
                            || "REVIEW_REQUIRED".equals(node.aging().piiStatus())))
                    .filter(node -> piiOnly || node.matches().stream().anyMatch(rule ->
                            (!normativeOnly || rule.policy() != null)
                                    && (!activeOnly || rule.active() && rule.retainUntil() != null)))
                    .sorted(Comparator.comparing((Node node) -> node.matches().stream()
                            .noneMatch(rule -> rule.active() && rule.retainUntil() != null)).thenComparing(Node::path))
                    .toList();
            return new RetentionResearch(null, false, selected.size(), selected.stream().limit(12).map(this::retentionDocument).toList());
        }

        private List<Node> matchDocumentByRetentionYear(String question) {
            if (question == null) return List.of();
            var year = java.util.regex.Pattern.compile("(?iuU)\\bдо\\s+([12][0-9]{3})\\b").matcher(question);
            if (!year.find()) return List.of();
            var category = DocumentCategory.classify(question, Set.of(), null).category();
            if (category == null) return List.of();
            int minimumYear = Integer.parseInt(year.group(1));
            var candidates = nodes.values().stream()
                    .filter(node -> category == node.classification().category())
                    .filter(node -> node.matches().stream().anyMatch(rule -> rule.policy() != null
                            && rule.retainUntil() != null
                            && rule.retainUntil().atOffset(java.time.ZoneOffset.UTC).getYear() == minimumYear))
                    .toList();
            if (candidates.size() < 2) return candidates;
            // When the date and category agree for several files, prefer actual name evidence.
            var named = candidates.stream().filter(node -> category.sharesNameIndicator(question, filename(node.path()))).toList();
            return named.isEmpty() ? candidates : named;
        }

        private RetentionDocument retentionDocument(Node node) {
            return new RetentionDocument(node.path(), node.classification(), node.matches(),
                    node.aging() == null ? null : node.aging().piiStatus(), blocked.contains(node.path()), node.pending(),
                    incoming.getOrDefault(node.path(), Set.of()).size());
        }

        private static boolean namesDocument(String question, String path) {
            if (question == null) return false;
            String name = filename(path);
            int extension = name.lastIndexOf('.');
            String stem = extension > 0 ? name.substring(0, extension) : name;
            return stem.length() >= 5 && java.util.regex.Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])"
                    + java.util.regex.Pattern.quote(stem) + "(?![\\p{L}\\p{N}])").matcher(question).find();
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
            if (node.pending() || node.matches().stream().anyMatch(Match::blocksOperation)) {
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
            if (related.stream().anyMatch(target -> nodes.get(target).matches().isEmpty())) {
                throw conflict("Уточните применимые сроки хранения документа и связанных документов перед удалением.");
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
