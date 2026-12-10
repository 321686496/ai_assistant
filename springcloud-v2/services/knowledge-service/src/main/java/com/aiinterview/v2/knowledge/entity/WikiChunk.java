package com.aiinterview.v2.knowledge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "wiki_chunks")
public class WikiChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "entry_id", nullable = false, length = 36)
    private String entryId;

    @Column(name = "chunk_index", nullable = false)
    private int chunkIndex;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "heading_path", nullable = false, length = 500)
    private String headingPath;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected WikiChunk() {
    }

    public WikiChunk(String entryId, int chunkIndex, String content, String headingPath) {
        this.entryId = entryId;
        this.chunkIndex = chunkIndex;
        this.content = content;
        this.headingPath = headingPath == null ? "" : headingPath;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getEntryId() {
        return entryId;
    }

    public int getChunkIndex() {
        return chunkIndex;
    }

    public String getContent() {
        return content;
    }

    public String getHeadingPath() {
        return headingPath;
    }
}
