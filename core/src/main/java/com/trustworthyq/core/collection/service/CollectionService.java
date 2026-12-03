package com.trustworthyq.core.collection.service;

import com.trustworthyq.core.collection.dto.AgentRequest;
import com.trustworthyq.core.collection.documents.DocumentIndex;
import com.trustworthyq.core.collection.documents.DocumentTemplates;
import com.trustworthyq.core.collection.repository.AgentResponseRepository;
import com.trustworthyq.core.collection.repository.AgentResponseRepository.RunHistoryItem;
import com.trustworthyq.core.collection.repository.AgentResponseRepository.RunStatus;
import com.trustworthyq.core.collection.scoring.AgingCalculator;
import com.trustworthyq.core.collection.scoring.AgingCalculator.Assessment;
import com.trustworthyq.core.collection.scoring.AgingCalculator.Signal;
import com.trustworthyq.core.source.dto.ImplResponse;
import com.trustworthyq.core.source.service.ImplService;
import com.trustworthyq.core.utils.UUIDUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CollectionService {

    @Value("${app.kafka.topic}")
    private String topic;

    private final ImplService implService;
    private final KafkaTemplate<String, AgentRequest> kafkaTemplate;

    private static final UUID S3 = UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a14");
    private static final UUID FILE_STORAGE = UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a15");
    private static final Set<String> FILE_STATUSES = Set.of("ACTIVE", "COOLING", "OBSOLETE", "INSUFFICIENT_DATA");
    private final AgentResponseRepository responses;
    private final JsonMapper mapper;
    private final AgingCalculator aging;
    private final DocumentTemplates templates;
    private final DocumentIndex documents;

    public Mono<RunStatus> runCollection(UUID ownerId, UUID id) {
        return implService.findById(ownerId, id)
                .filter(impl -> S3.equals(impl.getSourceId()) || FILE_STORAGE.equals(impl.getSourceId()))
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported collection source")))
                .flatMap(impl -> templates.contentRules(ownerId).map(rules -> toAgentRequest(impl, rules)))
                .flatMap(request -> responses.start(request.requestId(), ownerId, id)
                        .then(Mono.defer(() -> Mono.fromFuture(kafkaTemplate.send(topic, request))))
                        .onErrorResume(error -> responses.dispatchFailed(request.requestId()).then(Mono.error(error)))
                        .thenReturn(new RunStatus(request.requestId(), "QUEUED", 0, null)));
    }

    public Mono<RunStatus> status(UUID ownerId, UUID requestId) {
        return responses.status(requestId, ownerId)
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection run not found")));
    }

    public Mono<RunHistoryPage> history(UUID ownerId, UUID implId, long offset, int limit) {
        long start = Math.max(0, offset);
        int pageSize = Math.clamp(limit, 1, 100);
        return implService.findById(ownerId, implId)
                .thenMany(responses.history(ownerId, implId, start, pageSize + 1))
                .collectList()
                .zipWith(responses.historyCount(ownerId, implId))
                .map(result -> new RunHistoryPage(result.getT1().stream().limit(pageSize).toList(),
                        result.getT1().size() > pageSize ? start + pageSize : null, result.getT2()));
    }

    public record RunHistoryPage(List<RunHistoryItem> items, Long nextOffset, long total) {
    }

    public Mono<List<JsonNode>> objects(UUID ownerId, UUID requestId, long offset, int limit, String piiStatus) {
        return status(ownerId, requestId).thenMany(responses.objects(requestId, ownerId, Math.max(0, offset),
                Math.clamp(limit, 1, 200), piiStatus == null ? "" : piiStatus, mapper)).collectList();
    }
    public Mono<RunStatus> completed(UUID ownerId, UUID requestId) {
        return status(ownerId, requestId).filter(run -> "COMPLETED".equals(run.status()))
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, "Collection is not complete")));
    }

    public Mono<List<Assessment>> assess(UUID ownerId, UUID requestId, long offset, int limit) {
        return completed(ownerId, requestId)
                .thenMany(responses.scoringObjects(requestId, ownerId, Math.max(0, offset),
                        Math.clamp(limit, 1, 200), mapper))
                .map(aging::assess).collectList();
    }

    public Mono<List<Assessment>> recommendations(UUID ownerId, UUID requestId, long offset, int limit) {
        return completed(ownerId, requestId)
                .thenMany(responses.recommendationCandidates(requestId, ownerId, mapper))
                .map(aging::assess)
                .filter(score -> score.s() != null)
                .skip(Math.max(0, offset))
                .take(Math.clamp(limit, 1, 200))
                .collectList();
    }

    public Mono<CollectionSummary> collectionSummary(UUID ownerId, UUID requestId) {
        return completed(ownerId, requestId)
                .flatMap(runStatus -> responses.recommendationRun(requestId, ownerId)
                        .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection run not found")))
                        .flatMap(run -> documents.loadWithSimilarity(ownerId, run.implementationId(), requestId)
                                .map(index -> summarize(runStatus.processed(), index))));
    }

    public Mono<CollectionRelationshipSummary> collectionRelationshipSummary(UUID ownerId, UUID requestId) {
        return completed(ownerId, requestId)
                .then(Mono.defer(() -> responses.recommendationRun(requestId, ownerId)
                        .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND,
                                "Collection run not found")))))
                .flatMap(run -> documents.loadWithSimilarity(ownerId, run.implementationId(), requestId))
                .map(index -> {
                    var graph = index.graph();
                    Map<String, Long> counts = new TreeMap<>();
                    List<RelationshipExample> directLinks = new ArrayList<>();
                    for (var edge : graph.edges()) {
                        counts.merge(edge.kind(), 1L, Long::sum);
                        if (edge.directed() && directLinks.size() < 20) {
                            directLinks.add(new RelationshipExample(edge.fromPath(), edge.toPath(), edge.kind(), edge.basis()));
                        }
                    }
                    return new CollectionRelationshipSummary(graph.items().size(), graph.complete(), counts, directLinks);
                });
    }

    public Mono<FilesByStatusPage> filesByStatus(UUID ownerId, UUID requestId, String status,
                                                  long offset, int limit) {
        String normalizedStatus = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!FILE_STATUSES.contains(normalizedStatus)) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Недопустимый статус файла. Допустимые значения: ACTIVE, COOLING, OBSOLETE, INSUFFICIENT_DATA"));
        }
        long start = Math.max(0, offset);
        int pageSize = Math.clamp(limit, 1, 20);

        return completed(ownerId, requestId)
                .then(Mono.defer(() -> responses.recommendationRun(requestId, ownerId)
                        .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND,
                                "Collection run not found")))))
                .flatMap(run -> documents.load(ownerId, run.implementationId(), requestId)
                        .map(index -> {
                            List<Assessment> matches = index.collectionFileData().stream()
                                    .map(DocumentIndex.CollectionFileData::aging)
                                    .filter(java.util.Objects::nonNull)
                                    .filter(assessment -> normalizedStatus.equals(assessment.status()))
                                    .sorted(Comparator.comparing(Assessment::path,
                                            Comparator.nullsLast(String::compareTo)))
                                    .toList();
                            List<FileStatusItem> page = matches.stream().skip(start).limit(pageSize)
                                    .map(assessment -> new FileStatusItem(assessment.path(), assessment.status(),
                                            assessment.recommendation(), assessment.usageReason(),
                                            assessment.evidence() == null ? null : assessment.evidence().auditQuality(),
                                            assessment.u(), assessment.s(),
                                            assessment.signals().stream().map(Signal::rule).toList(),
                                            assessment.evidence() == null ? List.of()
                                                    : assessment.evidence().limitations()))
                                    .toList();
                            return new FilesByStatusPage(normalizedStatus, matches.size(), start, page.size(),
                                    start + page.size() < matches.size(), page);
                        }));
    }

    public Mono<FileEvidence> fileEvidence(UUID ownerId, UUID requestId, String path) {
        return completed(ownerId, requestId)
                .then(Mono.defer(() -> responses.recommendationRun(requestId, ownerId)
                        .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection run not found")))))
                .flatMap(run -> documents.loadWithSimilarity(ownerId, run.implementationId(), requestId))
                .map(index -> {
                    String resolvedPath = resolveFilePath(index, path);
                    var file = index.fileData(resolvedPath)
                            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found in collection"));
                    var relations = file.relations();
                    var facts = file.facts();
                    var access = facts == null ? null : facts.accessStatistics();
                    var owner = facts == null ? null : facts.owner();
                    var assessment = file.aging();
                    var metadata = new FileEvidenceMetadata(resolvedPath,
                            facts == null ? null : facts.extension(), facts == null ? null : facts.sizeBytes(),
                            facts == null ? null : facts.creationTime(), facts == null ? null : facts.modificationTime(),
                            facts == null ? null : facts.lastAccessTime(), facts == null ? null : facts.sha256(),
                            owner == null ? null : owner.id(), owner == null ? null : owner.displayName(),
                            new AuditHistory(access == null ? null : access.successfulReads(),
                                    access == null ? null : access.lastReadTime(), access == null ? null : access.coverageStart(),
                                    access == null ? null : access.coverageEnd(), access == null ? "NOT_PROVIDED" : access.quality(),
                                    access == null ? null : access.qualityReason()));
                    List<String> limitations = new ArrayList<>(assessment.evidence().limitations());
                    if (!relations.directLinksComplete()) limitations.add("DIRECT_LINKS_TRUNCATED");
                    if (!relations.relationshipsComplete()) limitations.add("RELATIONSHIP_ANALYSIS_TRUNCATED");
                    if (!relations.retentionRulesComplete()) limitations.add("RETENTION_RULES_TRUNCATED");
                    if (relations.scanPending()) limitations.add("RETENTION_SCAN_PENDING");
                    return new FileEvidence(metadata, assessment, relations.directLinks(),
                            relations.directLinkCount(), relations.directLinksComplete(), relations.relationships(),
                            relations.relationshipCount(), relations.relationshipsComplete(), relations.retentionRules(),
                            relations.retentionRuleCount(), relations.retentionRulesComplete(), relations.scanPending(),
                            List.copyOf(limitations));
                });
    }

    public Mono<DocumentIndex.RetentionResearch> retentionResearch(UUID owner, UUID runId, String path,
            String question, String excludedDocument, boolean normativeOnly, boolean piiOnly, boolean oldOnly, boolean activeOnly) {
        return completed(owner, runId).then(Mono.defer(() -> responses.recommendationRun(runId, owner)))
                .flatMap(run -> documents.load(owner, run.implementationId(), runId))
                .map(index -> index.retentionResearch(path == null ? null : resolveFilePath(index, path),
                        question, excludedDocument, normativeOnly, piiOnly, oldOnly, activeOnly));
    }

    public Mono<List<DocumentTemplates.Template>> configuredTemplates(UUID owner, UUID runId) {
        return completed(owner, runId).then(Mono.defer(() -> templates.list(owner).collectList()));
    }

    private static String resolveFilePath(DocumentIndex.Index index, String requestedPath) {
        if (requestedPath == null || requestedPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите имя или путь документа");
        }
        String requested = requestedPath.trim().replace('\\', '/');
        var files = index.nodes().keySet();
        if (files.contains(requested)) return requested;
        String suffix = requested.startsWith("/") ? requested.substring(1) : requested;
        List<String> matches = files.stream().filter(candidate -> candidate.equals(suffix)
                || candidate.endsWith("/" + suffix)
                || candidate.substring(candidate.lastIndexOf('/') + 1).equals(suffix)).toList();
        if (matches.size() == 1) return matches.getFirst();
        if (matches.size() > 1) {
            throw new DocumentLookupException(HttpStatus.BAD_REQUEST,
                    "Найдено несколько документов с таким именем. Укажите полный путь к нужному документу.");
        }
        throw new DocumentLookupException(HttpStatus.NOT_FOUND, "Документ не найден в выбранном сборе. Проверьте имя или путь.");
    }

    public static final class DocumentLookupException extends ResponseStatusException {
        private DocumentLookupException(HttpStatus status, String reason) {
            super(status, reason);
        }
    }

    public Mono<DocumentIndex.DependencyResearch> dependencyResearch(UUID ownerId, UUID requestId,
                                                                      String path, String direction,
                                                                      int maxDepth, int maxNodes) {
        String normalizedDirection = direction == null ? "" : direction.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("OUTGOING", "INCOMING", "BOTH").contains(normalizedDirection)) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Направление должно быть OUTGOING, INCOMING или BOTH"));
        }
        int depth = Math.clamp(maxDepth, 1, 5);
        int nodes = Math.clamp(maxNodes, 1, 50);
        return completed(ownerId, requestId)
                .then(Mono.defer(() -> responses.recommendationRun(requestId, ownerId)
                        .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND,
                                "Collection run not found")))))
                .flatMap(run -> documents.load(ownerId, run.implementationId(), requestId))
                .map(index -> index.dependencyResearch(path, normalizedDirection, depth, nodes)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                                "File not found in collection")));
    }

    public Mono<DocumentIndex.DocumentComparison> compareFiles(UUID ownerId, UUID requestId,
                                                                 String firstPath, String secondPath) {
        if (firstPath == null || firstPath.isBlank() || secondPath == null || secondPath.isBlank()) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Нужно указать точные пути обоих файлов"));
        }
        return completed(ownerId, requestId)
                .then(Mono.defer(() -> responses.recommendationRun(requestId, ownerId)
                        .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND,
                                "Collection run not found")))))
                .flatMap(run -> documents.loadWithSimilarity(ownerId, run.implementationId(), requestId))
                .map(index -> index.compare(firstPath, secondPath)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                                "Один или оба файла не найдены в выбранном сборе")));
    }

    private static CollectionSummary summarize(long collectedObjectCount, DocumentIndex.Index index) {
        final String emptyHash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        Map<String, Long> hashes = new HashMap<>();
        long totalSize = 0, unknownSize = 0, knownUsage = 0, unknownUsage = 0;
        long active = 0, cooling = 0, obsolete = 0, insufficient = 0, piiFiles = 0;
        Map<String, Long> insufficientReasons = new TreeMap<>();
        for (var file : index.collectionFileData()) {
            var facts = file.facts();
            if (facts != null && facts.sizeBytes() != null) totalSize += Math.max(0, facts.sizeBytes()); else unknownSize++;
            String hash = facts == null ? null : facts.sha256();
            if (hash != null && !hash.isBlank() && !emptyHash.equalsIgnoreCase(hash)) hashes.merge(hash, 1L, Long::sum);
            Assessment assessment = file.aging();
            if (assessment == null || assessment.u() == null) unknownUsage++; else knownUsage++;
            if (assessment == null) {
                insufficient++;
                insufficientReasons.merge("Для документа не удалось получить данные оценки.", 1L, Long::sum);
            } else switch (assessment.status()) {
                case "ACTIVE" -> active++;
                case "COOLING" -> cooling++;
                case "OBSOLETE" -> obsolete++;
                default -> {
                    insufficient++;
                    insufficientReasons.merge(insufficientReasonLabel(assessment.usageReason()), 1L, Long::sum);
                }
            }
            String pii = assessment == null ? null : assessment.piiStatus();
            if ("DETECTED".equals(pii) || "REVIEW_REQUIRED".equals(pii) || "PARTIAL".equals(pii) || "ERROR".equals(pii)) piiFiles++;
        }
        int duplicateGroups = (int) hashes.values().stream().filter(count -> count > 1).count();
        long duplicateFiles = hashes.values().stream().filter(count -> count > 1).mapToLong(Long::longValue).sum();
        long omittedObjects = Math.max(0, collectedObjectCount - index.fileCount());
        var graph = index.graph();
        int potentialMatches = (int) graph.edges().stream().filter(edge -> !edge.directed()
                && ("SHARED_IDENTIFIERS".equals(edge.kind()) || "SHARED_FRAGMENTS".equals(edge.kind()))).count();
        List<String> limitations = new ArrayList<>();
        if (!index.complete()) limitations.add("DOCUMENT_ANALYSIS_INCOMPLETE");
        if (!graph.complete()) limitations.add("RELATIONSHIP_ANALYSIS_TRUNCATED");
        if (omittedObjects > 0) limitations.add("OBJECTS_UNAVAILABLE_FOR_ANALYSIS:" + omittedObjects);
        if (unknownSize > 0) limitations.add("UNKNOWN_FILE_SIZES:" + unknownSize);
        if (unknownUsage > 0) limitations.add("UNKNOWN_USAGE_HISTORY:" + unknownUsage);
        return new CollectionSummary(collectedObjectCount, totalSize, unknownSize + omittedObjects, omittedObjects, knownUsage,
                unknownUsage, active, cooling, obsolete, insufficient, duplicateGroups, duplicateFiles,
                potentialMatches, piiFiles, index.complete() && omittedObjects == 0,
                graph.complete() && omittedObjects == 0, List.copyOf(limitations),
                percentage(active, collectedObjectCount), percentage(cooling, collectedObjectCount),
                percentage(obsolete, collectedObjectCount), percentage(insufficient, collectedObjectCount),
                insufficientReasons.entrySet().stream()
                        .map(entry -> new DataLimitReason(entry.getKey(), entry.getValue())).toList());
    }

    private static double percentage(long count, long total) {
        return total <= 0 ? 0 : Math.round(count * 1000.0 / total) / 10.0;
    }

    private static String insufficientReasonLabel(String reason) {
        if (reason == null || reason.isBlank()) return "Причина оценки не указана в данных источника.";
        return switch (reason) {
            case "AUDIT_LOG_NOT_PROVIDED" -> "Источник не предоставил журнал обращений к документам.";
            case "AUDIT_COVERAGE_NOT_DECLARED" -> "Источник не указал период, который охватывает журнал обращений.";
            case "AUDIT_COVERAGE_NOT_VERIFIED" -> "Полнота журнала обращений не подтверждена.";
            case "AUDIT_PARTIAL_HISTORY" -> "Источник предоставил только часть истории обращений.";
            case "AUDIT_SYNTHETIC_NOT_ENABLED" -> "Демонстрационный журнал не включён для этого подключения.";
            case "AUDIT_SYNTHETIC_NOT_VALIDATED" -> "Не удалось проверить демонстрационный журнал.";
            case "AUDIT_STREAM_INTERRUPTED" -> "Получение журнала обращений было прервано.";
            case "AUDIT_LOG_UNAVAILABLE" -> "Журнал обращений недоступен.";
            case "AUDIT_EVENTS_INVALID" -> "В журнале есть некорректные записи.";
            case "AUDIT_COVERAGE_INVALID" -> "Период журнала отсутствует или задан некорректно.";
            case "AUDIT_READ_COUNT_MISSING" -> "В журнале отсутствует достоверное количество обращений.";
            case "AUDIT_READ_STATISTICS_INCONSISTENT" -> "Статистика обращений противоречива.";
            case "AUDIT_READ_OUTSIDE_COVERAGE" -> "Последнее обращение находится вне заявленного периода журнала.";
            case "AUDIT_COVERAGE_STALE" -> "Журнал не охватывает актуальный период наблюдения.";
            case "NO_APPLICABLE_USAGE_RULE" -> "Для доступного периода журнала нет подходящего правила оценки.";
            default -> reason.startsWith("AUDIT_QUALITY_")
                    ? "Качество или полнота журнала обращений недостаточны для оценки."
                    : "Причина оценки не указана в данных источника.";
        };
    }

    public record CollectionRelationshipSummary(long totalFiles, boolean complete,
                                                Map<String, Long> edgeCounts,
                                                List<RelationshipExample> directLinks) {
        public CollectionRelationshipSummary {
            edgeCounts = Map.copyOf(edgeCounts);
            directLinks = List.copyOf(directLinks);
        }
    }
    public record RelationshipExample(String fromPath, String toPath, String kind, String basis) {}

    public record FilesByStatusPage(String status, long totalMatching, long offset, int returned,
                                    boolean hasMore, List<FileStatusItem> files) {}
    public record FileStatusItem(String path, String status, String recommendation, String usageReason,
                                 String auditQuality, Double u, Double s,
                                 List<String> signals, List<String> limitations) {}

    public record CollectionSummary(long totalFiles, long totalSizeBytes, long filesWithUnknownSize,
                                    long objectsUnavailableForAnalysis,
                                    long filesWithKnownUsage, long filesWithUnknownUsage, long active, long cooling,
                                    long obsolete, long insufficientData, int exactDuplicateGroups,
                                    long exactDuplicateFiles, int potentialMatchPairs, long filesWithPiiFindings,
                                    boolean documentAnalysisComplete, boolean relationshipAnalysisComplete,
                                    List<String> limitations, double activePercent, double coolingPercent,
                                    double obsoletePercent, double insufficientDataPercent,
                                    List<DataLimitReason> insufficientDataReasons) {
        public CollectionSummary(long totalFiles, long totalSizeBytes, long filesWithUnknownSize,
                                 long objectsUnavailableForAnalysis, long filesWithKnownUsage,
                                 long filesWithUnknownUsage, long active, long cooling, long obsolete,
                                 long insufficientData, int exactDuplicateGroups, long exactDuplicateFiles,
                                 int potentialMatchPairs, long filesWithPiiFindings,
                                 boolean documentAnalysisComplete, boolean relationshipAnalysisComplete,
                                 List<String> limitations) {
            this(totalFiles, totalSizeBytes, filesWithUnknownSize, objectsUnavailableForAnalysis,
                    filesWithKnownUsage, filesWithUnknownUsage, active, cooling, obsolete, insufficientData,
                    exactDuplicateGroups, exactDuplicateFiles, potentialMatchPairs, filesWithPiiFindings,
                    documentAnalysisComplete, relationshipAnalysisComplete, limitations,
                    percentage(active, totalFiles), percentage(cooling, totalFiles), percentage(obsolete, totalFiles),
                    percentage(insufficientData, totalFiles), List.of());
        }
    }

    public record DataLimitReason(String reason, long filesAffected) {}

    public record FileEvidence(FileEvidenceMetadata metadata, Assessment assessment,
                               List<DocumentIndex.ReferenceEdge> directLinks, int directLinkCount,
                               boolean directLinksComplete,
                               List<DocumentIndex.Related> relationships, int relationshipCount,
                               boolean relationshipsComplete, List<DocumentIndex.Match> retentionRules,
                               int retentionRuleCount, boolean retentionRulesComplete,
                               boolean retentionScanPending, List<String> limitations) {}
    public record FileEvidenceMetadata(String path, String extension, Long sizeBytes, Instant creationTime,
                                       Instant modificationTime, Instant lastAccessTime, String sha256,
                                       String ownerId, String ownerName, AuditHistory audit) {}
    public record AuditHistory(Long successfulReads, Instant lastReadTime, Instant coverageStart, Instant coverageEnd,
                               String quality, String qualityReason) {}

    private AgentRequest toAgentRequest(ImplResponse impl, java.util.Map<UUID, String> contentRules) {
        return new AgentRequest(
                UUIDUtils.generateRandomUUID(),
                impl.getId(),
                impl.getName(),
                impl.getConfig(),
                impl.getState(),
                impl.getSourceId(),
                contentRules
        );
    }
}
