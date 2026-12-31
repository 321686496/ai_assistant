package com.aiinterview.v2.interview.repository;

import com.aiinterview.v2.interview.entity.Interview;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface InterviewRepository extends JpaRepository<Interview, String> {

    List<Interview> findByUserIdOrderByStartedAtDesc(String userId);

    Optional<Interview> findByIdAndUserId(String id, String userId);

    long countByStartedAtAfter(Instant since);

    long countByStatus(String status);

    @Query(value = """
            select cast(cast(timezone('Asia/Shanghai', started_at) as date) as text), count(*)
            from interview.interviews where started_at >= :start and started_at < :end
            group by 1
            """, nativeQuery = true)
    List<Object[]> dailyStarts(@Param("start") Instant start, @Param("end") Instant end);

    @Query("select coalesce(sum(i.durationSec), 0) from Interview i")
    long sumDurationSec();

    List<Interview> findByApplicationId(String applicationId);

    /** 申请删除时批量解除关联，返回解除条数。 */
    @Modifying
    @Query("update Interview i set i.applicationId = null, i.roundId = null where i.applicationId = :applicationId")
    int clearApplicationLink(@Param("applicationId") String applicationId);
}
