package com.aiinterview.v2.knowledge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "chunks")
public class KnowledgeChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "document_id", nullable = false, length = 36)
    private String documentId;

    @Column(name = "chunk_index", nullable = false)
    private int chunkIndex;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "heading_path", nullable = false, length = 500)
    private String headingPath;

    @Column(nullable = false, columnDefinition = "text")
    private String embedding;

    @Column(nullable = false)
    private int dim;

    @Column(name = "embed_model", nullable = false, length = 64)
    private String embedModel;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected KnowledgeChunk() {
    }

    public KnowledgeChunk(String documentId, int chunkIndex, String content, String headingPath) {
        this.documentId = documentId;
        this.chunkIndex = chunkIndex;
        this.content = content;
        this.headingPath = headingPath == null ? "" : headingPath;
        this.embedding = "";
        this.dim = 0;
        this.embedModel = "";
        this.createdAt = Instant.now();
    }

    public void embed(String embeddingJson, int dim, String model) {
        this.embedding = embeddingJson == null ? "" : embeddingJson;
        this.dim = dim;
        this.embedModel = model == null ? "" : model;
    }

    public Long getId() {
        return id;
    }

    public String getDocumentId() {
        return documentId;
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

    public String getEmbedding() {
        return embedding;
    }

    public int getDim() {
        return dim;
    }

    public String getEmbedModel() {
        return embedModel;
    }
}
