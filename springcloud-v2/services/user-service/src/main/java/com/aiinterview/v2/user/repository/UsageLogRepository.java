package com.aiinterview.v2.user.repository;

import com.aiinterview.v2.user.entity.UsageLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface UsageLogRepository extends JpaRepository<UsageLog, String> {

    List<UsageLog> findByUserIdOrderByCreatedAtDesc(String userId, Pageable pageable);

    @Query("select coalesce(sum(l.minutes), 0) from UsageLog l where l.kind = 'DEBIT'")
    long sumDebitedMinutes();

    @Query("select coalesce(sum(l.credits), 0) from UsageLog l where l.kind = 'DEBIT'")
    long sumDebitedCredits();
}
