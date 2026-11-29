package com.trustworthyq.core.collection.recommendations;

import com.trustworthyq.core.collection.recommendations.Recommendation.*;
import com.trustworthyq.core.collection.recommendations.RecommendationDecision.Status;
import com.trustworthyq.core.collection.repository.RecommendationDecisionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import io.r2dbc.spi.Row;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Service @RequiredArgsConstructor @EnableScheduling @Slf4j
public class RecommendationJobs {
    private final DatabaseClient database;
    private final RecommendationService recommendations;
    private final RecommendationDecisionService service;
    private final RecommendationDecisionRepository decisions;
    private final RecommendationBasis basis;
    private final JsonMapper json;
    private final TransactionalOperator transaction;
    private final AtomicBoolean working = new AtomicBoolean();
    public record Input(List<UUID> ids, boolean all, Type type, Status queueStatus, Status decision, String comment, Instant postponedUntil, String basisFingerprint) {}
    public record Item(UUID id, String fingerprint) {}
    public record Payload(List<Item> items, Status queueStatus, Status decision, Instant until, String comment) {}
    public record Job(UUID id, String status, int total, int processed, int saved, int skipped, List<UUID> failedIds, String error,
                      List<UUID> recommendationIds, Status decision) {}
    record Work(UUID id, UUID owner, UUID run, Payload payload, int processed) {}
    public record SelectionInput(List<UUID> ids, Status status) {}
    public record Selection(List<UUID> ids) {}

