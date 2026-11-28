package com.trustworthyq.core.collection.dto;

import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

public record AgentResponse(UUID requestId, UUID id, UUID sourceId, Long batchIndex,
                            Status status, List<JsonNode> items, String error, Long total) {
    public AgentResponse(UUID requestId, UUID id, UUID sourceId, Long batchIndex, Status status, List<JsonNode> items, String error) {
        this(requestId, id, sourceId, batchIndex, status, items, error, null);
    }

    public enum Status {
        BATCH, COMPLETED, FAILED
    }

    public boolean isValid() {
        if (requestId == null || batchIndex == null || batchIndex < 0 || status == null || items == null || (total != null && total < 0)) {
            return false;
        }
        return switch (status) {
            case BATCH -> id != null && sourceId != null && error == null
                    && ((!items.isEmpty() && items.stream().allMatch(item -> item != null && item.isObject()))
                        || (items.isEmpty() && batchIndex == 0 && total != null));
            case COMPLETED -> id != null && sourceId != null && error == null && items.isEmpty();
            case FAILED -> error != null && !error.isBlank() && items.isEmpty();
        };
    }
}
