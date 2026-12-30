package com.aiinterview.v2.ai.assistant.repository;

import com.aiinterview.v2.ai.assistant.entity.CustomAgentTool;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CustomAgentToolRepository extends JpaRepository<CustomAgentTool, String> {

    List<CustomAgentTool> findAllByOrderByNameAsc();

    Optional<CustomAgentTool> findByName(String name);

    boolean existsByName(String name);
}