    public Mono<Selection> selection(UUID owner, UUID run, SelectionInput input) {
        if (input.ids() == null || input.status() == null || input.ids().size() > 10000) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите выбор и очередь рекомендаций."));
        }
        Set<UUID> selected = new HashSet<>(input.ids());
        return recommendations.queue(owner, run).flatMap(queue -> decisions.decisions(owner, queue.implementationId())
                .collectMap(RecommendationDecision::recommendationId).map(stored -> new Selection(queue.entries().stream()
                        .filter(detail -> selected.contains(detail.recommendation().id()) && detail.recommendation().type() != Type.KEEP)
                        .filter(detail -> {
                            var previous = stored.get(detail.recommendation().id());
                            Status status = previous != null && service.applies(previous, detail, queue, basis.fingerprint(detail), Instant.now())
                                    ? previous.status() : detail.recommendation().status();
                            return status == input.status();
                        }).map(detail -> detail.recommendation().id()).toList())));
    }

    public Mono<Job> create(UUID owner, UUID run, Input input) {
        if (input.decision() == null || input.decision() == Status.PENDING || input.queueStatus() == null || (!input.all() && (input.ids() == null || input.ids().isEmpty())))
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Выберите рекомендации и решение."));
        if (input.comment() != null && input.comment().length()>1000) return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,"Комментарий слишком длинный."));
        if (input.postponedUntil()!=null && (input.decision()!=Status.POSTPONED || !input.postponedUntil().isAfter(Instant.now()))) return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,"Выберите дату в будущем."));
        return recommendations.queue(owner, run).flatMap(queue -> {
            if (!queue.latest()) return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, "Выберите последний завершённый сбор."));
            return decisions.decisions(owner, queue.implementationId()).collectMap(RecommendationDecision::recommendationId).flatMap(stored -> {
                Set<UUID> selected = new HashSet<>(input.ids() == null ? List.of() : input.ids());
                var items = queue.entries().stream().filter(detail -> {
                    var card = detail.recommendation();
                    var previous = stored.get(card.id());
                    var status = previous != null && service.applies(previous, detail, queue, basis.fingerprint(detail), Instant.now()) ? previous.status() : card.status();
                    return card.type() != Type.KEEP && status == input.queueStatus() && (input.all() ? input.type() == null || card.type() == input.type() : selected.contains(card.id()));
                }).map(detail -> new Item(detail.recommendation().id(), basis.fingerprint(detail))).toList();
                if (items.isEmpty() || (!input.all() && items.size() != selected.size())) return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, "Выбор изменился. Обновите рекомендации."));
                if (input.basisFingerprint()!=null && (items.size()!=1 || !items.getFirst().fingerprint().equals(input.basisFingerprint()))) return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT,"Основания изменились. Обновите рекомендацию."));
                return database.sql("SELECT id FROM collection_runs WHERE id=:run AND owner_id=:owner FOR UPDATE")
                        .bind("owner", owner).bind("run", run).map((row, meta) -> row.get("id", UUID.class)).one()
                        .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Сбор не найден.")))
                        .thenMany(database.sql("""
                                SELECT DISTINCT item->>'id' AS recommendation_id FROM recommendation_jobs j
                                CROSS JOIN LATERAL jsonb_array_elements(j.payload->'items') item
                                WHERE j.owner_id=:owner AND j.run_id=:run AND j.status='RUNNING'
                                """).bind("owner", owner).bind("run", run)
                                .map((row, meta) -> UUID.fromString(row.get("recommendation_id", String.class))).all())
                        .collectList().flatMap(reserved -> {
                            List<Item> available = availableItems(items, Set.copyOf(reserved), input.all());
                            UUID id = UUID.randomUUID();
                            var payload = new Payload(available, input.queueStatus(), input.decision(), input.decision() == Status.POSTPONED ? input.postponedUntil()!=null ? input.postponedUntil() : Instant.now().plusSeconds(7 * 86400) : null, input.comment());
                            return database.sql("INSERT INTO recommendation_jobs(id,owner_id,run_id,payload,total) VALUES(:id,:owner,:run,CAST(:payload AS jsonb),:total)")
                                    .bind("id",id).bind("owner",owner).bind("run",run).bind("payload",json.writeValueAsString(payload)).bind("total",available.size()).fetch().rowsUpdated().then(get(owner,run,id));
                        }).as(transaction::transactional);
            });
        });
    }
    public Mono<Job> get(UUID owner, UUID run, UUID id) {
        return database.sql("SELECT id,status,total,processed,saved,skipped,failed_ids::text AS failed_data,error,payload::text AS data FROM recommendation_jobs WHERE id=:id AND owner_id=:owner AND run_id=:run")
                .bind("id",id).bind("owner",owner).bind("run",run).map((row,meta) -> readJob(row)).one()
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND,"Задача не найдена.")));
    }
    public Flux<Job> list(UUID owner, UUID run) {
        return database.sql("""
                SELECT id,status,total,processed,saved,skipped,failed_ids::text AS failed_data,error,payload::text AS data
                FROM recommendation_jobs WHERE owner_id=:owner AND run_id=:run AND
                  (status='RUNNING' OR id IN (SELECT id FROM recommendation_jobs
                    WHERE owner_id=:owner AND run_id=:run AND status<>'RUNNING' ORDER BY updated_at DESC,id DESC LIMIT 10))
                ORDER BY created_at DESC,id DESC
                """).bind("owner",owner).bind("run",run).map((row,meta)->readJob(row)).all();
    }

    static List<Item> availableItems(List<Item> requested, Set<UUID> reserved, boolean all) {
        if (!all && requested.stream().anyMatch(item -> reserved.contains(item.id()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Часть выбранных рекомендаций уже обрабатывается. Выберите другие рекомендации.");
        }
        var available = requested.stream().filter(item -> !reserved.contains(item.id())).toList();
        if (available.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Нет доступных рекомендаций для обработки. Обновите очередь.");
        return available;
    }

    private Job readJob(Row row) {
        var payload = json.readValue(row.get("data",String.class), Payload.class);
        return new Job(row.get("id",UUID.class),row.get("status",String.class),row.get("total",Integer.class),
                row.get("processed",Integer.class),row.get("saved",Integer.class),row.get("skipped",Integer.class),
                json.readValue(row.get("failed_data",String.class),json.getTypeFactory().constructCollectionType(List.class, UUID.class)),
                row.get("error",String.class),payload.items().stream().map(Item::id).toList(),payload.decision());
    }
    @Scheduled(fixedDelay=500)
    public void tick() {
        if (!working.compareAndSet(false,true)) return;
        database.sql("SELECT id,owner_id,run_id,payload::text AS data,processed FROM recommendation_jobs WHERE status='RUNNING' ORDER BY created_at LIMIT 1")
                .map((row,meta)-> new Work(row.get("id",UUID.class),row.get("owner_id",UUID.class),row.get("run_id",UUID.class),json.readValue(row.get("data",String.class),Payload.class),row.get("processed",Integer.class))).one()
                .flatMap(work -> process(work).onErrorResume(error -> database.sql("UPDATE recommendation_jobs SET status='FAILED',error='Не удалось продолжить задачу. Проверьте доступность сбора.',updated_at=now() WHERE id=:id").bind("id",work.id()).fetch().rowsUpdated().then()))
                .doFinally(signal -> working.set(false)).subscribe(ignored->{}, error->log.warn("Decision worker failed: {}",error.getClass().getSimpleName()));
    }
    Mono<Void> process(Work work) {
        return recommendations.queue(work.owner(),work.run()).flatMap(queue -> decisions.decisions(work.owner(),queue.implementationId()).collectMap(RecommendationDecision::recommendationId).flatMap(stored -> {
            Map<UUID, Detail> byId = new HashMap<>(); queue.entries().forEach(detail -> byId.put(detail.recommendation().id(),detail));
            return Flux.fromIterable(work.payload().items().subList(work.processed(),Math.min(work.processed()+25,work.payload().items().size())))
                .concatMap(item -> {
                    Detail detail = byId.get(item.id());
                    if (detail == null || !queue.latest() || !item.fingerprint().equals(basis.fingerprint(detail))) return advance(work,item.id(),"failed");
                    var previous = stored.get(item.id());
                    Status status = previous != null && service.applies(previous,detail,queue,basis.fingerprint(detail),Instant.now()) ? previous.status() : detail.recommendation().status();
                    if (status != work.payload().queueStatus() && status != work.payload().decision()) return advance(work,item.id(),"failed");
                    if (work.payload().decision()==Status.APPROVED && !detail.recommendation().canApprove()) return advance(work,item.id(),"skipped");
                    return service.decidePrepared(work.owner(),work.run(),detail,queue,new RecommendationDecision.Request(work.payload().decision(),item.fingerprint(),work.payload().comment(),work.payload().until()))
                        .thenReturn("saved").onErrorReturn("failed").flatMap(result->advance(work,item.id(),result));
                }).then();
        }));
    }
    Mono<Void> advance(Work work, UUID item, String result) {
        return database.sql("UPDATE recommendation_jobs SET processed=processed+1,saved=saved+:saved,skipped=skipped+:skipped,failed_ids=failed_ids || CAST(:failed AS jsonb), status=CASE WHEN processed+1>=total THEN 'COMPLETED' ELSE status END,updated_at=now() WHERE id=:id")
                .bind("id",work.id()).bind("saved",result.equals("saved")?1:0).bind("skipped",result.equals("skipped")?1:0).bind("failed",result.equals("failed")?"[\""+item+"\"]":"[]").fetch().rowsUpdated().then();
    }
}
