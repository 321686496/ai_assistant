package com.aiinterview.v2.user.repository;

import com.aiinterview.v2.user.entity.UsageLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface UsageLogRepository extends JpaRepository<UsageLog, String> {

    List<UsageLog> findByUserIdOrderByCreatedAtDesc(String userId, Pageable pageable);

    @Query("select coalesce(sum(l.minutes), 0) from UsageLog l where l.kind = 'DEBIT'")
    long sumDebitedMinutes();

    @Query("select coalesce(sum(l.credits), 0) from UsageLog l where l.kind = 'DEBIT'")
    long sumDebitedCredits();

    /** 按 refId 聚合计数（AI 动作调用量：kind=AI_DEBIT，refId=quotaKey）。 */
    @Query("select l.refId, count(l) from UsageLog l where l.kind = :kind and l.refId is not null group by l.refId")
    List<Object[]> countGroupedByRefId(@Param("kind") String kind);
}
