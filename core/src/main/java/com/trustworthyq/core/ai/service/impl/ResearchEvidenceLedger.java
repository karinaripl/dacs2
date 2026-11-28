package com.trustworthyq.core.ai.service.impl;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

/** Stores the exact structured results returned by tools during one research turn. */
final class ResearchEvidenceLedger {
    private final JsonMapper mapper;
    private final List<Entry> entries = new ArrayList<>();

    ResearchEvidenceLedger(JsonMapper mapper) {
        this.mapper = mapper;
    }

    synchronized void record(String tool, Object result) {
        if (result == null) return;
        try {
            entries.add(new Entry(tool, mapper.readTree(mapper.writeValueAsString(result))));
        } catch (Exception exception) {
            // Do not add unstructured or partially serialized data to the evidence ledger.
        }
    }

    synchronized List<Entry> snapshot() {
        return List.copyOf(entries);
    }

    record Entry(String tool, JsonNode data) {}
}
