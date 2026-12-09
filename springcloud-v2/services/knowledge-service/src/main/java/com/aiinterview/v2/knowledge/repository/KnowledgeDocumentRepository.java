package com.aiinterview.v2.knowledge.repository;

import com.aiinterview.v2.knowledge.entity.KnowledgeDocument;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface KnowledgeDocumentRepository extends JpaRepository<KnowledgeDocument, String> {

    List<KnowledgeDocument> findByUserIdOrderByCreatedAtDesc(String userId);

    Optional<KnowledgeDocument> findByIdAndUserId(String id, String userId);

    long countByStatus(String status);
}
