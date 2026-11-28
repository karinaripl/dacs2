package com.trustworthyq.core.chat.service;

import com.trustworthyq.core.ai.service.impl.OllamaChatServiceImpl;
import com.trustworthyq.core.chat.config.PaginationProperties;
import com.trustworthyq.core.chat.entity.ChatEntity;
import com.trustworthyq.core.chat.entity.MessageEntity;
import com.trustworthyq.core.chat.dto.MessageResponse;
import com.trustworthyq.core.chat.repository.ChatRepository;
import com.trustworthyq.core.chat.repository.MessageRepository;
import com.trustworthyq.core.chat.service.impl.DefaultMessageService;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChatEditingTest {
    private final UUID owner = UUID.randomUUID(), chatId = UUID.randomUUID(), runId = UUID.randomUUID();
    private final ChatRepository chats = mock(ChatRepository.class);
    private final MessageRepository messages = mock(MessageRepository.class);
    private final OllamaChatServiceImpl agent = mock(OllamaChatServiceImpl.class);
    private final TransactionalOperator transaction = mock(TransactionalOperator.class);
    private final com.trustworthyq.core.collection.service.CollectionService collections = mock(com.trustworthyq.core.collection.service.CollectionService.class);
    private final DefaultMessageService service = new DefaultMessageService(chats, messages,
            new PaginationProperties(20, 40), agent, transaction, collections);

    private MessageEntity prepare() {
        when(collections.completed(owner, runId)).thenReturn(Mono.just(new com.trustworthyq.core.collection.repository.AgentResponseRepository.RunStatus(runId, "COMPLETED", 1, null)));
        var chat = ChatEntity.create(owner, "Title");
        chat.setId(chatId); chat.setRequestId(runId);
        var original = MessageEntity.userMessage(chatId, "Original");
        original.setId(UUID.randomUUID());
        when(chats.findByIdAndOwnerId(chatId, owner)).thenReturn(Mono.just(chat));
        when(chats.lockByIdAndOwnerId(chatId, owner)).thenReturn(Mono.just(chat));
        when(messages.findByIdAndChatIdAndDeletedAtIsNull(original.getId(), chatId)).thenReturn(Mono.just(original));
        when(messages.findRecentMessages(chatId, 30)).thenReturn(Flux.just(original));
        when(messages.findPageAfterCursor(chatId, original.getCreatedAt(), original.getId(), 30)).thenReturn(Flux.empty());
        doAnswer(invocation -> invocation.getArgument(0)).when(transaction).transactional(any(Mono.class));
        return original;
    }

    @Test
    void failedGenerationPreservesOriginalAndFollowingMessages() {
        var original = prepare();
        when(agent.stream(List.of(), "Edited", owner, runId)).thenReturn(Flux.error(new IllegalStateException("offline")));
        var events = service.streamEditedMessage(owner, chatId, original.getId(), "Edited").collectList().block();
        assertThat(events).extracting(event -> event.type()).containsExactly("phase", "error");
        assertThat(original.getContent()).isEqualTo("Original");
        verify(messages, never()).save(any());
        verify(messages, never()).softDeleteAfter(any(), any(), any(), any());
    }

    @Test
    void successfulEditReplacesFollowingHistoryAndSavesOneAgentReply() {
        var original = prepare();
        when(agent.stream(List.of(), "Edited", owner, runId)).thenReturn(Flux.just("New ", "answer"));
        when(messages.save(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        when(messages.softDeleteAfter(eq(chatId), any(), eq(original.getId()), any())).thenReturn(Mono.just(2));
        when(chats.touch(eq(chatId), any())).thenReturn(Mono.just(1));
        var events = service.streamEditedMessage(owner, chatId, original.getId(), "Edited").collectList().block();
        assertThat(events).extracting(event -> event.type()).containsExactly("phase", "delta", "delta", "done");
        assertThat(original.getContent()).isEqualTo("Edited");
        verify(messages, times(2)).save(any());
        verify(messages).save(argThat(message -> message.getRole().name().equals("AGENT") && message.getContent().equals("New answer")));
    }

    @Test
    void newestPageIsReturnedChronologicallyWithCursorForOlderMessages() {
        when(collections.completed(owner, runId)).thenReturn(Mono.just(new com.trustworthyq.core.collection.repository.AgentResponseRepository.RunStatus(runId, "COMPLETED", 1, null)));
        var chat = ChatEntity.create(owner, "Title");
        when(chats.findByIdAndOwnerId(chatId, owner)).thenReturn(Mono.just(chat));
        var newest = MessageEntity.userMessage(chatId, "Newest");
        newest.setId(UUID.randomUUID()); newest.setCreatedAt(Instant.parse("2026-01-03T00:00:00Z"));
        var middle = MessageEntity.userMessage(chatId, "Middle");
        middle.setId(UUID.randomUUID()); middle.setCreatedAt(Instant.parse("2026-01-02T00:00:00Z"));
        var oldest = MessageEntity.userMessage(chatId, "Oldest");
        oldest.setId(UUID.randomUUID()); oldest.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        when(messages.findFirstPage(chatId, 3)).thenReturn(Flux.just(newest, middle, oldest));
        var page = service.listMessages(owner, chatId, null, 2).block();
        assertThat(page.items()).extracting(MessageResponse::content).containsExactly("Middle", "Newest");
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isNotBlank();
    }
}
