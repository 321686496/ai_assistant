package com.aiinterview.v2.interview.repository;

import com.aiinterview.v2.interview.entity.Interview;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface InterviewRepository extends JpaRepository<Interview, String> {

    List<Interview> findByUserIdOrderByStartedAtDesc(String userId);

    Optional<Interview> findByIdAndUserId(String id, String userId);

    long countByStartedAtAfter(Instant since);

    long countByStatus(String status);

    @Query("select coalesce(sum(i.durationSec), 0) from Interview i")
    long sumDurationSec();
}
