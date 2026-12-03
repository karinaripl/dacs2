package com.trustworthyq.core.collection.documents;

import org.springframework.http.HttpStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class RetentionBatch {
    private static final int MAX_DOCUMENTS = 100;
    private final DocumentIndex documents;
    private final DatabaseClient database;
    private final JsonMapper json;
    private final TransactionalOperator transaction;

    public RetentionBatch(DocumentIndex documents, DatabaseClient database, JsonMapper json, TransactionalOperator transaction) {
        this.documents = documents;
        this.database = database;
        this.json = json;
        this.transaction = transaction;
    }

    record Request(UUID runId, UUID policyId, List<String> paths, Integer commonYear, Boolean confirmMissing, String token) {}
    enum Status { READY, READY_WITHOUT_YEAR, MISSING, CONFLICT, PRESERVED }
    record Row(String path, Integer year, String minimumUntil, Status status, RetentionEventEvidence evidence) {}
    record Preview(RetentionCatalog.Policy policy, List<Row> rows, long ready, String token) {}
    record Write(String pathKey, String hash, Integer year) {}
    private record Plan(Preview preview, List<Write> writes) {}

    Mono<Preview> preview(UUID owner, UUID impl, Request request) {
        return prepare(owner, impl, request).map(Plan::preview);
    }

    Mono<Long> confirm(UUID owner, UUID impl, Request request) {
        return prepare(owner, impl, request).flatMap(plan -> {
            if (!Objects.equals(request.token(), plan.preview().token()) || plan.writes().isEmpty()) {
                return Mono.error(conflict("Обновите предпросмотр перед подтверждением."));
            }
            return database.sql("""
                    INSERT INTO document_retention_confirmations
                        (owner_id, implementation_id, path_key, sha256, policy_id, event_year)
                    SELECT :owner, :impl, candidate."pathKey", candidate.hash, :policy, candidate.year
                    FROM jsonb_to_recordset(CAST(:rows AS jsonb)) AS candidate("pathKey" text, hash text, year integer)
                    ON CONFLICT (owner_id, implementation_id, path_key, sha256, policy_id)
                    DO UPDATE SET event_year = EXCLUDED.event_year
                    WHERE document_retention_confirmations.event_year IS NULL AND EXCLUDED.event_year IS NOT NULL
                    """).bind("owner", owner).bind("impl", impl).bind("policy", request.policyId())
                    .bind("rows", json.writeValueAsString(plan.writes())).fetch().rowsUpdated()
                    .flatMap(updated -> updated == plan.writes().size() ? Mono.just(updated)
                            : Mono.error(conflict("Подтверждения изменились. Обновите предпросмотр.")))
                    .as(transaction::transactional);
        });
    }

    private Mono<Plan> prepare(UUID owner, UUID impl, Request request) {
        var policy = RetentionCatalog.POLICIES.stream()
                .filter(p -> p.id().equals(request.policyId())).findFirst().orElse(null);
        if (policy == null || request.runId() == null || request.paths() == null
                || request.paths().isEmpty() || request.paths().size() > MAX_DOCUMENTS
                || request.paths().stream().anyMatch(path -> path == null || path.isBlank() || path.length() > 4096)
                || request.paths().stream().distinct().count() != request.paths().size()
                || request.commonYear() != null && (request.commonYear() < 1 || request.commonYear() > Year.now().getValue())) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Проверьте политику, год и выборку до 100 документов."));
        }
        return documents.load(owner, impl, request.runId()).map(index -> {
            var rows = new ArrayList<Row>();
            var writes = new ArrayList<Write>();
            var versions = new ArrayList<String>();
            for (String path : request.paths()) {
                var node = index.nodes().get(path);
                if (node == null || node.hash() == null || !node.hash().matches("[0-9a-fA-F]{64}")) {
                    throw conflict("В выборке есть документ без проверенной версии в выбранном сборе.");
                }
                var match = node.matches().stream().filter(rule -> rule.id().equals(policy.id())).findFirst()
                        .orElseThrow(() -> conflict("В выборке есть документ без совпадения с выбранной политикой."));
                var row = row(match, path, request.commonYear(), Boolean.TRUE.equals(request.confirmMissing()));
                rows.add(row);
                versions.add(node.hash());
                if (row.status() == Status.READY || row.status() == Status.READY_WITHOUT_YEAR) {
                    writes.add(new Write(DocumentIndex.pathKey(path), node.hash(), row.year()));
                }
            }
            String token = DocumentIndex.pathKey(json.writeValueAsString(List.of(owner, impl, request.runId(),
                    policy.id(), rows, versions)));
            return new Plan(new Preview(policy, rows, writes.size(), token), writes);
        });
    }

    static Row row(DocumentIndex.Match match, String path, Integer commonYear, boolean confirmMissing) {
        var evidence = match.eventEvidence();
        if (match.eventYear() != null) {
            return new Row(path, match.eventYear(), match.calculation().minimumUntil(), Status.PRESERVED, evidence);
        }
        Integer proposed = evidence == null || evidence.preview() == null ? null : evidence.preview().eventYear();
        if (evidence != null && evidence.status() == RetentionEventEvidence.Status.CONFLICT
                || proposed != null && commonYear != null && !proposed.equals(commonYear)
                || commonYear != null && evidence != null && evidence.filenameYears().stream().anyMatch(year -> !commonYear.equals(year))) {
            return new Row(path, proposed, null, Status.CONFLICT, evidence);
        }
        Integer year = commonYear == null ? proposed : commonYear;
        if (year == null) {
            var status = confirmMissing && match.suggested() ? Status.READY_WITHOUT_YEAR : Status.MISSING;
            return new Row(path, null, null, status, evidence);
        }
        String minimum = match.policy().startDate(year).plusYears(match.policy().minimumYears()).toString();
        return new Row(path, year, minimum, Status.READY, evidence);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
