package com.trustworthyq.core.collection.recommendations;

import com.trustworthyq.core.collection.documents.DocumentIndex.Match;
import com.trustworthyq.core.collection.documents.DocumentIndex.Similarity;
import com.trustworthyq.core.collection.recommendations.Recommendation.*;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status;
import com.trustworthyq.core.collection.repository.AgentResponseRepository;
import com.trustworthyq.core.collection.repository.AgentResponseRepository.RecordedArchive;
import com.trustworthyq.core.collection.scoring.AgingCalculator.UsageBasis;
import com.trustworthyq.core.collection.scoring.RecommendationFacts;
import com.trustworthyq.core.collection.scoring.RecommendationFacts.Candidate;
import com.trustworthyq.core.collection.scoring.RecommendationFacts.Snapshot;
import com.trustworthyq.core.collection.service.CollectionService;
import com.trustworthyq.core.source.service.ImplService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.trustworthyq.core.collection.recommendations.Recommendation.Eligibility.*;
import static com.trustworthyq.core.collection.recommendations.Recommendation.Restriction.*;
import static java.util.Comparator.*;

@Service
public class RecommendationService {
    private static final UUID S3_SOURCE = UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a14");
    private static final long S3_COPY_LIMIT = 5L * 1024 * 1024 * 1024;
    private static final String EMPTY_FILE_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final Pattern SHA_256 = Pattern.compile("[a-fA-F0-9]{64}");
    private static final Comparator<FileData> BY_PATH = comparing(FileData::path);
    private static final Comparator<FileData> KEEP_ORDER = comparing(FileData::confirmedRead, nullsLast(reverseOrder()))
            .thenComparing(FileData::modified, nullsLast(reverseOrder())).thenComparing(BY_PATH);
    private static final Comparator<Recommendation> SAVINGS = comparing(Recommendation::potentialSavingsBytes,
            nullsLast(reverseOrder()));
    private static final Comparator<Recommendation> SIGNIFICANCE = comparingInt(Recommendation::priority)
            .thenComparing(SAVINGS)
            .thenComparing(card -> card.scoreRange() == null ? null : card.scoreRange().max(), nullsLast(reverseOrder()))
            .thenComparing(Recommendation::id);

    private final CollectionService collections;
    private final AgentResponseRepository repository;
    private final RecommendationFacts facts;
    private final ImplService implementations;
    private final JsonMapper mapper;
    private final boolean filesystemArchiveConfigured;
    private final String filesystemStorageBasis;

    public RecommendationService(CollectionService collections, AgentResponseRepository repository,
                                 RecommendationFacts facts, ImplService implementations, JsonMapper mapper,
                                 @Value("${app.filesystem.source-root:}") String sourceRoot,
                                 @Value("${app.filesystem.archive-root:}") String archiveRoot) {
        this.collections = collections;
        this.repository = repository;
        this.facts = facts;
        this.implementations = implementations;
        this.mapper = mapper;
        filesystemArchiveConfigured = !sourceRoot.isBlank() && !archiveRoot.isBlank();
        filesystemStorageBasis = sha256(sourceRoot + "\0" + archiveRoot);
    }

    static Page page(UUID run, boolean latest, List<Recommendation> cards, Status status, Type type, Sort sort,
                     long offset, int limit) {
        Map<Status, Long> counts = new EnumMap<>(Status.class);
        for (Status value : Status.values()) counts.put(value, 0L);
        cards.forEach(card -> counts.merge(card.status(), 1L, Long::sum));
        var selected = cards.stream().filter(card -> card.status() == status).toList();
        Comparator<Recommendation> order = sort == Sort.SAVINGS
                ? SAVINGS.thenComparing(SIGNIFICANCE)
                : SIGNIFICANCE;
        int size = Math.clamp(limit, 1, 100);
        long start = Math.max(0, offset);
        var items = selected.stream().filter(card -> type == null || card.type() == type)
                .sorted(order).skip(start).limit(size + 1L).toList();
        return new Page(run, summarize(selected), items.stream().limit(size).toList(),
                items.size() > size ? start + size : null, counts, latest);
    }

    Mono<SnapshotQueue> queue(UUID owner, UUID run) {
        return collections.completed(owner, run).then(repository.recommendationRun(run, owner))
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection run not found")))
                .flatMap(context -> {
                    UUID impl = context.implementationId();
                    return Mono.zip(facts.snapshot(owner, impl, run), storage(owner, impl, context.latest()))
                            .map(data -> new SnapshotQueue(impl, context.latest(), data.getT2().basis(),
                                    build(owner, impl, data.getT1(), data.getT2()).stream()
                                            // Approval only records an analytical decision. Execution restrictions remain on the card.
                                            .map(entry -> new Detail(entry.recommendation().withDecisionState(Status.PENDING,
                                                    context.latest()),
                                                    entry.objects(), entry.similarities(), null, null, null))
                                            .toList()));
                });
    }

    record SnapshotQueue(UUID implementationId, boolean latest, String storageBasis, List<Detail> entries) {}

    private Mono<Storage> storage(UUID owner, UUID impl, boolean latest) {
        return implementations.findById(owner, impl).flatMap(connection -> {
            JsonNode config = mapper.readTree(connection.getConfig());
            if (S3_SOURCE.equals(connection.getSourceId())) {
                String storageId = sha256(config.path("endpoint").asString(""));
                String archiveBucket = config.path("archiveBucket").asString("");
                String bucket = config.path("bucket").asString("");
                String prefix = config.path("prefix").asString("");
                String basis = sha256(mapper.writeValueAsString(List.of(storageId, bucket, prefix, archiveBucket)));
                return repository.recordedS3Archives(owner, impl, mapper)
                        .filter(record -> storageId.equals(record.details().storageId()) && record.details().archive() != null
                                && record.details().original() != null)
                        .collectMultimap(record -> {
                            var source = record.details().source();
                            return "s3://" + source.bucket() + "/" + source.key();
                        }).map(archives -> new Storage(latest, archiveBucket, bucket, prefix, false, archives, Set.of(), basis));
            }
            String directory = config.path("directory").asString("");
            return repository.recordedFilesystemArchives(owner, impl).collect(Collectors.toSet())
                    .map(archives -> new Storage(latest, "", "", "", filesystemArchiveConfigured && !directory.isBlank(),
                            Map.of(), archives, sha256(filesystemStorageBasis + "\0" + directory)));
        });
    }

