package com.trustworthyq.core.chat.repository;

import java.time.Instant;
import java.util.UUID;

import com.trustworthyq.core.chat.entity.ChatEntity;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface ChatRepository extends ReactiveCrudRepository<ChatEntity, UUID> {

    @Modifying
    @Query("UPDATE chats SET title = :title, updated_at = :now WHERE id = :id AND owner_id = :ownerId")
    Mono<Integer> rename(UUID id, UUID ownerId, String title, Instant now);

    @Modifying
    @Query("UPDATE chats SET request_id = :requestId WHERE id = :id AND owner_id = :ownerId AND (request_id IS NULL OR request_id = :requestId)")
    Mono<Integer> attachRun(UUID id, UUID ownerId, UUID requestId);

    @Query("SELECT c.*, r.implementation_id FROM chats c LEFT JOIN collection_runs r ON r.id = c.request_id AND r.owner_id = c.owner_id WHERE c.id = :id AND c.owner_id = :ownerId")
    Mono<ChatEntity> findByIdAndOwnerId(UUID id, UUID ownerId);

    @Query("SELECT * FROM chats WHERE id = :id AND owner_id = :ownerId FOR UPDATE")
    Mono<ChatEntity> lockByIdAndOwnerId(UUID id, UUID ownerId);

    @Query("""
            SELECT * FROM chats
            WHERE owner_id = :ownerId
              AND (updated_at, id) < (:cursorCreatedAt, :cursorId)
            ORDER BY updated_at DESC, id DESC
            LIMIT :limit
            """)
    Flux<ChatEntity> findPageAfterCursor(UUID ownerId, Instant cursorCreatedAt, UUID cursorId, int limit);

    @Query("""
            SELECT * FROM chats
            WHERE owner_id = :ownerId
            ORDER BY updated_at DESC, id DESC
            LIMIT :limit
            """)
    Flux<ChatEntity> findFirstPage(UUID ownerId, int limit);

    @Modifying
    @Query("UPDATE chats SET updated_at = :now WHERE id = :id")
    Mono<Integer> touch(UUID id, Instant now);
}