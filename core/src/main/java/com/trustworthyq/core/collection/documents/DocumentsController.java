package com.trustworthyq.core.collection.documents;

import com.trustworthyq.core.collection.documents.DocumentTemplates.Template;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.core.io.Resource;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.Set;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/documents")
@RequiredArgsConstructor
public class DocumentsController {
    private final DocumentTemplates templates;
    private final DocumentIndex documents;
    private final RetentionBatch retentionBatch;
    private final FilesystemArchive filesystemArchive;
    private final org.springframework.r2dbc.core.DatabaseClient database;
    private final tools.jackson.databind.json.JsonMapper json;
    private final com.trustworthyq.core.collection.recommendations.RecommendationDecisionService recommendationDecisions;

    @GetMapping("/{impl}/info")
    public Mono<java.util.Map<String,Object>> info(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID impl,@RequestParam String path,@RequestParam(required=false) UUID run) {
        return documents.load(owner(jwt),impl,run,true).flatMap(index -> {
            var page = index.page(path,"document",0,1);
            if (page.items().isEmpty()) return Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND,"Документ не найден в доступном сборе."));
            return database.sql("SELECT o.metadata::text AS metadata,r.created_at FROM visible_collection_objects o JOIN collection_runs r ON r.id=o.request_id WHERE o.owner_id=:owner AND o.request_id=:run AND o.metadata->>'path'=:path LIMIT 1")
                .bind("owner",owner(jwt)).bind("run",index.runId()).bind("path",path).map((row,ignored)->java.util.Map.<String,Object>of("runId",index.runId(),"scannedAt",row.get("created_at",java.time.OffsetDateTime.class),"metadata",json.readTree(row.get("metadata",String.class)),"document",page.items().getFirst(),"graphComplete",page.complete())).one()
                .zipWith(recommendationDecisions.forDocument(owner(jwt),index.runId(),path)).map(result -> { var response = new java.util.HashMap<String,Object>(result.getT1()); response.put("recommendations",result.getT2()); return java.util.Map.copyOf(response); });
        });
    }


    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ProblemDetail> error(ResponseStatusException error) {
        return ResponseEntity.of(error.getBody()).build();
    }

    @org.springframework.beans.factory.annotation.Value("${app.filesystem.source-root:}")
    private String filesystemRoot;

    @GetMapping("/directories")
    public Mono<java.util.List<String>> directories(@AuthenticationPrincipal Jwt jwt) {
        return Mono.fromCallable(() -> {
            if (filesystemRoot.isBlank()) return java.util.List.<String>of();
            var root = java.nio.file.Path.of(filesystemRoot).toRealPath();
            try (var paths = java.nio.file.Files.walk(root, 2)) {
                return paths.filter(path -> !path.equals(root))
                        .filter(path -> java.nio.file.Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                        .map(path -> root.relativize(path).toString().replace('\\', '/'))
                        .sorted().limit(200).toList();
            }
        }).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

    @GetMapping("/templates")
    public Flux<Template> templates(@AuthenticationPrincipal Jwt jwt) {
        return templates.list(owner(jwt));
    }

    @GetMapping("/retention-catalog")
    public java.util.List<RetentionCatalog.Policy> retentionCatalog() {
        return RetentionCatalog.POLICIES;
    }

    @PutMapping("/{impl}/retention-confirmation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> confirmRetention(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                       @RequestBody RetentionConfirmation value) {
        return documents.confirmPolicy(owner(jwt), impl, value.runId(), value.path(), value.policyId(), value.eventYear());
    }

    public record RetentionConfirmation(UUID runId, String path, UUID policyId, Integer eventYear) {}

    @PostMapping("/{impl}/retention-batch/preview")
    public Mono<RetentionBatch.Preview> previewRetentionBatch(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                                              @RequestBody RetentionBatch.Request value) {
        return retentionBatch.preview(owner(jwt), impl, value);
    }

    @PostMapping("/{impl}/retention-batch/confirm")
    public Mono<java.util.Map<String, Long>> confirmRetentionBatch(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                                                  @RequestBody RetentionBatch.Request value) {
        return retentionBatch.confirm(owner(jwt), impl, value).map(updated -> java.util.Map.of("updated", updated));
    }

    @PutMapping("/{impl}/category")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> confirmCategory(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                     @RequestBody CategoryConfirmation value) {
        return documents.confirmCategory(owner(jwt), impl, value.runId(), value.path(), value.category());
    }

    public record CategoryConfirmation(UUID runId, String path, DocumentCategory category) {}

    @GetMapping("/{impl}/rule-counts")
    public Mono<java.util.Map<UUID, DocumentIndex.RuleCounts>> ruleCounts(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID impl, @RequestParam(required = false) UUID run) {
        return documents.load(owner(jwt), impl, run).map(DocumentIndex.Index::ruleCounts);
    }

    @PostMapping("/templates")
    public Mono<Template> create(@AuthenticationPrincipal Jwt jwt, @RequestBody Template value) {
        return templates.save(owner(jwt), null, value);
    }

    @PutMapping("/templates/{id}")
    public Mono<Template> update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Template value) {
        return templates.save(owner(jwt), id, value);
    }

    @DeleteMapping("/templates/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return templates.delete(owner(jwt), id);
    }

    @GetMapping("/{impl}")
    public Mono<DocumentIndex.Page> documents(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                              @RequestParam(required = false) UUID run,
                                              @RequestParam(defaultValue = "") String search,
                                              @RequestParam(defaultValue = "all") String mode,
                                              @RequestParam(defaultValue = "0") long offset,
                                              @RequestParam(defaultValue = "0") long relatedOffset,
                                              @RequestParam(defaultValue = "ALL") String relationType,
                                              @RequestParam(defaultValue = "25") int limit) {
        if (!Set.of("ALL", "DOCUMENT_REFERENCE", "IDENTICAL_CONTENT", "SHARED_IDENTIFIERS", "SHARED_FRAGMENTS")
                .contains(relationType)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown graph relation type");
        }
        boolean graph = "graph".equals(mode) || "linked".equals(mode) || "document".equals(mode);
        return documents.load(owner(jwt), impl, run, graph)
                .map(index -> index.page(search, mode, offset, limit, relatedOffset, relationType));
    }

    @GetMapping("/{impl}/graph")
    public Mono<DocumentIndex.Graph> graph(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                           @RequestParam(required = false) UUID run) {
        return documents.load(owner(jwt), impl, run, true).map(DocumentIndex.Index::graph);
    }

    @GetMapping("/{impl}/archive")
    public Mono<FilesystemArchive.Page> archive(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                                 @RequestParam(defaultValue = "0") long offset,
                                                 @RequestParam(defaultValue = "25") int limit) {
        return filesystemArchive.page(owner(jwt), impl, offset, limit);
    }

    @PostMapping("/{impl}/archive")
    public Mono<FilesystemArchive.Entry> archive(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                                 @RequestBody ArchiveRequest request) {
        return filesystemArchive.create(owner(jwt), impl, request.path());
    }

    @GetMapping("/{impl}/archive/{id}/download")
    public Mono<ResponseEntity<Resource>> download(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                                    @PathVariable UUID id) {
        return filesystemArchive.download(owner(jwt), impl, id).map(download -> {
            String path = download.entry().path();
            String name = path.substring(path.lastIndexOf('/') + 1);
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(name, StandardCharsets.UTF_8).build().toString())
                    .body(download.resource());
        });
    }

    @DeleteMapping("/{impl}/archive/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> deleteArchive(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID impl,
                                    @PathVariable UUID id) {
        return filesystemArchive.delete(owner(jwt), impl, id);
    }

    public record ArchiveRequest(String path) {}

    private static UUID owner(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
