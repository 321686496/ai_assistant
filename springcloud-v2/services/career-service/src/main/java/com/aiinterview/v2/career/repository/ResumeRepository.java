package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Resume;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ResumeRepository extends JpaRepository<Resume, String> {

    List<Resume> findByUserIdOrderByVersionDesc(String userId);

    Optional<Resume> findByIdAndUserId(String id, String userId);

    Optional<Resume> findTopByUserIdOrderByVersionDesc(String userId);
}
