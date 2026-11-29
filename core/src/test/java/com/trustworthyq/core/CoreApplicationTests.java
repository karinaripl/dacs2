package com.trustworthyq.core;

import com.trustworthyq.core.collection.documents.DocumentIndex;
import com.trustworthyq.core.collection.documents.DocumentTemplates;
import com.trustworthyq.core.collection.documents.FilesystemArchive;
import com.trustworthyq.core.collection.recommendations.Recommendation;
import com.trustworthyq.core.collection.recommendations.RecommendationDecisionService;
import com.trustworthyq.core.collection.repository.AgentResponseRepository;
import com.trustworthyq.core.collection.service.CollectionService;
import com.trustworthyq.core.source.s3.S3Archive;
import com.trustworthyq.core.source.service.ImplService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "KEYCLOAK_SCHEME=http",
        "KEYCLOAK_PORT=8080"
})
class CoreApplicationTests {
    private static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired DatabaseClient database;
    @Autowired AgentResponseRepository responses;
    @Autowired DocumentTemplates templates;
    @Autowired DocumentIndex documents;
    @Autowired CollectionService collections;
    @Autowired RecommendationDecisionService recommendationDecisions;
    @Autowired S3Archive archive;
    @Autowired ImplService implementations;
    @Autowired TransactionalOperator transaction;
    @Autowired JsonMapper json;

    @Test
    void contextLoads() {
    }

    @Test
    void matchesSavedTemplateInLatestRunAndFiltersRecommendationsBeforePaging() {
        UUID owner = UUID.randomUUID();
        UUID impl = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        database.sql("""
                INSERT INTO impl (id, owner_id, name, config, state, source_id)
                VALUES (:id, :owner, 'Fixture documents', '{}'::jsonb, 'NOT_RUN',
                        'a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a14')
                """).bind("id", impl).bind("owner", owner).fetch().rowsUpdated().block(WAIT);
        var template = templates.save(owner, null,
                new DocumentTemplates.Template(null, "Договор", "/contracts/", "", "", 365)).block(WAIT);
        assertThat(template).isNotNull();
        var edited = templates.save(owner, template.id(),
                new DocumentTemplates.Template(null, "Договоры", "/contracts/", "", "", null, 2)).block(WAIT);
        assertThat(edited).isNotNull();
        assertThat(edited.id()).isEqualTo(template.id());
        assertThat(templates.list(owner).collectList().block(WAIT)).containsExactly(edited);
        Instant auditRead = Instant.now().minusSeconds(60);
        Instant auditStart = auditRead.minus(Duration.ofDays(10));
        Instant auditEnd = auditRead.plusSeconds(30);
        responses.start(run, owner, impl).then(responses.save("""
                {"requestId":"%s","id":"%s","batchIndex":0,"status":"BATCH","items":[
                  {"path":"s3://docs/contracts/a.pdf","pii":{"status":"REVIEW_REQUIRED"},
                   "accessStatistics":{"successfulReads":1,"lastReadTime":"%s","coverageStart":"%s","coverageEnd":"%s","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"},
                   "documentEvidence":{"references":[],"explicitLinks":[],"evaluatedRules":[],"matchingRules":[],"complete":true,"text":true,"eTag":"abc"}},
                  {"path":"s3://docs/no-usage.txt",
                   "documentEvidence":{"references":[],"explicitLinks":[],"evaluatedRules":[],"matchingRules":[],"complete":true,"text":true}},
                  {"path":"s3://docs/report.md","accessStatistics":{"successfulReads":1,"lastReadTime":"%s","coverageStart":"%s","coverageEnd":"%s","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"},
                   "documentEvidence":{"references":["contracts/a.pdf"],"explicitLinks":["contracts/a.pdf"],
                   "evaluatedRules":[],"matchingRules":[],"complete":true,"text":true,"eTag":"def"}},
                  {"path":"s3://docs/reviewed.md","accessStatistics":{"successfulReads":1,"lastReadTime":"%s","coverageStart":"%s","coverageEnd":"%s","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE"},
                   "documentEvidence":{"references":[],"explicitLinks":[],"evaluatedRules":[],"matchingRules":[],"complete":true,"text":true}}]}
                """.formatted(run, impl, auditRead, auditStart, auditEnd, auditRead, auditStart, auditEnd,
                auditRead, auditStart, auditEnd))).then(responses.save("""
                {"requestId":"%s","id":"%s","batchIndex":1,"status":"COMPLETED","items":[]}
                """.formatted(run, impl))).block(WAIT);

        var index = documents.load(owner, impl, null).block(WAIT);
        assertThat(index).isNotNull();
        assertThat(index.blocked()).containsExactlyInAnyOrder("s3://docs/contracts/a.pdf", "s3://docs/report.md");
        assertThat(collections.recommendations(owner, run, 0, 1).block(WAIT))
                .singleElement().satisfies(score -> assertThat(score.path()).isEqualTo("s3://docs/report.md"));
        assertThat(collections.recommendations(owner, run, 1, 1).block(WAIT))
                .singleElement().satisfies(score -> assertThat(score.path()).isEqualTo("s3://docs/reviewed.md"));

        UUID contractEntry = archiveFixture(owner, impl, "contracts/a.pdf", "abc");
        UUID reportEntry = archiveFixture(owner, impl, "report.md", "def");
        assertThatThrownBy(() -> archive.deletePlan(owner, impl, reportEntry, false).block(WAIT))
                .hasMessageContaining("Срок хранения");

        templates.delete(owner, template.id()).block(WAIT);
        assertThat(templates.list(owner).collectList().block(WAIT)).isEmpty();
        var single = archive.deletePlan(owner, impl, contractEntry, false).block(WAIT);
        assertThat(single).isNotNull();
        assertThat(single.ids()).containsExactly(contractEntry);
        var plan = archive.deletePlan(owner, impl, contractEntry, true).block(WAIT);
        assertThat(plan).isNotNull();
        assertThat(plan.ids()).containsExactly(reportEntry, contractEntry);
    }

