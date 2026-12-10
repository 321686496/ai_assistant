package com.aiinterview.v2.knowledge.repository;

import com.aiinterview.v2.knowledge.entity.WikiEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WikiEntryRepository extends JpaRepository<WikiEntry, String> {

    List<WikiEntry> findAllByOrderByUpdatedAtDesc();

    List<WikiEntry> findByCategoryOrderByUpdatedAtDesc(String category);

    long countByStatus(String status);
}
