package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Position;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PositionRepository extends JpaRepository<Position, String> {

    List<Position> findByUserIdOrderByCreatedAtDesc(String userId);

    Optional<Position> findByIdAndUserId(String id, String userId);
}