    @Test
    void graphPageKeepsRunBoundariesAndReturnsOnlySourceBackedFacts() {
        UUID owner = UUID.randomUUID();
        UUID impl = UUID.randomUUID();
        UUID oldRun = UUID.randomUUID();
        UUID newRun = UUID.randomUUID();
        Instant readAt = Instant.now().minusSeconds(30);
        Instant coverageStart = Instant.now().minus(Duration.ofDays(10));
        Instant coverageEnd = Instant.now().minusSeconds(10);
        database.sql("""
                INSERT INTO impl (id, owner_id, name, config, state, source_id)
                VALUES (:id, :owner, 'Graph fixture', '{}'::jsonb, 'NOT_RUN',
                        'a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a14')
                """).bind("id", impl).bind("owner", owner).fetch().rowsUpdated().block(WAIT);

        saveGraphRun(oldRun, owner, impl, """
                {"path":"s3://docs/report.md","extension":"md","sizeBytes":1024,
                 "creationTime":"2020-01-01T00:00:00Z","modificationTime":"2024-01-01T00:00:00Z",
                 "lastAccessTime":"%s","owner":{"id":"sid-1","displayName":"Owner One"},
                 "accessRights":[{"type":"CanonicalUser","principal":"sid-1","permission":"READ"}],
                 "sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","simhash":"0123456789abcdef","sourceVersionId":"report-version-1",
                 "accessStatistics":{"successfulReads":3,"lastReadTime":"%s","coverageStart":"%s","coverageEnd":"%s","quality":"VERIFIED","qualityReason":"AUDIT_COVERAGE_CONFIRMED_COMPLETE_BY_SOURCE",
                   "evidenceIds":["sha256:read-event-1"],"lastReadEvidenceId":"sha256:read-event-1"},
                 "documentEvidence":{"references":["appendix.md"],"explicitLinks":["appendix.md"],
                   "evaluatedRules":[],"matchingRules":[],"complete":true,"text":true,"eTag":"report-v1","textFingerprints":[]}},
                {"path":"s3://docs/appendix.md","extension":"md","sizeBytes":512,
                 "modificationTime":"2023-01-01T00:00:00Z","sha256":"appendix-hash",
                 "documentEvidence":{"references":[],"explicitLinks":[],"evaluatedRules":[],"matchingRules":[],
                   "complete":true,"text":true,"eTag":"appendix-v1","textFingerprints":[]}},
                {"path":"s3://docs/report-copy.md","extension":"md","sizeBytes":1024,
                 "modificationTime":"2025-01-01T00:00:00Z","sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                 "documentEvidence":{"references":[],"explicitLinks":[],"evaluatedRules":[],"matchingRules":[],
                   "complete":true,"text":true,"eTag":"copy-v1","textFingerprints":[]}},
                {"path":"s3://docs/unknown-hash.md","extension":"md","sizeBytes":512,
                 "modificationTime":"2025-01-01T00:00:00Z",
                 "documentEvidence":{"references":[],"explicitLinks":[],"evaluatedRules":[],"matchingRules":[],
                   "complete":true,"text":true,"eTag":"unknown-hash-v1","textFingerprints":[]}}
                """.formatted(readAt, readAt, coverageStart, coverageEnd));

        saveGraphRun(newRun, owner, impl, """
                {"path":"s3://docs/report.md","extension":"md","sizeBytes":1024,
                 "creationTime":"2020-01-01T00:00:00Z","modificationTime":"2026-11-01T00:00:00Z",
                 "sha256":"changed-hash","simhash":"0123456789abcdef",
                 "documentEvidence":{"references":[],"explicitLinks":[],"evaluatedRules":[],"matchingRules":[],
                   "complete":true,"text":true,"eTag":"report-v2","textFingerprints":[]}},
                {"path":"s3://docs/appendix.md","extension":"md","sizeBytes":512,
                 "modificationTime":"2023-01-01T00:00:00Z","sha256":"appendix-hash",
                 "documentEvidence":{"references":[],"explicitLinks":[],"evaluatedRules":[],"matchingRules":[],
                   "complete":true,"text":true,"eTag":"appendix-v2","textFingerprints":[]}},
                {"path":"s3://docs/report-copy.md","extension":"md","sizeBytes":1024,
                 "modificationTime":"2025-01-01T00:00:00Z","sha256":"same-hash",
                 "documentEvidence":{"references":[],"explicitLinks":[],"evaluatedRules":[],"matchingRules":[],
                   "complete":true,"text":true,"eTag":"copy-v2","textFingerprints":[]}}
                """);

        var latest = documents.load(owner, impl, null).block(WAIT);
        assertThat(latest).isNotNull();
        assertThat(latest.runId()).isEqualTo(newRun);
        var current = latest.page("s3://docs/report.md", "graph", 0, 5).items().getFirst();
        assertThat(current.references()).isEmpty();
        assertThat(current.related()).isEmpty();

        var historical = documents.load(owner, impl, oldRun).block(WAIT);
        assertThat(historical).isNotNull();
        var oldPage = historical.page("s3://docs/report.md", "graph", 0, 5);
        var report = oldPage.items().getFirst();
        assertThat(report.references()).containsExactly("s3://docs/appendix.md");
        assertThat(report.related()).singleElement().satisfies(duplicate -> {
            assertThat(duplicate.kind()).isEqualTo("IDENTICAL_CONTENT");
            assertThat(duplicate.preferredPath()).isEqualTo("s3://docs/report-copy.md");
            assertThat(duplicate.similarityPercent()).isNull();
        });
        assertThat(report.referenceEdges()).singleElement().satisfies(edge -> {
            assertThat(edge.direction()).isEqualTo("OUTGOING");
            assertThat(edge.toPath()).isEqualTo("s3://docs/appendix.md");
            assertThat(edge.evidence()).extracting(DocumentIndex.ReferenceProof::kind).containsExactly("DOCUMENT_LINK");
        });
        assertThat(report.facts()).satisfies(facts -> {
            assertThat(facts.sizeBytes()).isEqualTo(1024L);
            assertThat(facts.owner().displayName()).isEqualTo("Owner One");
            assertThat(facts.accessRights()).singleElement().satisfies(grant -> assertThat(grant.permission()).isEqualTo("READ"));
            assertThat(facts.accessStatistics().successfulReads()).isEqualTo(3L);
        });
        assertThat(report.aging().u()).isEqualTo(.1);
        var trace = report.aging().evidence().trace();
        assertThat(trace.metrics().getFirst().inputs())
                .filteredOn(fact -> "last-read-time".equals(fact.id()))
                .singleElement().satisfies(fact -> assertThat(fact.evidenceIds())
                        .containsExactly("S3_AUDIT_EVENT:s3://docs/report.md:sha256:read-event-1"));
        assertThat(trace.metrics().get(1).inputs()).filteredOn(fact -> !"newer-exact-duplicate".equals(fact.id()))
                .allSatisfy(fact -> assertThat(fact.evidenceIds())
                        .containsExactly("S3_VERSION:s3://docs/report.md:report-version-1"));
        assertThat(trace.metrics().get(1).inputs())
                .filteredOn(fact -> "newer-exact-duplicate".equals(fact.id()))
                .singleElement().satisfies(fact -> assertThat(fact.evidenceIds())
                        .containsExactly("COLLECTION_HASH_GROUP:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                                "NEWER_DUPLICATE_RELATION:s3://docs/report.md:s3://docs/report-copy.md"));
        var unknownDuplicateAssessment = historical.page("s3://docs/unknown-hash.md", "graph", 0, 5)
                .items().getFirst().aging();
        assertThat(unknownDuplicateAssessment.evidence().limitations()).contains("EXACT_DUPLICATE_UNKNOWN");
        assertThat(unknownDuplicateAssessment.evidence().trace().metrics().get(1).inputs())
                .filteredOn(fact -> "newer-exact-duplicate".equals(fact.id()))
                .singleElement().satisfies(fact -> assertThat(fact.confidence())
                        .isEqualTo(com.trustworthyq.core.collection.scoring.AgingCalculator.ConfidenceState.INCOMPLETE));

        var serialized = json.readTree(json.writeValueAsString(oldPage));
        assertThat(serialized.path("runId").asString()).isEqualTo(oldRun.toString());
        assertThat(serialized.path("items").get(0).path("referenceEdges").get(0).path("algorithm").asString())
                .isEqualTo("DOCUMENT_REFERENCE_EXTRACTION_V1");
        assertThat(serialized.at("/items/0/aging/evidence/trace/metrics/0/inputs/2/evidenceIds/0").asString())
                .isEqualTo("S3_AUDIT_EVENT:s3://docs/report.md:sha256:read-event-1");

        var recommendationPage = recommendationDecisions.page(owner, oldRun,
                com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status.PENDING, null,
                Recommendation.Sort.SIGNIFICANCE, 0, 100).block(WAIT);
        assertThat(recommendationPage).isNotNull();
        assertThat(recommendationPage.items()).extracting(Recommendation::type)
                .as("recommendation types for the duplicate fixture").contains(Recommendation.Type.REMOVE_DUPLICATES);
        var duplicateCard = recommendationPage.items().stream()
                .filter(item -> item.type() == Recommendation.Type.REMOVE_DUPLICATES).findFirst().orElseThrow();
        var recommendationDetail = recommendationDecisions.detail(owner, oldRun, duplicateCard.id()).block(WAIT);
        assertThat(recommendationDetail).isNotNull();
        assertThat(recommendationDetail.objects()).allSatisfy(object ->
                assertThat(object.calculationTrace()).isNotNull().satisfies(objectTrace ->
                        assertThat(objectTrace.metrics()).extracting(metric -> metric.metric())
                                .contains("U", "B", "S")));
        var serializedRecommendation = json.readTree(json.writeValueAsString(recommendationDetail));
        assertThat(serializedRecommendation.at("/objects/0/calculationTrace/metrics/0/metric").asString())
                .isEqualTo("U");
        assertThatThrownBy(() -> documents.load(UUID.randomUUID(), impl, null).block(WAIT))
                .hasMessageContaining("Impl not found");
    }

    private void saveGraphRun(UUID run, UUID owner, UUID impl, String items) {
        responses.start(run, owner, impl).then(responses.save("""
                {"requestId":"%s","id":"%s","batchIndex":0,"status":"BATCH","items":[%s]}
                """.formatted(run, impl, items))).then(responses.save("""
                {"requestId":"%s","id":"%s","batchIndex":1,"status":"COMPLETED","items":[]}
                """.formatted(run, impl))).block(WAIT);
    }

    private UUID archiveFixture(UUID owner, UUID impl, String key, String eTag) {
        UUID id = UUID.randomUUID();
        database.sql("""
                INSERT INTO s3_archive (id, owner_id, impl_id, state, payload)
                VALUES (:id, :owner, :impl, 'ARCHIVED', CAST(:payload AS jsonb))
                """).bind("id", id).bind("owner", owner).bind("impl", impl)
                .bind("payload", """
                        {"source":{"bucket":"docs","key":"%s"}, "destination":{"bucket":"archive","key":"%s"},
                         "sizeBytes":1,"storageId":"fixture","original":{"eTag":"%s"},"archive":{"eTag":"%s"}}
                        """.formatted(key, key, eTag, eTag)).fetch().rowsUpdated().block(WAIT);
        return id;
    }

    @Test
    void archivesFilesystemCopiesFromCompletedCollection(@TempDir Path source, @TempDir Path destination) throws Exception {
        UUID owner = UUID.randomUUID();
        UUID impl = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        Path file = Files.writeString(source.resolve("report.txt"), "fixture");
        var modified = Files.getLastModifiedTime(file).toInstant();
        var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        database.sql("""
                INSERT INTO impl (id, owner_id, name, config, state, source_id)
                VALUES (:id, :owner, 'Fixture filesystem', '{"directory":"."}'::jsonb, 'NOT_RUN',
                        'a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a15')
                """).bind("id", impl).bind("owner", owner).fetch().rowsUpdated().block(WAIT);
        responses.start(run, owner, impl).then(responses.save("""
                {"requestId":"%s","id":"%s","batchIndex":0,"status":"BATCH","items":[
                  {"path":"file:///report.txt","modificationTime":"%s","sha256":"%s",
                   "documentEvidence":{"references":[],"evaluatedRules":[],"matchingRules":[],"complete":true,"text":true}},
                  {"path":"file:///index.md",
                   "documentEvidence":{"references":["report.txt"],"evaluatedRules":[],"matchingRules":[],"complete":true,"text":true}}]}
                """.formatted(run, impl, modified, hash))).then(responses.save("""
                {"requestId":"%s","id":"%s","batchIndex":1,"status":"COMPLETED","items":[]}
                """.formatted(run, impl))).block(WAIT);
        var graph = documents.load(owner, impl, null).block(WAIT);
        assertThat(graph).isNotNull();
        assertThat(graph.page("report.txt", "graph", 0, 10).items()).singleElement()
                .satisfies(item -> assertThat(item.referencedBy()).containsExactly("file:///index.md"));
        var files = new FilesystemArchive(documents, database, implementations, transaction, json,
                source.toString(), destination.toString());
        String path = "file:///report.txt";
        var entry = files.create(owner, impl, path).block(WAIT);
        assertThat(entry).isNotNull();
        assertThat(files.create(owner, impl, path).block(WAIT)).isEqualTo(entry);
        var page = files.page(owner, impl, 0, 25).block(WAIT);
        assertThat(page).isNotNull();
        assertThat(page.items()).containsExactly(entry);
        var download = files.download(owner, impl, entry.id()).block(WAIT);
        assertThat(download).isNotNull();
        assertThat(Files.readString(download.resource().getFile().toPath())).isEqualTo("fixture");
        assertThat(Files.readString(file)).isEqualTo("fixture");

        templates.save(owner, null, new DocumentTemplates.Template(null, "Отчёт", "", "report", "", 365)).block(WAIT);
        assertThatThrownBy(() -> files.create(owner, impl, path).block(WAIT)).hasMessageContaining("сроком хранения");
    }
}
