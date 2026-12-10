package com.aiinterview.v2.knowledge.repository;

import com.aiinterview.v2.knowledge.entity.KnowledgeDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface KnowledgeDocumentRepository extends JpaRepository<KnowledgeDocument, String> {

    List<KnowledgeDocument> findByUserIdOrderByCreatedAtDesc(String userId);

    Optional<KnowledgeDocument> findByIdAndUserId(String id, String userId);

    List<KnowledgeDocument> findByScopeOrderByCreatedAtDesc(String scope);

    long countByStatus(String status);

    @Query("select d from KnowledgeDocument d where d.userId = :userId or d.scope = 'GLOBAL'")
    List<KnowledgeDocument> findVisible(@Param("userId") String userId);
}
