package com.aiinterview.v2.interview.repository;

import com.aiinterview.v2.interview.entity.Scenario;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ScenarioRepository extends JpaRepository<Scenario, String> {

    List<Scenario> findByActiveTrueOrderBySortAscCreatedAtAsc();

    List<Scenario> findAllByOrderBySortAscCreatedAtAsc();

    Optional<Scenario> findByIdAndActiveTrue(String id);
}