    static List<Detail> build(UUID owner, UUID impl, Snapshot snapshot, Storage storage) {
        Map<String, FileData> files = new TreeMap<>();
        snapshot.files().forEach(candidate -> {
            var file = new FileData(candidate);
            if (!file.path().isBlank()) files.putIfAbsent(file.path(), file);
        });
        List<Detail> queue = new ArrayList<>();
        Set<String> assigned = new HashSet<>();
        Set<String> requiredPaths = requiredPaths(files);
        Map<String, List<FileData>> copies = files.values().stream().filter(file -> file.hash() != null)
                .collect(Collectors.groupingBy(FileData::hash));
        copies.forEach((hash, group) -> {
            if (group.size() < 2) return;
            queue.add(duplicates(impl, hash, group, requiredPaths, storage));
            group.forEach(file -> assigned.add(file.path()));
        });

        Map<String, List<ObjectFacts>> archives = new LinkedHashMap<>();
        Map<ReviewGroup, List<FileData>> reviews = new LinkedHashMap<>();
        for (FileData file : files.values()) {
            if (assigned.contains(file.path())) continue;
            if (file.longInactive() && file.disposableTemporaryFile() && !file.protectedFromDeleteRecommendation()) {
                queue.add(delete(impl, file, storage));
                continue;
            }
            if (file.longInactive() && !storage.archived(owner, impl, file)) {
                var restrictions = archiveRestrictions(file, storage);
                archives.computeIfAbsent(file.folder(), ignored -> new ArrayList<>())
                        .add(file.result(Role.ARCHIVE_CANDIDATE, file.syntheticAudit()
                                        ? "Длительный период без чтений по демонстрационному журналу"
                                        : "Подтверждено длительное отсутствие чтений",
                                eligibility(restrictions), restrictions, null));
                continue;
            }
            var review = ReviewReason.of(file);
            if (review != null) {
                var group = new ReviewGroup(review, review.preliminary() ? file.folder() : "");
                reviews.computeIfAbsent(group, ignored -> new ArrayList<>()).add(file);
            }
        }
        archives.forEach((folder, objects) -> queue.add(archive(impl, folder, objects)));
        reviews.forEach((group, objects) -> queue.add(review(impl, group, objects, storage)));
        addSimilar(impl, snapshot.similarities(), files, queue, storage);
        return queue;
    }

    private static Set<String> requiredPaths(Map<String, FileData> files) {
        // Project known obligations from the existing graph. Pending templates remain execution checks.
        var pending = new ArrayDeque<>(files.values().stream().filter(FileData::knownActiveRetention)
                .map(FileData::path).toList());
        Set<String> required = new HashSet<>();
        while (!pending.isEmpty()) {
            String path = pending.removeFirst();
            if (required.add(path) && files.containsKey(path)) pending.addAll(files.get(path).incoming());
        }
        files.values().stream().filter(file -> !file.incoming().isEmpty()).map(FileData::path).forEach(required::add);
        return required;
    }

    private static Detail duplicates(UUID impl, String hash, List<FileData> group, Set<String> requiredPaths, Storage storage) {
        var requiredCopies = group.stream().filter(file -> requiredPaths.contains(file.path())).sorted(KEEP_ORDER).toList();
        var keepers = requiredCopies.isEmpty() ? List.of(group.stream().min(KEEP_ORDER).orElseThrow()) : requiredCopies;
        Set<String> keepPaths = keepers.stream().map(FileData::path).collect(Collectors.toSet());
        List<ObjectFacts> objects = new ArrayList<>();
        for (FileData file : group.stream().sorted(BY_PATH).toList()) {
            var recorded = storage.currentArchive(file);
            var restrictions = removalRestrictions(file, storage, recorded);
            boolean keep = keepPaths.contains(file.path());
            objects.add(file.result(keep ? Role.KEEP : Role.REMOVAL_CANDIDATE,
                    keep ? keeperReason(file, group, requiredPaths) : "Содержимое совпадает с сохраняемым экземпляром по SHA-256",
                    keep ? null : eligibility(restrictions), restrictions, recorded.map(RecordedArchive::id).orElse(null)));
        }
        var candidates = objects.stream().filter(object -> object.role() == Role.REMOVAL_CANDIDATE).toList();
        String name = group.getFirst().name();
        String title = group.stream().allMatch(file -> file.name().equals(name))
                ? "Проверить избыточные копии " + name : "Проверить точные дубликаты";
        Instant modified = group.getFirst().modified();
        String commonDate = modified != null && group.stream().allMatch(file -> modified.equals(file.modified()))
                ? " Дата последнего изменения всех копий: " + modified.atOffset(ZoneOffset.UTC).toLocalDate() + "." : "";
        String history = group.stream().allMatch(file -> file.candidate().analysis().usage().basis() == UsageBasis.NO_AUDIT)
                ? " Подтверждённая история обращений отсутствует."
                : group.stream().allMatch(file -> file.candidate().analysis().assessment().u() == null)
                        ? " Данных недостаточно для оценки использования." : "";
        String explanation = "У %d файлов совпадает SHA-256.%s Сохранить экземпляров: %d. %s."
                .formatted(group.size(), commonDate, keepers.size(), keeperReason(keepers.getFirst(), group, requiredPaths))
                + history
                + (candidates.isEmpty() ? " По известным обязательствам требуется сохранить все экземпляры." : "");
        String action = candidates.isEmpty()
                ? "Сохранить все экземпляры и проверить, сохраняются ли обязательства по раздельному хранению"
                : "Проверить назначение и условия хранения копий, выбрать сохраняемые экземпляры и рассмотреть устранение избыточности";
        return card(impl, Type.REMOVE_DUPLICATES, hash, Finding.IDENTICAL_CONTENT, Evidence.CONFIRMED, title, explanation,
                action, Confidence.HIGH, groupEligibility(candidates), objects, List.of());
    }

