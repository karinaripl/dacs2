package com.trustworthyq.core.collection.documents;

import com.trustworthyq.core.source.dto.ImplResponse;
import com.trustworthyq.core.source.service.ImplService;
import io.r2dbc.spi.Row;
import io.r2dbc.spi.RowMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.r2dbc.core.RowsFetchSpec;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FilesystemArchiveTest {
    @TempDir Path root;
    private final UUID owner = UUID.randomUUID(), impl = UUID.randomUUID(), id = UUID.randomUUID();
    private final ImplService implementations = mock(ImplService.class);
    private final DatabaseClient database = mock(DatabaseClient.class);
    private final DatabaseClient.GenericExecuteSpec select = mock(DatabaseClient.GenericExecuteSpec.class, RETURNS_SELF);
    private final DatabaseClient.GenericExecuteSpec delete = mock(DatabaseClient.GenericExecuteSpec.class, RETURNS_DEEP_STUBS);
    @SuppressWarnings("unchecked")
    private final RowsFetchSpec<FilesystemArchive.Entry> rows = mock(RowsFetchSpec.class);
    private FilesystemArchive service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        var transaction = mock(TransactionalOperator.class);
        doAnswer(invocation -> invocation.getArgument(0)).when(transaction).transactional(any(Mono.class));
        when(implementations.findById(owner, impl)).thenReturn(Mono.just(ImplResponse.builder()
                .sourceId(UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a15"))
                .config("{\"directory\":\"documents\"}").build()));
        when(database.sql(startsWith("SELECT"))).thenReturn(select);
        when(select.map(org.mockito.ArgumentMatchers.<BiFunction<Row, RowMetadata, FilesystemArchive.Entry>>any())).thenReturn(rows);
        when(rows.one()).thenReturn(Mono.just(new FilesystemArchive.Entry(id, "file:///documents/source.txt", 4, Instant.now())));
        when(database.sql(startsWith("DELETE"))).thenReturn(delete);
        when(delete.bind("owner", owner).bind("impl", impl).bind("id", id).fetch().rowsUpdated()).thenReturn(Mono.just(1L));
        service = new FilesystemArchive(mock(DocumentIndex.class), database, implementations, transaction,
                JsonMapper.builder().build(), root.toString(), root.resolve("archive").toString());
    }

    @Test
    void deletesOnlyOwnedCopyAndKeepsOriginalAndOtherCopies() throws Exception {
        Files.createDirectories(root.resolve("archive"));
        Path original = Files.writeString(root.resolve("source.txt"), "original");
        Path copy = Files.writeString(root.resolve("archive/" + id + ".bin"), "copy");
        Path other = Files.writeString(root.resolve("archive/another.bin"), "other");

        service.delete(owner, impl, id).block();

        assertThat(copy).doesNotExist();
        assertThat(Files.readString(original)).isEqualTo("original");
        assertThat(Files.readString(other)).isEqualTo("other");
        verify(select).bind("owner", owner);
        verify(select).bind("impl", impl);
        verify(select).bind("id", id);
        verify(delete.bind("owner", owner).bind("impl", impl).bind("id", id).fetch()).rowsUpdated();
    }

    @Test
    void missingOrForeignRecordCannotDeletePhysicalCopy() throws Exception {
        Files.createDirectories(root.resolve("archive"));
        Path copy = Files.writeString(root.resolve("archive/" + id + ".bin"), "copy");
        when(rows.one()).thenReturn(Mono.empty());
        assertThatThrownBy(() -> service.delete(owner, impl, id).block()).isInstanceOf(ResponseStatusException.class).hasMessageContaining("404");
        assertThat(copy).exists();
        verify(database, never()).sql(startsWith("DELETE"));
    }

    @Test
    void retryAfterMissingFileStillRemovesRecord() {
        service.delete(owner, impl, id).block();
        verify(delete.bind("owner", owner).bind("impl", impl).bind("id", id).fetch()).rowsUpdated();
    }

    @Test
    void storageFailureDoesNotRemoveRecord() throws Exception {
        Path directory = Files.createDirectories(root.resolve("archive/" + id + ".bin"));
        Files.writeString(directory.resolve("not-a-copy"), "preserve");
        assertThatThrownBy(() -> service.delete(owner, impl, id).block()).isInstanceOf(ResponseStatusException.class).hasMessageContaining("503");
        assertThat(directory).exists();
        verify(database, never()).sql(startsWith("DELETE"));
    }
}
