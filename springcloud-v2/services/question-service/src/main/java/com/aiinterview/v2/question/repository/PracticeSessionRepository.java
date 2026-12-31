package com.aiinterview.v2.question.repository;

import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSessionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PracticeSessionRepository extends JpaRepository<PracticeSession, String> {

    /** 归属校验唯一入口：查不到或不是本人一律 404。 */
    Optional<PracticeSession> findByIdAndUserId(String id, String userId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select s from PracticeSession s where s.id = :id and s.userId = :userId")
    Optional<PracticeSession> lockOwnedSession(@org.springframework.data.repository.query.Param("id") String id,
                                                @org.springframework.data.repository.query.Param("userId") String userId);

    Page<PracticeSession> findByUserId(String userId, Pageable pageable);

    /** 列表按状态筛选（ONGOING / FINISHED），非法状态由 Service 转 400。 */
    Page<PracticeSession> findByUserIdAndStatus(String userId, PracticeSessionStatus status, Pageable pageable);

    /** 复盘统计全量拉取（个人数据量可控）。 */
    List<PracticeSession> findByUserIdOrderByCreatedAtDesc(String userId);
}