    private static String keeperReason(FileData file, List<FileData> group, Set<String> requiredPaths) {
        if (file.knownActiveRetention()) return "Подтверждён действующий срок хранения";
        if (requiredPaths.contains(file.path())) return "Сохранение требуется из-за обнаруженной зависимости";

        Instant lastRead = file.confirmedRead();
        Instant modified = file.modified();
        var peersWithSameUsage = group.stream().filter(copy -> !copy.path().equals(file.path()))
                .filter(copy -> Objects.equals(copy.confirmedRead(), lastRead)).toList();
        if (lastRead != null && peersWithSameUsage.isEmpty()) {
            return "Наиболее позднее чтение, зафиксированное в журнале: " + lastRead;
        }
        if (modified != null && peersWithSameUsage.stream().noneMatch(copy -> modified.equals(copy.modified()))) {
            if (file.candidate().analysis().assessment().u() == null) {
                return "Более свежая дата изменения: " + modified + ". Использование экземпляра не установлено";
            }
            return "Более свежая дата изменения среди копий с одинаковыми сведениями об использовании: " + modified;
        }
        return "Копии равноценны по доступным данным. Выбор сохраняемого экземпляра предварительный";
    }

    private static List<Restriction> removalRestrictions(FileData file, Storage storage, Optional<RecordedArchive> archive) {
        var restrictions = new ArrayList<>(commonRestrictions(file, storage));
        if (!file.s3()) restrictions.add(SOURCE_DELETE_UNSUPPORTED);
        if (!file.requiresNormativeReview()
                && (file.candidate().constraints().isEmpty() || file.candidate().constraints().orElseThrow().templates().isEmpty())) {
            restrictions.add(RETENTION_UNKNOWN);
        }
        file.candidate().constraints().ifPresent(constraints -> {
            if (!constraints.graphComplete()) restrictions.add(GRAPH_INCOMPLETE);
            if (file.hasDependency()) restrictions.add(DEPENDENCY);
        });
        if (file.candidate().analysis().usage().basis() == UsageBasis.RECENT_AUDIT_READ) restrictions.add(RECENT_AUDIT_READ);
        // Preserve existing execution eligibility and decision compatibility until they are separated.
        if (file.candidate().analysis().usage().recentFilesystemAccessHint()) {
            restrictions.add(RECENT_FILESYSTEM_ACCESS_HINT);
        }
        if (file.s3()) {
            if (file.eTag().isBlank() || file.modified() == null) restrictions.add(SOURCE_VERSION_UNVERIFIED);
            if (archive.isEmpty()) restrictions.add(ARCHIVE_RECORD_REQUIRED);
            else {
                var details = archive.orElseThrow().details();
                var identity = details.restored() == null ? details.original() : details.restored();
                if (identity.versionId() != null) restrictions.add(VERSIONED_SOURCE);
            }
        }
        return List.copyOf(restrictions);
    }

    private static List<Restriction> archiveRestrictions(FileData file, Storage storage) {
        var restrictions = new ArrayList<>(commonRestrictions(file, storage));
        if (file.s3()) {
            String bucket = file.path().substring("s3://".length(), file.path().indexOf('/', "s3://".length()));
            if (storage.archiveBucket().isBlank() || storage.archiveBucket().equals(bucket)) {
                restrictions.add(ARCHIVE_DESTINATION_REQUIRED);
            }
            if (file.eTag().isBlank() || file.modified() == null || file.size() == null) {
                restrictions.add(SOURCE_VERSION_UNVERIFIED);
            }
            if (file.size() != null && file.size() > S3_COPY_LIMIT) restrictions.add(ARCHIVE_COPY_LIMIT);
        } else {
            if (!storage.filesystemArchive() || !file.path().startsWith("file:///")) restrictions.add(SOURCE_ARCHIVE_UNSUPPORTED);
            if (file.hash() == null || file.modified() == null) restrictions.add(SOURCE_VERSION_UNVERIFIED);
        }
        return List.copyOf(restrictions);
    }

    private static List<Restriction> commonRestrictions(FileData file, Storage storage) {
        var restrictions = new ArrayList<Restriction>();
        if (file.syntheticAudit()) restrictions.add(SYNTHETIC_AUDIT);
        if (!storage.latest()) restrictions.add(HISTORICAL_RUN);
        if (file.s3() && !file.path().startsWith("s3://" + storage.sourceBucket() + "/" + storage.sourcePrefix())) {
            restrictions.add(SOURCE_SCOPE_CHANGED);
        }
        if (file.candidate().constraints().isEmpty() || file.candidate().constraints().orElseThrow().needsScan()) {
            restrictions.add(RESCAN_REQUIRED);
        }
        if (file.activeRetention()) restrictions.add(RETENTION_ACTIVE);
        if (file.requiresNormativeReview()) restrictions.add(RETENTION_UNKNOWN);
        return restrictions;
    }

