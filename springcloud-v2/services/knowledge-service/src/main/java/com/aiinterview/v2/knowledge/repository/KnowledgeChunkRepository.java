package com.aiinterview.v2.knowledge.repository;

import com.aiinterview.v2.knowledge.entity.KnowledgeChunk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface KnowledgeChunkRepository extends JpaRepository<KnowledgeChunk, Long> {

    List<KnowledgeChunk> findByDocumentIdOrderByChunkIndex(String documentId);

    void deleteByDocumentId(String documentId);

    long countByDocumentId(String documentId);

    @Query("select c from KnowledgeChunk c where c.documentId in "
            + "(select d.id from KnowledgeDocument d where d.userId = :userId or d.scope = 'GLOBAL')")
    List<KnowledgeChunk> findByUserOrGlobal(@Param("userId") String userId);
}
