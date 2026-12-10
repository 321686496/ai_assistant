package com.aiinterview.v2.ai.repository;

import com.aiinterview.v2.ai.entity.AiConfigGroup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AiConfigGroupRepository extends JpaRepository<AiConfigGroup, String> {

    Optional<AiConfigGroup> findByEnabledTrue();

    List<AiConfigGroup> findAllByOrderByCreatedAtAsc();

    long countByEnabledTrue();
}