    private static Detail delete(UUID impl, FileData file, Storage storage) {
        var recorded = storage.currentArchive(file);
        var restrictions = removalRestrictions(file, storage, recorded);
        var eligibility = eligibility(restrictions);
        boolean empty = file.emptyTemporaryFile();
        boolean suggestedPolicy = file.suggestedRetention();
        var object = file.result(Role.REMOVAL_CANDIDATE, empty ? "Нулевой размер подтверждён SHA-256 пустого файла"
                        : "Малый размер, давнее изменение и временное назначение по метаданным",
                eligibility, restrictions, recorded.map(RecordedArchive::id).orElse(null));
        return card(impl, Type.DELETE, file.path(), empty ? Finding.EMPTY_TEMPORARY_FILE : Finding.SMALL_OLD_TEMPORARY_FILE,
                file.syntheticAudit() || suggestedPolicy ? Evidence.PRELIMINARY : Evidence.CONFIRMED, "Проверить временный файл перед устранением",
                (empty ? "Файл пуст и находится во временной папке. "
                        : "У временного файла малый размер и давняя дата изменения. ")
                        + (file.syntheticAudit() ? "По демонстрационному журналу: %d дней без чтений."
                        : "Журнал подтверждает %d дней без чтений.").formatted(object.usage().inactiveDays())
                        + (suggestedPolicy ? " Проверьте применимость предложенной нормативной политики. Удаление пока недоступно." : ""),
                "Уточнить назначение файла и рассмотреть устранение, если проверки допускают это",
                empty ? Confidence.HIGH : Confidence.MEDIUM, eligibility, List.of(object), List.of());
    }

    private static Detail archive(UUID impl, String folder, List<ObjectFacts> objects) {
        long minimumDays = objects.stream().map(ObjectFacts::usage).mapToLong(usage -> usage.inactiveDays()).min().orElseThrow();
        String anchor = objects.stream().map(ObjectFacts::path).min(naturalOrder()).orElseThrow();
        boolean synthetic = objects.stream().anyMatch(file -> file.restrictions().contains(SYNTHETIC_AUDIT));
        return card(impl, Type.ARCHIVE, anchor, Finding.AUDITED_INACTIVITY, synthetic ? Evidence.PRELIMINARY : Evidence.CONFIRMED,
                "Создать архивную копию", (synthetic
                        ? "По демонстрационному журналу для %d файлов в %s период без чтений не менее %d дней. "
                        : "Для %d файлов в %s подтверждено отсутствие чтений не менее %d дней. ")
                        .formatted(objects.size(), folder, minimumDays) + "Оригиналы сохраняются в источнике.",
                "Проверить условия хранения и создать архивную копию там, где это допустимо",
                Confidence.HIGH, groupEligibility(objects), objects, List.of());
    }

    private static Detail review(UUID impl, ReviewGroup group, List<FileData> files, Storage storage) {
        var reason = group.reason();
        String key = reason.name() + (group.folder().isEmpty() ? "" : "\n" + group.folder());
        String context = group.folder().isEmpty() ? "" : " в " + group.folder();
        var objects = files.stream().map(file -> file.result(Role.REVIEW, reviewDescription(file, reason.description(file)), NEEDS_REVIEW,
                reviewRestrictions(file, storage), null)).toList();
        String explanation = "Файлов%s: %d. %s".formatted(context, objects.size(), reason.explanation);
        Long reviewBytes = bytes(objects);
        explanation += reviewBytes == null ? " Объём ручной проверки полностью не определён."
                : " Объём ручной проверки: %d байт.".formatted(reviewBytes);
        if (reason == ReviewReason.OLD_WITH_ROT) {
            explanation += reviewBytes == null ? " Объём для рассмотрения архивной копии полностью не определён."
                    : " Объём для рассмотрения архивной копии: %d байт.".formatted(reviewBytes);
        }
        var confidence = reason.confidence;
        String title = reason.title;
        if (reason == ReviewReason.TEMPORARY_WITHOUT_HISTORY) {
            long empty = files.stream().filter(FileData::emptyTemporaryFile).count();
            long smallOld = files.stream().filter(file -> !file.emptyTemporaryFile() && file.disposableTemporaryFile()).count();
            explanation += " Подтверждённо пустых временных файлов: %d. Старых малых файлов во временной папке с временным расширением: %d."
                    .formatted(empty, smallOld);
            confidence = files.stream().map(FileData::temporaryReviewConfidence).min(naturalOrder()).orElse(Confidence.LOW);
            if (empty == files.size()) title = "Проверить необходимость хранения пустых временных файлов";
            else if (smallOld == files.size()) title = "Проверить старые малые временные файлы";
        }
        return card(impl, Type.REVIEW_REQUIRED, key, reason.finding, reason.evidence, title,
                explanation, reason.action, confidence, NEEDS_REVIEW, objects, List.of());
    }

    private static String reviewDescription(FileData file, String facts) {
        StringBuilder result = new StringBuilder(facts);
        if (file.activeRetention()) result.append(" Действует шаблон хранения. Сохраните экземпляр.");
        if (file.hasDependency()) result.append(" Индекс содержит связь или защиту по связям. Сохраните экземпляр до уточнения.");
        if (file.needsRetentionScan()) result.append(" Проверка применимости шаблонов хранения неполна.");
        if (file.candidate().analysis().usage().recentFilesystemAccessHint()) {
            result.append(" Недавний atime требует уточнения. Метка не указывает, кто обращался к файлу.");
        }
        String pii = file.candidate().analysis().assessment().piiStatus();
        if ("DETECTED".equals(pii)) result.append(" Обнаружены персональные данные. Уточните правила обращения с ними.");
        if ("REVIEW_REQUIRED".equals(pii) || "ERROR".equals(pii) || "PARTIAL".equals(pii)) {
            result.append(" Результат проверки персональных данных требует уточнения.");
        }
        if ("UNSUPPORTED".equals(pii) || "NOT_SCANNED".equals(pii)) {
            result.append(" Проверка персональных данных не выполнена.");
        }
        return result.toString();
    }

    private static List<Restriction> reviewRestrictions(FileData file, Storage storage) {
        var restrictions = new ArrayList<>(commonRestrictions(file, storage));
        if (file.hasDependency()) restrictions.add(DEPENDENCY);
        if (file.candidate().constraints().map(value -> !value.graphComplete()).orElse(true)) {
            restrictions.add(GRAPH_INCOMPLETE);
        }
        if (file.retentionStatus() == RetentionStatus.UNKNOWN && !restrictions.contains(RETENTION_UNKNOWN)) restrictions.add(RETENTION_UNKNOWN);
        if (file.candidate().analysis().usage().recentFilesystemAccessHint()) restrictions.add(RECENT_FILESYSTEM_ACCESS_HINT);
        return List.copyOf(restrictions);
    }

