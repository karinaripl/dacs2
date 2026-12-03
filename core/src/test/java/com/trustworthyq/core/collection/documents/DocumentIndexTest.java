package com.trustworthyq.core.collection.documents;

import com.trustworthyq.core.collection.documents.DocumentIndex.Document;
import com.trustworthyq.core.collection.documents.DocumentIndex.Evidence;
import com.trustworthyq.core.collection.documents.DocumentTemplates.Template;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentIndexTest {
    private static final Instant NOW = Instant.parse("2026-11-23T10:00:00Z");
    private static final String CONTRACT = "s3://docs/contracts/agreement.pdf";
    private static final String REPORT = "s3://docs/reports/report.md";
    private static final String README = "s3://docs/readme.txt";
    private static final UUID RUN = UUID.randomUUID();

    @Test
    void categoryTemplateMatchesEveryApplicableDocumentAndNeedsConfirmationForDates() {
        var category = DocumentCategory.CONTRACT;
        var term = category.ruleId("договор");
        var evidence = new Evidence(Set.of(), Set.of(term), Set.of(term), true, true, "etag");
        var first = new Document(CONTRACT, NOW, evidence, "first");
        var second = new Document(REPORT, NOW, evidence, "second");
        var ignored = new Document(README, NOW, null, "third");
        var rule = new Template(UUID.randomUUID(), "Договоры", "", "", "", 10, null, category);
        var potential = DocumentIndex.build(RUN, List.of(rule), List.of(first, second, ignored), NOW);
        assertThat(potential.ruleCounts().get(rule.id()).total()).isEqualTo(2);
        assertThat(potential.page("", "rule:" + rule.id(), 0, 10).items()).hasSize(2)
                .allSatisfy(item -> {
                    assertThat(item.classification().state()).isEqualTo(DocumentCategory.State.SUGGESTED);
                    assertThat(item.templates().getFirst().categoryPending()).isTrue();
                    assertThat(item.templates().getFirst().retainUntil()).isNull();
                    assertThat(item.deleteBlocked()).isTrue();
                });
        var confirmed = DocumentIndex.build(RUN, List.of(rule), List.of(first, second), NOW, Map.of(),
                Map.of(new DocumentIndex.CategoryKey(DocumentIndex.pathKey(CONTRACT), "first"), category));
        var item = confirmed.page(CONTRACT, "document", 0, 1).items().getFirst();
        assertThat(item.classification().state()).isEqualTo(DocumentCategory.State.CONFIRMED);
        assertThat(item.templates()).singleElement().satisfies(match -> {
            assertThat(match.policy()).isNull();
            assertThat(match.retainUntil()).isEqualTo(NOW.plusSeconds(864_000));
        });
        assertThat(confirmed.constraintFacts(REPORT).orElseThrow().templates().getFirst().categoryPending()).isTrue();
    }

    @Test
    void passportFilenameDoesNotAssignNormativeRetentionOrPermitDeletion() {
        String path = "s3://docs/паспорт.pdf";
        var file = new Document(path, NOW, new Evidence(Set.of(), Set.of(), Set.of(), true, true, "etag"), "hash");
        var index = DocumentIndex.build(RUN, List.of(), List.of(file), NOW);
        assertThat(index.constraintFacts(path).orElseThrow().templates()).isEmpty();
        assertThatThrownBy(() -> index.deletionPaths(path, "etag", false)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void combinesMetadataAndContentSuggestionsAndConfirmsEachBusinessYearSeparately() {
        var primary = RetentionCatalog.POLICIES.get(0);
        var accounting = RetentionCatalog.POLICIES.get(1);
        String path = "s3://docs/акт_выполненных_работ.pdf";
        var evidence = new Evidence(Set.of(), Set.of(accounting.id()), Set.of(accounting.id()), true, true, "etag");
        var file = new Document(path, NOW, evidence, "hash");
        var suggested = DocumentIndex.build(RUN, List.of(), List.of(file), NOW);
        assertThat(suggested.constraintFacts(path).orElseThrow().templates())
                .extracting(DocumentIndex.Match::policyState)
                .containsExactly(DocumentIndex.PolicyState.SUGGESTED, DocumentIndex.PolicyState.SUGGESTED);
        assertThat(suggested.constraintFacts(path).orElseThrow().protectedBeyondSuggestions()).isFalse();
        assertThatThrownBy(() -> suggested.deletionPaths(path, "etag", false)).isInstanceOf(ResponseStatusException.class);

        var firstKey = new DocumentIndex.ConfirmationKey(DocumentIndex.pathKey(path), "hash", primary.id());
        var secondKey = new DocumentIndex.ConfirmationKey(DocumentIndex.pathKey(path), "hash", accounting.id());
        var missingYear = DocumentIndex.build(RUN, List.of(), List.of(file), NOW,
                Map.of(secondKey, new DocumentIndex.Confirmation(secondKey, null)));
        assertThat(missingYear.constraintFacts(path).orElseThrow().protectedBeyondSuggestions()).isTrue();
        assertThatThrownBy(() -> missingYear.requireArchivable(path, "etag")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> missingYear.deletionPaths(path, "etag", false)).isInstanceOf(ResponseStatusException.class);

        var confirmed = DocumentIndex.build(RUN, List.of(), List.of(file), NOW, Map.of(
                firstKey, new DocumentIndex.Confirmation(firstKey, 2024),
                secondKey, new DocumentIndex.Confirmation(secondKey, null)));
        var rules = confirmed.constraintFacts(path).orElseThrow().templates();
        assertThat(rules.getFirst().policyState()).isEqualTo(DocumentIndex.PolicyState.ACTIVE);
        assertThat(rules.getFirst().retainUntil()).isEqualTo(Instant.parse("2030-01-01T00:00:00Z"));
        assertThat(rules.getFirst().calculation()).isEqualTo(
                new DocumentIndex.RetentionCalculation(2024, "USER_CONFIRMED", "2025-01-01", "2030-01-01", 5));
        var byCategoryAndYear = confirmed.retentionResearch(null, "Почему акт необходимо хранить до 2030 года?",
                null, true, false, false, false);
        assertThat(byCategoryAndYear.selectedPath()).isEqualTo(path);
        assertThat(byCategoryAndYear.ambiguous()).isFalse();
        String otherPath = "s3://docs/acceptance.pdf";
        var other = new Document(otherPath, NOW,
                new Evidence(Set.of(), Set.of(primary.id()), Set.of(primary.id()), true, true, "etag2"), "other");
        var otherKey = new DocumentIndex.ConfirmationKey(DocumentIndex.pathKey(otherPath), "other", primary.id());
        var twoActs = DocumentIndex.build(RUN, List.of(), List.of(file, other), NOW, Map.of(
                firstKey, new DocumentIndex.Confirmation(firstKey, 2024),
                otherKey, new DocumentIndex.Confirmation(otherKey, 2024)));
        assertThat(twoActs.retentionResearch(null, "Почему акт необходимо хранить до 2030 года?",
                null, true, false, false, false).selectedPath()).isEqualTo(path);
        assertThat(rules.getLast().policyState()).isEqualTo(DocumentIndex.PolicyState.EVENT_YEAR_REQUIRED);
        assertThat(rules.getLast().retainUntil()).isNull();
        assertThat(rules.getLast().calculation()).isNull();
        assertThat(confirmed.constraintFacts(path).orElseThrow().protectedBeyondSuggestions()).isTrue();
        assertThatThrownBy(() -> confirmed.deletionPaths(path, "etag", false)).isInstanceOf(ResponseStatusException.class);

        var expired = DocumentIndex.build(RUN, List.of(), List.of(file), NOW, Map.of(
                firstKey, new DocumentIndex.Confirmation(firstKey, 2020),
                secondKey, new DocumentIndex.Confirmation(secondKey, 2019)));
        assertThat(expired.constraintFacts(path).orElseThrow().templates())
                .allSatisfy(rule -> {
                    assertThat(rule.policyState()).isEqualTo(DocumentIndex.PolicyState.MINIMUM_EXPIRED);
                    assertThat(rule.active()).isFalse();
                });
        assertThatThrownBy(() -> expired.deletionPaths(path, "etag", false)).isInstanceOf(ResponseStatusException.class);
        assertThat(expired.constraintFacts(path).orElseThrow().protectedBeyondSuggestions()).isTrue();

        var changed = new Document(path, NOW, evidence, "new-hash");
        assertThat(DocumentIndex.build(RUN, List.of(), List.of(changed), NOW, Map.of(
                firstKey, new DocumentIndex.Confirmation(firstKey, 2024))).constraintFacts(path).orElseThrow().templates())
                .allSatisfy(rule -> assertThat(rule.policyState()).isEqualTo(DocumentIndex.PolicyState.SUGGESTED));
    }

    @Test
    void selectedDocumentUsesExactPathAndDoesNotChooseAnotherFile() {
        var index = DocumentIndex.build(RUN, List.of(), files(), NOW);
        assertThat(index.page(REPORT, "document", 0, 1).items())
                .extracting(DocumentIndex.Item::path).containsExactly(REPORT);
        assertThat(index.page("report", "document", 0, 1).items()).isEmpty();
        assertThat(index.page("", "document", 0, 1).items()).isEmpty();
    }

    @Test
    void retentionPropagatesTransitivelyAndBlocksArchiveOfMatchedDocument() {
        var rule = new Template(UUID.randomUUID(), "Договор", "/contracts/", ".pdf", "", 365);
        var index = DocumentIndex.build(RUN, List.of(rule), files(), NOW);

        assertThat(index.blocked()).containsExactlyInAnyOrder(CONTRACT, REPORT, README);
        assertThatThrownBy(() -> index.requireArchivable(CONTRACT, "etag")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> index.deletionPaths(README, "etag", false)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void cascadeIncludesIncomingReferencesAndRequiresExplicitMode() {
        var expired = new Template(UUID.randomUUID(), "Рабочие файлы", "s3://docs/", "", "", 1);
        var index = DocumentIndex.build(RUN, List.of(expired), files(), NOW.plusSeconds(172800));

        assertThat(index.deletionPaths(CONTRACT, "etag", false)).containsExactly(CONTRACT);
        assertThat(index.deletionPaths(CONTRACT, "etag", true)).containsExactlyInAnyOrder(CONTRACT, REPORT, README);
        assertThatThrownBy(() -> index.deletionPaths(CONTRACT, "changed", true)).isInstanceOf(ResponseStatusException.class);

        var contractOnly = new Template(UUID.randomUUID(), "Договор", "/contracts/", "", "", 1);
        var incompleteRetention = DocumentIndex.build(RUN, List.of(contractOnly), files(), NOW.plusSeconds(172800));
        assertThat(incompleteRetention.deletionPaths(CONTRACT, "etag", false)).containsExactly(CONTRACT);
        assertThatThrownBy(() -> incompleteRetention.deletionPaths(CONTRACT, "etag", true))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void newContentRuleRequiresFreshEvidenceBeforeArchive() {
        var rule = new Template(UUID.randomUUID(), "Договор", "/contracts/", ".pdf", "signed", 365);
        var index = DocumentIndex.build(RUN, List.of(rule), files(), NOW);

        assertThat(index.nodes().get(CONTRACT).pending()).isTrue();
        assertThatThrownBy(() -> index.requireArchivable(CONTRACT, "etag")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void unsupportedContentEvidenceKeepsRetentionPendingAndGraphIncomplete() {
        String legacyWorkbook = "s3://docs/contracts/legacy.xls";
        var rule = new Template(UUID.randomUUID(), "Удержание", "/contracts/", ".xls", "secret marker", 365);
        var unsupported = new Evidence(Set.of(), Set.of(), Set.of(), false, false, "etag");
        var index = DocumentIndex.build(RUN, List.of(rule),
                List.of(new Document(legacyWorkbook, NOW.minusSeconds(60), unsupported, "hash")), NOW);

        assertThat(index.complete()).isFalse();
        assertThat(index.nodes().get(legacyWorkbook).pending()).isTrue();
        assertThat(index.blocked()).contains(legacyWorkbook);
        assertThatThrownBy(() -> index.requireArchivable(legacyWorkbook, "etag"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void calendarYearsAccountForLeapDay() {
        var rule = new Template(UUID.randomUUID(), "Договор", "/contracts/", "", "", null, 1);
        var modified = Instant.parse("2024-02-29T12:00:00Z");
        var index = DocumentIndex.build(RUN, List.of(rule),
                List.of(new Document(CONTRACT, modified, null, null)), Instant.parse("2025-02-28T11:00:00Z"));

        assertThat(index.nodes().get(CONTRACT).matches()).singleElement().satisfies(match -> {
            assertThat(match.retainUntil()).isEqualTo(Instant.parse("2025-02-28T12:00:00Z"));
            assertThat(match.active()).isTrue();
        });
    }

    @Test
    void findsSharedIdentifiersAndFragmentsWithoutExtendingDeletionRules() {
        var protectedTemplate = new Template(UUID.randomUUID(), "Договор", "/contracts/", "", "", 365);
        var index = DocumentIndex.build(RUN, List.of(protectedTemplate), List.of(
                relatedFile(CONTRACT, "abc", "1", "2", "3", "4", "id:project"),
                relatedFile(REPORT, "different", "1", "2", "3", "4"),
                relatedFile(README, "another", "id:project"),
                relatedFile("s3://docs/copy.txt", "abc")
        ), NOW);

        var result = index.page(CONTRACT, "graph", 0, 5).items().getFirst();
        assertThat(result.related()).extracting(DocumentIndex.Related::kind)
                .containsExactly("IDENTICAL_CONTENT", "SHARED_IDENTIFIERS", "SHARED_FRAGMENTS");
        assertThat(result.related().getFirst()).satisfies(duplicate -> {
            assertThat(duplicate.basis()).isEqualTo("Совпадает SHA-256");
            assertThat(duplicate.algorithm()).isEqualTo("SHA-256");
            assertThat(duplicate.similarityPercent()).isNull();
            assertThat(duplicate.preferredPath()).isEqualTo(CONTRACT);
            assertThat(duplicate.groupSize()).isEqualTo(2);
        });
        assertThat(index.blocked()).containsExactly(CONTRACT);
        assertThat(index.nodes().get(REPORT).links()).isEmpty();
        assertThatThrownBy(() -> index.deletionPaths(REPORT, "etag", true)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void unrelatedNamesExtensionsAndSimhashesDoNotCreateEdges() {
        var first = new Document(CONTRACT, NOW, new Evidence(Set.of(), Set.of(), Set.of(), true, true, "a"),
                "sha-a", facts("0123456789abcdef"), null, null);
        var second = new Document("s3://docs/copy/agreement.pdf", NOW, new Evidence(Set.of(), Set.of(), Set.of(), true, true, "b"),
                "sha-b", facts("0123456789abcdef"), null, null);
        var index = DocumentIndex.build(RUN, List.of(), List.of(first, second), NOW);

        assertThat(index.page(CONTRACT, "graph", 0, 5).items().getFirst().related()).isEmpty();
        assertThat(index.page(CONTRACT, "graph", 0, 5).items().getFirst().references()).isEmpty();
    }

    @Test
    void missingHashesAndEmptyInputProduceNoInventedDuplicateRelations() {
        var missingHash = new Document(CONTRACT, NOW, new Evidence(Set.of(), Set.of(), Set.of(), true, true, "a"), null);
        var anotherMissingHash = new Document(REPORT, NOW, new Evidence(Set.of(), Set.of(), Set.of(), true, true, "b"), null);
        var index = DocumentIndex.build(RUN, List.of(), List.of(missingHash, anotherMissingHash), NOW);

        assertThat(index.page(CONTRACT, "graph", 0, 5).items().getFirst().related()).isEmpty();
        var empty = DocumentIndex.build(UUID.randomUUID(), List.of(), List.of(), NOW);
        assertThat(empty.page("", "graph", 0, 5).items()).isEmpty();
        assertThat(empty.complete()).isTrue();
    }

    @Test
    void referenceEdgesExposeDirectionAndTheActualExtractedEvidence() {
        var source = new Document(REPORT, NOW, new Evidence(Set.of("../contracts/agreement.pdf"), Set.of(), Set.of(),
                true, true, "report-etag", Set.of(), Set.of("../contracts/agreement.pdf")), "report-hash");
        var target = new Document(CONTRACT, NOW, new Evidence(Set.of(), Set.of(), Set.of(), true, true, "contract-etag"), "contract-hash");
        var index = DocumentIndex.build(RUN, List.of(), List.of(source, target), NOW);

        var edge = index.page(CONTRACT, "graph", 0, 5).items().getFirst().referenceEdges().getFirst();
        assertThat(edge.fromPath()).isEqualTo(REPORT);
        assertThat(edge.toPath()).isEqualTo(CONTRACT);
        assertThat(edge.direction()).isEqualTo("INCOMING");
        assertThat(edge.algorithm()).isEqualTo("DOCUMENT_REFERENCE_EXTRACTION_V1");
        assertThat(edge.evidence()).containsExactly(new DocumentIndex.ReferenceProof("../contracts/agreement.pdf", "DOCUMENT_LINK"));
    }

    @Test
    void dependencyResearchKeepsDirectHopsSeparateFromTransitivePathsAndDetectsCycles() {
        String a = "s3://docs/a.md";
        String b = "s3://docs/b.md";
        String c = "s3://docs/c.md";
        var fileA = referenceFile(a, "./b.md");
        var fileB = referenceFile(b, "./c.md");
        var fileC = referenceFile(c, "./a.md");
        var index = DocumentIndex.build(RUN, List.of(), List.of(fileA, fileB, fileC), NOW);

        var outgoing = index.dependencyResearch(a, "OUTGOING", 5, 10).orElseThrow();

        assertThat(outgoing.paths()).extracting(DocumentIndex.DependencyPath::targetPath)
                .containsExactly(b, c, a);
        assertThat(outgoing.paths()).extracting(DocumentIndex.DependencyPath::depth).containsExactly(1, 2, 3);
        assertThat(outgoing.paths().get(0).edges()).hasSize(1);
        assertThat(outgoing.paths().get(1).edges()).hasSize(2);
        assertThat(outgoing.paths().get(2).cycle()).isTrue();
        assertThat(outgoing.cyclesDetected()).isTrue();
        assertThat(outgoing.complete()).isTrue();
        assertThat(outgoing.paths().get(0).edges().getFirst()).satisfies(edge -> {
            assertThat(edge.traversalFrom()).isEqualTo(a);
            assertThat(edge.traversalTo()).isEqualTo(b);
            assertThat(edge.referenceFromPath()).isEqualTo(a);
            assertThat(edge.referenceToPath()).isEqualTo(b);
            assertThat(edge.direction()).isEqualTo("OUTGOING");
        });

        var incoming = index.dependencyResearch(c, "INCOMING", 5, 10).orElseThrow();
        assertThat(incoming.paths()).extracting(DocumentIndex.DependencyPath::targetPath).containsExactly(b, a, c);
        assertThat(incoming.paths().getFirst().edges().getFirst().direction()).isEqualTo("INCOMING");
        assertThat(incoming.paths().getFirst().edges().getFirst().referenceFromPath()).isEqualTo(b);
        assertThat(incoming.paths().getFirst().edges().getFirst().referenceToPath()).isEqualTo(c);
    }

    @Test
    void dependencyResearchMarksDepthAndNodeTruncationAndExcludesUnprovenMentions() {
        String a = "s3://docs/a.md";
        var index = DocumentIndex.build(RUN, List.of(), List.of(
                referenceFile(a, "./b.md"),
                referenceFile("s3://docs/b.md", "./c.md"),
                referenceFile("s3://docs/c.md", "./d.md"),
                new Document("s3://docs/d.md", NOW,
                        new Evidence(Set.of("./ghost.md"), Set.of(), Set.of(), true, true, "d", Set.of(), null), "d-hash")
        ), NOW);

        var depthBounded = index.dependencyResearch(a, "OUTGOING", 1, 50).orElseThrow();
        var nodeBounded = index.dependencyResearch(a, "OUTGOING", 5, 2).orElseThrow();

        assertThat(depthBounded.paths()).hasSize(1);
        assertThat(depthBounded.complete()).isFalse();
        assertThat(depthBounded.limitations()).contains("TRAVERSAL_LIMIT_REACHED");
        assertThat(nodeBounded.visitedNodes()).isEqualTo(2);
        assertThat(nodeBounded.complete()).isFalse();
        assertThat(nodeBounded.paths()).noneMatch(path -> path.targetPath().endsWith("ghost.md"));
    }

    @Test
    void compareSeparatesExactBinaryIdentityFromFingerprintSimilarityAndReferenceEvidence() {
        String firstPath = "s3://docs/first.md";
        String secondPath = "s3://docs/second.md";
        var first = new Document(firstPath, NOW, new Evidence(Set.of("./second.md"), Set.of(), Set.of(),
                true, true, "first", Set.of("a", "b", "c"), Set.of("./second.md")), "hash-a");
        var second = new Document(secondPath, NOW, new Evidence(Set.of(), Set.of(), Set.of(),
                true, true, "second", Set.of("b", "c", "d"), Set.of()), "hash-b");
        var index = DocumentIndex.build(RUN, List.of(), List.of(first, second), NOW);

        var comparison = index.compare(firstPath, secondPath).orElseThrow();

        assertThat(comparison.exactBinaryDuplicate()).isFalse();
        assertThat(comparison.binaryHashAlgorithm()).isEqualTo("SHA-256");
        assertThat(comparison.sharedTextFingerprints()).isEqualTo(2);
        assertThat(comparison.fingerprintJaccard()).isEqualTo(0.5);
        assertThat(comparison.textComparisonMethod()).isEqualTo("JACCARD_TEXT_FINGERPRINTS_V1");
        assertThat(comparison.directReferenceEvidence()).containsExactly(
                new DocumentIndex.ReferenceProof("./second.md", "DOCUMENT_LINK"));
        assertThat(comparison.limitations()).isEmpty();
    }

    private static Document referenceFile(String path, String explicitLink) {
        return new Document(path, NOW, new Evidence(Set.of(explicitLink), Set.of(), Set.of(), true, true,
                path, Set.of(), Set.of(explicitLink)), path + "-hash");
    }

    @Test
    void fullGraphContainsAllNodesAndDeduplicatedTypedEdges() {
        String target = "s3://docs/reports/target.txt";
        String copy = "s3://docs/reports/target-copy.txt";
        String shared = "s3://docs/reports/shared.txt";
        String idFirst = "s3://docs/id-first.txt";
        String idSecond = "s3://docs/id-second.txt";
        Set<String> words = Set.of("word:one", "word:two", "word:three", "word:four");
        var source = new Document(REPORT, NOW,
                new Evidence(Set.of("./target.txt"), Set.of(), Set.of(), true, true, "source",
                        Set.of(), Set.of("./target.txt")), "source-hash");
        var targetFile = new Document(target, NOW, new Evidence(Set.of(), Set.of(), Set.of(),
                true, true, "target", words, Set.of()), "duplicate-hash");
        var copyFile = new Document(copy, NOW, new Evidence(Set.of(), Set.of(), Set.of(),
                true, true, "copy", words, Set.of()), "duplicate-hash");
        var sharedFile = new Document(shared, NOW, new Evidence(Set.of(), Set.of(), Set.of(),
                true, true, "shared", words, Set.of()), "shared-hash");
        var firstIdentifier = new Document(idFirst, NOW, new Evidence(Set.of(), Set.of(), Set.of(),
                true, true, "id-first", Set.of("id:project"), Set.of()), "id-first-hash");
        var secondIdentifier = new Document(idSecond, NOW, new Evidence(Set.of(), Set.of(), Set.of(),
                true, true, "id-second", Set.of("id:project"), Set.of()), "id-second-hash");
        var index = DocumentIndex.build(RUN, List.of(),
                List.of(source, targetFile, copyFile, sharedFile, firstIdentifier, secondIdentifier), NOW);

        var graph = index.graph();
        assertThat(graph.items()).hasSize(6);
        assertThat(graph.complete()).isTrue();
        assertThat(graph.edges()).filteredOn(edge -> "DOCUMENT_REFERENCE".equals(edge.kind()))
                .singleElement().satisfies(edge -> {
                    assertThat(edge.fromPath()).isEqualTo(REPORT);
                    assertThat(edge.toPath()).isEqualTo(target);
                    assertThat(edge.directed()).isTrue();
                    assertThat(edge.evidence()).containsExactly(new DocumentIndex.ReferenceProof("./target.txt", "DOCUMENT_LINK"));
                });
        assertThat(graph.edges()).filteredOn(edge -> "IDENTICAL_CONTENT".equals(edge.kind()))
                .singleElement().satisfies(edge -> {
                    assertThat(edge.directed()).isFalse();
                    assertThat(Set.of(edge.fromPath(), edge.toPath())).containsExactlyInAnyOrder(target, copy);
                });
        assertThat(graph.edges()).filteredOn(edge -> "SHARED_FRAGMENTS".equals(edge.kind()))
                .extracting(edge -> Set.of(edge.fromPath(), edge.toPath()))
                .contains(Set.of(target, shared), Set.of(copy, shared));
        assertThat(graph.edges()).filteredOn(edge -> "SHARED_IDENTIFIERS".equals(edge.kind()))
                .singleElement().satisfies(edge -> {
                    assertThat(edge.directed()).isFalse();
                    assertThat(Set.of(edge.fromPath(), edge.toPath())).containsExactlyInAnyOrder(idFirst, idSecond);
                });
        assertThat(graph.edges()).extracting(edge -> edge.kind() + "\u0000" + edge.fromPath() + "\u0000" + edge.toPath())
                .doesNotHaveDuplicates();
    }

    @Test
    void graphIncludesSharedFingerprintsBeyondTheInteractiveResultPostingsLimit() {
        Set<String> words = Set.of("word:one", "word:two", "word:three", "word:four");
        var files = java.util.stream.IntStream.range(0, 40).mapToObj(index -> new Document(
                "s3://docs/shared-" + index + ".txt", NOW,
                new Evidence(Set.of(), Set.of(), Set.of(), true, true, "shared-" + index,
                        words, Set.of()), "hash-" + index)).toList();

        var graph = DocumentIndex.build(RUN, List.of(), files, NOW).graph();

        assertThat(graph.items()).hasSize(40);
        assertThat(graph.complete()).isTrue();
        assertThat(graph.edges()).hasSize(40 * 39 / 2);
        assertThat(graph.edges()).allMatch(edge -> "SHARED_FRAGMENTS".equals(edge.kind()) && !edge.directed());
    }

    @Test
    void legacyReferenceWithoutExplicitLinkEvidenceIsNotShownAsDirectedGraphEdge() {
        var legacy = new Document(REPORT, NOW, new Evidence(Set.of("../contracts/agreement.pdf"), Set.of(), Set.of(),
                true, true, "legacy", Set.of(), null), "report-hash");
        var target = new Document(CONTRACT, NOW, new Evidence(Set.of(), Set.of(), Set.of(),
                true, true, "target", Set.of(), Set.of()), "target-hash");

        var graph = DocumentIndex.build(RUN, List.of(), List.of(legacy, target), NOW).graph();

        assertThat(graph.complete()).isFalse();
        assertThat(graph.edges()).noneMatch(edge -> "DOCUMENT_REFERENCE".equals(edge.kind()));
    }

    @Test
    void bareFilenameMentionDoesNotBecomeADirectedDependency() {
        var source = new Document(REPORT, NOW, new Evidence(Set.of("../contracts/agreement.pdf"), Set.of(), Set.of(),
                true, true, "report-etag", Set.of(), Set.of()), "report-hash");
        var target = new Document(CONTRACT, NOW,
                new Evidence(Set.of(), Set.of(), Set.of(), true, true, "contract-etag"), "contract-hash");
        var index = DocumentIndex.build(RUN, List.of(), List.of(source, target), NOW);

        assertThat(index.nodes().get(REPORT).links()).isEmpty();
        assertThat(index.incoming()).doesNotContainKey(CONTRACT);
        assertThat(index.complete()).isTrue();
    }

    @Test
    void relatedResultsArePagedAndTheTypeFilterIsAppliedBeforePaging() {
        var files = new java.util.ArrayList<Document>();
        files.add(relatedFile(CONTRACT, "same"));
        for (int index = 0; index < 13; index++) {
            files.add(relatedFile("s3://docs/copy-" + index + ".txt", "same"));
        }
        var index = DocumentIndex.build(RUN, List.of(), files, NOW);

        var first = index.page(CONTRACT, "graph", 0, 5, 0, "IDENTICAL_CONTENT").items().getFirst();
        var second = index.page(CONTRACT, "graph", 0, 5, 12, "IDENTICAL_CONTENT").items().getFirst();
        assertThat(first.relatedTotal()).isEqualTo(13);
        assertThat(first.related()).hasSize(12);
        assertThat(first.relatedNextOffset()).isEqualTo(12L);
        assertThat(second.related()).hasSize(1);
        assertThat(second.related().getFirst().path()).isNotIn(first.related().stream().map(DocumentIndex.Related::path).toList());
        assertThat(index.page(CONTRACT, "graph", 0, 5, 0, "SHARED_FRAGMENTS").items().getFirst().related()).isEmpty();
    }

    @Test
    void unsupportedOrMissingEvidenceMakesGraphCompletenessExplicit() {
        var unsupported = new Document(CONTRACT, NOW, new Evidence(Set.of(), Set.of(), Set.of(), false, false, "etag"), "hash");
        var index = DocumentIndex.build(RUN, List.of(), List.of(unsupported), NOW);

        assertThat(index.complete()).isFalse();
        assertThatThrownBy(() -> index.deletionPaths(CONTRACT, "etag", true)).isInstanceOf(ResponseStatusException.class);
    }

    private Document relatedFile(String path, String sha256, String... hashes) {
        return new Document(path, NOW.minusSeconds(60),
                new Evidence(Set.of(), Set.of(), Set.of(), true, true, "etag", Set.of(hashes)), sha256,
                null, null, "abc".equals(sha256) ? CONTRACT : null);
    }

    private Document relatedFile(String path, String sha256) {
        return relatedFile(path, sha256, new String[0]);
    }

    private DocumentIndex.FileFacts facts(String simhash) {
        return new DocumentIndex.FileFacts("pdf", 100L, NOW, NOW, NOW, null, null, null, null, simhash);
    }

    private List<Document> files() {
        return List.of(file(CONTRACT), file(REPORT, "../contracts/agreement.pdf"), file(README, "report.md"));
    }

    private Document file(String path, String... links) {
        return new Document(path, NOW.minusSeconds(60),
                new Evidence(Set.of(links), Set.of(), Set.of(), true, true, "etag", Set.of(), Set.of(links)), "hash");
    }
}
