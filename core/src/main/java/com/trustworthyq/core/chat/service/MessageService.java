package com.trustworthyq.core.chat.service;

import com.trustworthyq.core.chat.dto.CursorPage;
import com.trustworthyq.core.chat.dto.ChatStreamEvent;
import com.trustworthyq.core.chat.dto.MessageResponse;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;

import java.util.UUID;

public interface MessageService {
    Mono<MessageResponse> sendMessage(UUID ownerId, UUID chatId, String content, UUID requestId);
    Flux<ChatStreamEvent> streamMessage(UUID ownerId, UUID chatId, String content, UUID requestId);
    Flux<ChatStreamEvent> streamEditedMessage(UUID ownerId, UUID chatId, UUID messageId, String content);
    Flux<ChatStreamEvent> streamNewChat(UUID ownerId, String content, UUID requestId);
    Mono<MessageResponse> editMessage(UUID ownerId, UUID chatId, UUID messageId, String newContent);
    Mono<Void> deleteMessage(UUID ownerId, UUID chatId, UUID messageId);
    Mono<CursorPage<MessageResponse>> listMessages(UUID ownerId, UUID chatId, String cursor, Integer limit);
}