    private static void addSimilar(UUID impl, List<Similarity> similarities, Map<String, FileData> files,
                                   List<Detail> queue, Storage storage) {
        Map<String, List<Similarity>> adjacent = new TreeMap<>();
        for (Similarity pair : similarities) {
            if (!files.containsKey(pair.firstPath()) || !files.containsKey(pair.secondPath())) continue;
            adjacent.computeIfAbsent(pair.firstPath(), ignored -> new ArrayList<>()).add(pair);
            adjacent.computeIfAbsent(pair.secondPath(), ignored -> new ArrayList<>()).add(pair);
        }
        Set<String> visited = new HashSet<>();
        for (String path : adjacent.keySet()) {
            if (!visited.add(path)) continue;
            Set<Similarity> observed = new LinkedHashSet<>();
            List<String> paths = new ArrayList<>();
            var pending = new ArrayDeque<>(List.of(path));
            while (!pending.isEmpty()) {
                String current = pending.removeFirst();
                paths.add(current);
                for (Similarity pair : adjacent.get(current)) {
                    observed.add(pair);
                    String other = current.equals(pair.firstPath()) ? pair.secondPath() : pair.firstPath();
                    if (visited.add(other)) pending.add(other);
                }
            }
            paths.sort(naturalOrder());
            var objects = paths.stream().map(files::get)
                    .map(file -> file.result(Role.REVIEW, reviewDescription(file,
                                    "Есть совпадающие текстовые фрагменты. Сравните версии, назначение и актуальность."),
                            AVAILABLE, reviewRestrictions(file, storage), null))
                    .toList();
            queue.add(card(impl, Type.REVIEW_SIMILAR_FILES, paths.getFirst(), Finding.SHARED_TEXT_FRAGMENTS,
                    Evidence.CONFIRMED, "Сравнить похожие документы",
                    "В %d документах найдено %d пар с совпадающими текстовыми фрагментами."
                            .formatted(paths.size(), observed.size()),
                    "Сравнить версии, содержимое, назначение и актуальность документов", Confidence.MEDIUM, AVAILABLE,
                    objects, List.copyOf(observed)));
        }
    }

