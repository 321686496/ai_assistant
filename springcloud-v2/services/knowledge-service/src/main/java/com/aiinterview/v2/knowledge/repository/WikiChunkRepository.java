package com.aiinterview.v2.knowledge.repository;

import com.aiinterview.v2.knowledge.entity.WikiChunk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;

import java.util.List;

public interface WikiChunkRepository extends JpaRepository<WikiChunk, Long> {

    List<WikiChunk> findByEntryIdOrderByChunkIndex(String entryId);

    @Modifying
    void deleteByEntryId(String entryId);
}
