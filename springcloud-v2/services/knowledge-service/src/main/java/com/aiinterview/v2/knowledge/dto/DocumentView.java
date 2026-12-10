package com.aiinterview.v2.knowledge.dto;

import com.aiinterview.v2.knowledge.entity.KnowledgeDocument;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;

public record DocumentView(String id, String filename, String fileType, long sizeBytes, int chunkCount,
                           String status, String error, Instant createdAt, String scope) {

    public static DocumentView of(KnowledgeDocument document) {
        return new DocumentView(document.getId(), document.getFilename(), document.getFileType(),
                document.getSizeBytes(), document.getChunkCount(), document.getStatus(), document.getError(),
                document.getCreatedAt(), document.getScope());
    }

    public static List<DocumentView> of(List<KnowledgeDocument> documents) {
        return documents.stream().map(DocumentView::of).toList();
    }

    @JsonProperty("file_type")
    public String fileTypeAlias() {
        return fileType;
    }

    @JsonProperty("size_bytes")
    public long sizeBytesAlias() {
        return sizeBytes;
    }

    @JsonProperty("chunk_count")
    public int chunkCountAlias() {
        return chunkCount;
    }

    @JsonProperty("scope")
    public String scopeAlias() {
        return scope;
    }

    @JsonProperty("created_at")
    public long createdAtEpoch() {
        return createdAt == null ? 0 : createdAt.getEpochSecond();
    }
}
