package com.aiinterview.v2.knowledge.dto;

import com.aiinterview.v2.knowledge.entity.WikiEntry;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;

public record WikiEntryView(String id, String title, String category, String tags, String summary,
                            String keywords, String content, int chunkCount, String status, String error,
                            Instant createdAt, Instant updatedAt) {

    public static WikiEntryView of(WikiEntry entry) {
        return new WikiEntryView(entry.getId(), entry.getTitle(), entry.getCategory(), entry.getTags(),
                entry.getSummary(), entry.getKeywords(), entry.getContent(), entry.getChunkCount(),
                entry.getStatus(), entry.getError(), entry.getCreatedAt(), entry.getUpdatedAt());
    }

    public static List<WikiEntryView> of(List<WikiEntry> entries) {
        return entries.stream().map(WikiEntryView::of).toList();
    }

    @JsonProperty("chunk_count")
    public int chunkCountAlias() {
        return chunkCount;
    }

    @JsonProperty("created_at")
    public long createdAtEpoch() {
        return createdAt == null ? 0 : createdAt.getEpochSecond();
    }

    @JsonProperty("updated_at")
    public long updatedAtEpoch() {
        return updatedAt == null ? 0 : updatedAt.getEpochSecond();
    }
}
