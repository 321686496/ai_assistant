package com.aiinterview.v2.ai.assistant.repository;

import com.aiinterview.v2.ai.assistant.entity.AssistantPendingAction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AssistantPendingActionRepository extends JpaRepository<AssistantPendingAction, String> {

    /** 确认动作三重归属校验（id + 会话 + 用户），越权/错会话一律不存在。 */
    Optional<AssistantPendingAction> findByIdAndSessionIdAndUserId(String id, String sessionId, String userId);
}
