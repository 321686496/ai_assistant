package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.InterviewRound;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface InterviewRoundRepository extends JpaRepository<InterviewRound, String> {

    List<InterviewRound> findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc(String applicationId);

    Optional<InterviewRound> findByIdAndApplicationIdAndDeletedFalse(String id, String applicationId);

    List<InterviewRound> findByApplicationIdAndDeletedFalse(String applicationId);

    /** 内部统计：全库未删除轮次数。 */
    long countByDeletedFalse();
}