    private static Detail card(UUID impl, Type type, String key, Finding finding, Evidence evidence,
                               String title, String explanation, String action,
                               Confidence confidence, Eligibility eligibility, List<ObjectFacts> objects,
                               List<Similarity> similarities) {
        var scores = objects.stream().map(ObjectFacts::agingScore).filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).summaryStatistics();
        var range = scores.getCount() == 0 ? null : new ScoreRange(scores.getMin(), scores.getMax(), scores.getCount());
        Long total = bytes(objects);
        var targets = objects.stream().filter(object -> object.role() == Role.REMOVAL_CANDIDATE
                || object.role() == Role.ARCHIVE_CANDIDATE).toList();
        var removable = targets.stream().filter(file -> file.role() == Role.REMOVAL_CANDIDATE).toList();
        Long savings = finding == Finding.TEMPORARY_WITHOUT_HISTORY ? null : bytes(removable);
        Long executableSavings = bytes(removable.stream().filter(file -> file.eligibility() == AVAILABLE).toList());
        Long archiveBytes = bytes(targets.stream().filter(file -> file.role() == Role.ARCHIVE_CANDIDATE).toList());
        var restrictions = restrictions(objects);
        boolean physical = physicalReview(type);
        UUID id = stableId(impl + "\n" + type + "\n" + key);
        var recommendation = new Recommendation(id, type, title, explanation, action, objects.size(), total, savings,
                archiveBytes, savings, executableSavings, objects.size() == 1 ? objects.getFirst().agingScore() : null, range,
                confidence, confidence.ordinal() * 10 + typeRank(type), eligibility, restrictions, Status.PENDING,
                finding, evidence, requiredChecks(type, finding, evidence, objects, targets),
                execution(physical, physical ? targets : objects), false);
        return new Detail(recommendation, List.copyOf(objects), similarities, null, null, null);
    }

    private static List<Restriction> restrictions(List<ObjectFacts> files) {
        return files.stream().flatMap(file -> file.restrictions().stream()).distinct().sorted().toList();
    }

    private static Execution execution(boolean applicable, List<ObjectFacts> targets) {
        var prohibitions = EnumSet.noneOf(Restriction.class);
        var checks = EnumSet.noneOf(Restriction.class);
        var unsupported = EnumSet.noneOf(Restriction.class);
        for (ObjectFacts file : targets) {
            for (Restriction code : file.restrictions()) {
                if (code == RETENTION_ACTIVE && file.retentionStatus() != RetentionStatus.ACTIVE) {
                    checks.add(RETENTION_DATE_UNVERIFIED);
                } else if (code == GRAPH_INCOMPLETE || (code == DEPENDENCY
                        && (file.constraints() == null || file.constraints().referencedBy().isEmpty()))) {
                    checks.add(code);
                } else {
                    switch (code.eligibility()) {
                        case BLOCKED -> prohibitions.add(code);
                        case NEEDS_REVIEW -> checks.add(code);
                        case UNSUPPORTED -> unsupported.add(code);
                        case AVAILABLE -> { }
                    }
                }
            }
        }
        return new Execution(applicable, List.copyOf(prohibitions), List.copyOf(checks), List.copyOf(unsupported));
    }

    private static List<Check> requiredChecks(Type type, Finding finding, Evidence evidence,
                                              List<ObjectFacts> files, List<ObjectFacts> targets) {
        var checks = EnumSet.noneOf(Check.class);
        if (files.stream().anyMatch(file -> file.restrictions().contains(RESCAN_REQUIRED))) checks.add(Check.RESCAN_DOCUMENTS);
        var relevantFiles = physicalReview(type) ? targets : files;
        if (relevantFiles.stream().anyMatch(file -> file.retentionStatus() == RetentionStatus.UNKNOWN
                || file.retentionStatus() == RetentionStatus.NEEDS_SCAN)) checks.add(Check.VERIFY_RETENTION);
        if ((type == Type.REMOVE_DUPLICATES || type == Type.DELETE) && targets.stream().anyMatch(file ->
                file.dependencyAnalysis().coverage() != DependencyCoverage.SCANNED_CONTENT
                        || file.restrictions().contains(GRAPH_INCOMPLETE))) checks.add(Check.VERIFY_DEPENDENCIES);
        if (finding == Finding.TEMPORARY_WITHOUT_HISTORY || !physicalReview(type)
                && files.stream().anyMatch(file -> file.restrictions().contains(GRAPH_INCOMPLETE))) {
            checks.add(Check.VERIFY_DEPENDENCIES);
        }
        boolean preliminaryUsage = evidence == Evidence.PRELIMINARY
                && (type != Type.DELETE || restrictions(files).contains(SYNTHETIC_AUDIT));
        if (preliminaryUsage || (type == Type.REMOVE_DUPLICATES || type == Type.REVIEW_SIMILAR_FILES)
                && files.stream().anyMatch(file -> file.agingScore() == null)) checks.add(Check.VERIFY_USAGE);
        return List.copyOf(checks);
    }

    private static boolean physicalReview(Type type) {
        return type == Type.REMOVE_DUPLICATES || type == Type.ARCHIVE || type == Type.DELETE;
    }

    private static Eligibility groupEligibility(List<ObjectFacts> targets) {
        return targets.stream().map(ObjectFacts::eligibility)
                .min(comparingInt(RecommendationService::eligibilityRank)).orElse(BLOCKED);
    }

    private static int typeRank(Type type) {
        return switch (type) {
            case REMOVE_DUPLICATES -> 0;
            case DELETE -> 1;
            case ARCHIVE -> 2;
            case REVIEW_SIMILAR_FILES -> 3;
            case REVIEW_REQUIRED -> 4;
            case KEEP -> 5;
        };
    }

    private static Eligibility eligibility(List<Restriction> restrictions) {
        if (restrictions.stream().anyMatch(reason -> reason.eligibility() == BLOCKED)) return BLOCKED;
        if (restrictions.stream().anyMatch(reason -> reason.eligibility() == UNSUPPORTED)) return UNSUPPORTED;
        return restrictions.isEmpty() ? AVAILABLE : NEEDS_REVIEW;
    }

    private static int eligibilityRank(Eligibility eligibility) {
        return switch (eligibility) {
            case AVAILABLE -> 0;
            case NEEDS_REVIEW -> 1;
            case BLOCKED -> 2;
            case UNSUPPORTED -> 3;
        };
    }

    private static Long bytes(List<ObjectFacts> objects) {
        if (objects.stream().anyMatch(object -> object.sizeBytes() == null)) return null;
        return objects.stream().mapToLong(ObjectFacts::sizeBytes).sum();
    }

    private static Summary summarize(List<Recommendation> cards) {
        Map<Type, Long> counts = new EnumMap<>(Type.class);
        for (Type type : Type.values()) counts.put(type, 0L);
        cards.forEach(card -> counts.merge(card.type(), 1L, Long::sum));
        var potential = summarizeVolume(cards, Recommendation::potentialSavingsBytes);
        var executable = summarizeVolume(cards, Recommendation::executableSavingsBytes);
        var archive = summarizeVolume(cards, Recommendation::archiveBytes);
        var reviews = cards.stream().filter(card -> card.type() == Type.REVIEW_REQUIRED).toList();
        var review = summarizeVolume(reviews, Recommendation::totalBytes);
        var archiveReview = summarizeVolume(reviews.stream().filter(card -> card.finding() == Finding.OLD_WITH_ROT).toList(),
                Recommendation::totalBytes);
        return new Summary(cards.size(), counts, potential.bytes(), archive.bytes(), potential.bytes(), executable.bytes(),
                cards.stream().filter(card -> card.eligibility() == NEEDS_REVIEW).count(),
                cards.stream().filter(card -> card.eligibility() == BLOCKED).count(),
                cards.stream().filter(card -> card.eligibility() == UNSUPPORTED).count(),
                new VolumeUncertainty(potential.unknown(), executable.unknown(), archive.unknown()),
                review.bytes(), review.unknown(), archiveReview.bytes(), archiveReview.unknown());
    }

    private static VolumeTotal summarizeVolume(List<Recommendation> cards, Function<Recommendation, Long> field) {
        var known = cards.stream().map(field).filter(Objects::nonNull).mapToLong(Long::longValue).summaryStatistics();
        long unknown = cards.size() - known.getCount();
        return new VolumeTotal(unknown > 0 && known.getSum() == 0 ? null : known.getSum(), unknown);
    }

    private static UUID stableId(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private record ReviewGroup(ReviewReason reason, String folder) {}
    private record VolumeTotal(Long bytes, long unknown) {}

    record Storage(boolean latest, String archiveBucket, String sourceBucket, String sourcePrefix,
                           boolean filesystemArchive,
                           Map<String, Collection<RecordedArchive>> s3Copies, Set<UUID> filesystemCopies, String basis) {
        Optional<RecordedArchive> currentArchive(FileData file) {
            if (!file.s3() || file.eTag().isBlank()) return Optional.empty();
            return s3Copies.getOrDefault(file.path(), List.of()).stream().filter(record -> {
                var details = record.details();
                var identity = details.restored() == null ? details.original() : details.restored();
                return file.eTag().equals(identity.eTag()) && file.size() != null && file.size() == details.sizeBytes();
            }).findFirst();
        }

        boolean archived(UUID owner, UUID impl, FileData file) {
            if (file.s3()) return currentArchive(file).isPresent();
            return file.hash() != null && filesystemCopies.contains(stableId(owner + "/" + impl + "/" + file.hash() + "/" + file.path()));
        }
    }

    private record FileData(Candidate candidate) {
        String path() { return candidate.analysis().assessment().path(); }
        boolean s3() {
            int slash = path().indexOf('/', "s3://".length());
            return path().startsWith("s3://") && slash > "s3://".length() && slash < path().length() - 1;
        }
        String folder() {
            int slash = path().lastIndexOf('/');
            return slash < 0 ? "источнике" : path().substring(0, slash + 1);
        }
        String name() { return path().substring(path().lastIndexOf('/') + 1); }
        String hash() {
            String hash = candidate.metadata().path("sha256").asString("");
            return SHA_256.matcher(hash).matches() ? hash.toLowerCase(Locale.ROOT) : null;
        }
        String eTag() { return candidate.metadata().path("documentEvidence").path("eTag").asString(""); }
        Long size() {
            var size = candidate.metadata().path("sizeBytes");
            return size.isIntegralNumber() && size.canConvertToLong() && size.asLong() >= 0 ? size.asLong() : null;
        }
        Instant time(String key) {
            var time = candidate.metadata().path(key);
            if (!time.isString()) return null;
            try {
                return Instant.parse(time.asString());
            } catch (DateTimeParseException ignored) {
                return null;
            }
        }
        Instant modified() { return time("modificationTime"); }
        boolean syntheticAudit() {
            return "SYNTHETIC".equals(candidate.metadata().path("accessStatistics").path("quality").asString(""));
        }
        Instant confirmedRead() {
            var time = candidate.analysis().usage().lastAuditRead();
            return time != null && !time.isAfter(candidate.runStartedAt()) ? time : null;
        }
        boolean temporaryExtension() {
            String lower = name().toLowerCase(Locale.ROOT);
            return lower.endsWith(".tmp") || lower.endsWith(".temp");
        }
        boolean temporaryFolder() {
            String directory = s3() ? folder().substring("s3://".length()) : folder();
            if (s3()) directory = directory.substring(directory.indexOf('/') + 1);
            var folders = Arrays.asList(directory.toLowerCase(Locale.ROOT).split("/"));
            return folders.contains("temp") || folders.contains("tmp");
        }
        boolean emptyTemporaryFile() {
            return Long.valueOf(0).equals(size()) && EMPTY_FILE_SHA256.equals(hash())
                    && temporaryExtension() && temporaryFolder();
        }
        boolean disposableTemporaryFile() {
            return emptyTemporaryFile() || (size() != null && size() > 0 && temporaryExtension() && temporaryFolder()
                    && signal("SMALL_FILE") && signal("OLD_MODIFICATION"));
        }
        Confidence temporaryReviewConfidence() {
            boolean recentHint = candidate.analysis().usage().recentFilesystemAccessHint();
            if (emptyTemporaryFile()) return recentHint ? Confidence.MEDIUM : Confidence.HIGH;
            return disposableTemporaryFile() && !recentHint && !protectedCopy() ? Confidence.MEDIUM : Confidence.LOW;
        }
        boolean signal(String rule) {
            return candidate.analysis().assessment().signals().stream().anyMatch(signal -> rule.equals(signal.rule()));
        }
        boolean longInactive() {
            var assessment = candidate.analysis().assessment();
            return "OBSOLETE".equals(assessment.status()) && "NO_READS_OVER_UNUSED_WINDOW".equals(assessment.usageReason())
                    && candidate.analysis().usage().inactiveDays() != null;
        }
        boolean activeRetention() {
            return candidate.constraints().map(constraints -> constraints.templates().stream().anyMatch(Match::active)).orElse(false);
        }
        boolean knownActiveRetention() {
            return candidate.constraints().map(constraints -> constraints.templates().stream()
                    .anyMatch(match -> match.active() && match.retainUntil() != null)).orElse(false);
        }
        boolean requiresNormativeReview() {
            return candidate.constraints().map(constraints -> constraints.templates().stream()
                    .anyMatch(Match::requiresRetentionReview)).orElse(false);
        }
        boolean suggestedRetention() {
            return candidate.constraints().map(constraints -> constraints.templates().stream()
                    .anyMatch(Match::suggested)).orElse(false);
        }
        boolean needsRetentionScan() {
            return candidate.constraints().map(constraints -> constraints.needsScan()).orElse(true);
        }
        Set<String> incoming() {
            return candidate.constraints().map(constraints -> constraints.referencedBy()).orElse(Set.of());
        }
        RetentionStatus retentionStatus() {
            return candidate.constraints().map(constraints -> {
                if (knownActiveRetention()) return RetentionStatus.ACTIVE;
                if (constraints.needsScan()) return RetentionStatus.NEEDS_SCAN;
                if (activeRetention() || requiresNormativeReview()) return RetentionStatus.UNKNOWN;
                return constraints.templates().isEmpty() ? RetentionStatus.UNKNOWN : RetentionStatus.EXPIRED;
            }).orElse(RetentionStatus.UNKNOWN);
        }
        boolean hasDependency() {
            return candidate.constraints().map(constraints -> !constraints.referencedBy().isEmpty()
                    || (constraints.protectedByRetentionOrDependency() && !activeRetention()
                    && !requiresNormativeReview() && !constraints.needsScan()))
                    .orElse(false);
        }
        boolean protectedCopy() {
            return activeRetention() || hasDependency()
                    || candidate.constraints().map(value -> value.protectedByRetentionOrDependency()).orElse(false);
        }
        boolean protectedFromDeleteRecommendation() {
            return activeRetention() || !incoming().isEmpty()
                    || candidate.constraints().map(value -> value.protectedBeyondSuggestions()).orElse(false);
        }
        DependencyAnalysis dependencyAnalysis() {
            var constraints = candidate.constraints();
            var document = candidate.metadata().path("documentEvidence");
            boolean found = constraints.map(value -> !value.references().isEmpty() || !value.referencedBy().isEmpty())
                    .orElse(false);
            var coverage = DependencyCoverage.UNKNOWN;
            if (constraints.isPresent() && document.path("text").isBoolean() && document.path("complete").isBoolean()) {
                coverage = document.path("text").asBoolean() && document.path("complete").asBoolean()
                        ? DependencyCoverage.SCANNED_CONTENT : DependencyCoverage.LIMITED;
            }
            return new DependencyAnalysis(found, coverage);
        }
        ObjectFacts result(Role role, String reason, Eligibility eligibility, List<Restriction> restrictions, UUID archiveId) {
            var assessment = candidate.analysis().assessment();
            return new ObjectFacts(path(), size(), hash(), eTag().isBlank() ? null : eTag(), time("creationTime"),
                    modified(), assessment.s(), assessment.b(),
                    assessment.status(), assessment.usageReason(), candidate.analysis().usage(), assessment.signals(),
                    assessment.piiStatus(), retentionStatus(), candidate.constraints().orElse(null),
                    role, reason, eligibility, restrictions, archiveId, dependencyAnalysis(),
                    assessment.evidence() == null ? null : assessment.evidence().trace());
        }
    }

    private enum ReviewReason {
        RESCAN(Finding.RESCAN, Evidence.CONFIRMED, "Обновить сведения о сроках хранения", "Применимость шаблонов ещё не проверена.",
                "Запустить новый сбор с текущими шаблонами", Confidence.HIGH),
        AUDIT_COVERAGE(Finding.AUDIT_COVERAGE, Evidence.PRELIMINARY,
                "Уточнить покрытие аудита", "Журнал не подтверждает пригодный период наблюдения.",
                "Проверить полноту и даты покрытия журнала", Confidence.LOW),
        COOLING_USAGE(Finding.COOLING_USAGE, Evidence.CONFIRMED,
                "Проверить остывающие файлы", "Аудит подтверждает период без чтений, а метаданные содержат признаки ROT.",
                "Проверить назначение файлов и актуальность их хранения", Confidence.MEDIUM),
        OLD_MODIFICATION(Finding.OLD_MODIFICATION, Evidence.PRELIMINARY,
                "Проверить актуальность давно не изменявшихся файлов",
                "Даты изменения превышают настроенный порог давности. Достоверная история использования отсутствует или недостаточна.",
                "Уточнить у владельца назначение и актуальность файлов", Confidence.LOW),
        OLD_WITH_ROT(Finding.OLD_WITH_ROT, Evidence.PRELIMINARY,
                "Проверить старые файлы и рассмотреть архивную копию",
                "Кроме давней даты изменения найдены дополнительные признаки ROT. Истории недостаточно для вывода об использовании.",
                "Проверить назначение и сроки хранения, затем рассмотреть архивную копию", Confidence.MEDIUM),
        PROTECTED(Finding.PROTECTED_WITHOUT_HISTORY, Evidence.PRELIMINARY,
                "Проверить основания хранения связанных или защищённых документов",
                "Обнаружены действующие шаблоны хранения или зависимости. Достоверная история обращений недоступна.",
                "Сохранить защищённый экземпляр и уточнить обязательства, назначение и связи", Confidence.MEDIUM),
        TEMPORARY_WITHOUT_HISTORY(Finding.TEMPORARY_WITHOUT_HISTORY, Evidence.PRELIMINARY,
                "Проверить необходимость хранения временных файлов",
                "Признаки временного назначения сочетаются с давней датой изменения или малым размером. Использование не установлено.",
                "Проверить назначение и пригодность к устранению после проверки сроков хранения и связей", Confidence.MEDIUM);

        private final Finding finding;
        private final Evidence evidence;
        private final String title;
        private final String explanation;
        private final String action;
        private final Confidence confidence;

        ReviewReason(Finding finding, Evidence evidence, String title, String explanation, String action, Confidence confidence) {
            this.finding = finding;
            this.evidence = evidence;
            this.title = title;
            this.explanation = explanation;
            this.action = action;
            this.confidence = confidence;
        }

        boolean preliminary() {
            return this == OLD_MODIFICATION || this == OLD_WITH_ROT || this == TEMPORARY_WITHOUT_HISTORY || this == PROTECTED;
        }

        String description(FileData file) {
            if (this != TEMPORARY_WITHOUT_HISTORY) return explanation;
            if (file.emptyTemporaryFile()) {
                return "Размер 0 байт подтверждён SHA-256 пустого содержимого. Проверьте, нужно ли хранить этот временный файл. История обращений недоступна.";
            }
            if (file.disposableTemporaryFile()) {
                return "Старый малый файл имеет временное расширение и находится во временной папке. История обращений недоступна. "
                        + (file.protectedCopy() ? "Уточните назначение и основания хранения."
                        : "Уточните назначение и проверьте возможность устранения после проверки ограничений.");
            }
            return "Обнаружены отдельные признаки временного назначения. Уточните назначение и актуальность файла у владельца. История обращений недоступна.";
        }

        static ReviewReason of(FileData file) {
            var assessment = file.candidate().analysis().assessment();
            if (assessment.s() == null) {
                boolean old = file.signal("OLD_MODIFICATION");
                boolean small = file.signal("SMALL_FILE");
                if ((file.temporaryExtension() || file.temporaryFolder()) && (old || small)) return TEMPORARY_WITHOUT_HISTORY;
                if (old && (small || file.signal("NAME_MARKER") || file.signal("FOLDER_MARKER")
                        || file.signal("INACTIVE_OWNER"))) return OLD_WITH_ROT;
                if (old) return OLD_MODIFICATION;
            }
            if (file.needsRetentionScan()) return RESCAN;
            if (!file.s3() && assessment.s() == null && (file.activeRetention() || file.hasDependency())) return PROTECTED;
            if ("NO_READS_OVER_COOLING_WINDOW".equals(assessment.usageReason()) && assessment.b() > 0) {
                return COOLING_USAGE;
            }
            var basis = file.candidate().analysis().usage().basis();
            return file.s3() && (basis == UsageBasis.UNVERIFIED_AUDIT_COVERAGE || basis == UsageBasis.NO_AUDIT)
                    ? AUDIT_COVERAGE : null;
        }
    }
}
