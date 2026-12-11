package com.aiinterview.v2.knowledge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "wiki_entries")
public class WikiEntry {

    public static final String PROCESSING = "PROCESSING";
    public static final String INDEXING = "INDEXING";
    public static final String READY = "READY";
    public static final String FAILED = "FAILED";

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, length = 64)
    private String category;

    @Column(nullable = false, length = 500)
    private String tags;

    @Column(nullable = false, length = 1000)
    private String summary;

    @Column(nullable = false, length = 500)
    private String keywords;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "chunk_count", nullable = false)
    private int chunkCount;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(nullable = false, length = 500)
    private String error;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected WikiEntry() {
    }

    public static WikiEntry processing(String id, String title, String category, String tags, String content) {
        WikiEntry entry = new WikiEntry();
        Instant now = Instant.now();
        entry.id = id;
        entry.title = title;
        entry.category = category == null ? "" : category;
        entry.tags = tags == null ? "" : tags;
        entry.summary = "";
        entry.keywords = "";
        entry.content = content;
        entry.chunkCount = 0;
        entry.status = PROCESSING;
        entry.error = "";
        entry.createdAt = now;
        entry.updatedAt = now;
        return entry;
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

    public void apply(String title, String category, String tags, String content) {
        this.title = title;
        this.category = category == null ? "" : category;
        this.tags = tags == null ? "" : tags;
        this.content = content;
        this.updatedAt = Instant.now();
    }

    public void applyOrganized(String title, String category, String tags, String summary,
                               String keywords, String content) {
        apply(title, category, tags, content);
        this.summary = summary == null ? "" : summary;
        this.keywords = keywords == null ? "" : keywords;
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getCategory() {
        return category;
    }

    public String getTags() {
        return tags;
    }

    public String getSummary() {
        return summary;
    }

    public String getKeywords() {
        return keywords;
    }

    public String getContent() {
        return content;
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

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
