package com.aiinterview.v2.knowledge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "documents")
public class KnowledgeDocument {

    public static final String PROCESSING = "PROCESSING";
    public static final String INDEXING = "INDEXING";
    public static final String READY = "READY";
    public static final String FAILED = "FAILED";

    public static final String SCOPE_PERSONAL = "PERSONAL";
    public static final String SCOPE_GLOBAL = "GLOBAL";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false, length = 255)
    private String filename;

    @Column(name = "file_type", nullable = false, length = 16)
    private String fileType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "chunk_count", nullable = false)
    private int chunkCount;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(nullable = false, length = 500)
    private String error;

    /** PERSONAL 用户私有；GLOBAL 管理员维护的全局知识，全员可检索 */
    @Column(nullable = false, length = 16)
    private String scope = SCOPE_PERSONAL;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected KnowledgeDocument() {
    }

    public static KnowledgeDocument processing(String id, String userId, String filename,
                                               String fileType, long sizeBytes, String scope) {
        KnowledgeDocument document = new KnowledgeDocument();
        Instant now = Instant.now();
        document.id = id;
        document.userId = userId;
        document.filename = filename;
        document.fileType = fileType;
        document.sizeBytes = sizeBytes;
        document.chunkCount = 0;
        document.scope = SCOPE_GLOBAL.equals(scope) ? SCOPE_GLOBAL : SCOPE_PERSONAL;
        document.status = PROCESSING;
        document.error = "";
        document.createdAt = now;
        document.updatedAt = now;
        return document;
    }

    public void indexed(int chunkCount) {
        this.chunkCount = chunkCount;
        this.status = INDEXING;
        this.error = "";
        this.updatedAt = Instant.now();
    }

    public void ready(int chunkCount) {
        this.chunkCount = chunkCount;
        this.status = READY;
        this.error = "";
        this.updatedAt = Instant.now();
    }

    public void failed(String message) {
        this.status = FAILED;
        this.error = message == null ? "" : (message.length() <= 500 ? message : message.substring(0, 500));
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getFilename() {
        return filename;
    }

    public String getFileType() {
        return fileType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public int getChunkCount() {
        return chunkCount;
    }

    public String getStatus() {
        return status;
    }

    public String getError() {
        return error;
    }

    public String getScope() {
        return scope;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
