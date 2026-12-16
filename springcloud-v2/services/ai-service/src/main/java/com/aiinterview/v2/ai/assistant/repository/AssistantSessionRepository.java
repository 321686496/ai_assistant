package com.aiinterview.v2.ai.assistant.repository;

import com.aiinterview.v2.ai.assistant.entity.AssistantSession;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AssistantSessionRepository extends JpaRepository<AssistantSession, String> {

    List<AssistantSession> findByUserIdOrderByUpdatedAtDesc(String userId);

    /** 发消息时行锁串行化同会话并发发送（对齐 prepare 会话 FOR UPDATE 语义）。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AssistantSession s where s.id = :id")
    Optional<AssistantSession> findByIdForUpdate(@Param("id") String id);
}
