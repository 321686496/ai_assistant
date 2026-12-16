package com.aiinterview.v2.ai.assistant.repository;

import com.aiinterview.v2.ai.assistant.entity.AssistantMessage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AssistantMessageRepository extends JpaRepository<AssistantMessage, String> {

    List<AssistantMessage> findBySessionIdOrderByCreatedAtAscIdAsc(String sessionId);

    /** requestId 幂等重放入口（user 消息行，(session_id, request_id) 唯一索引兜底）。 */
    Optional<AssistantMessage> findBySessionIdAndRequestId(String sessionId, String requestId);

    /** 助手回复与被回答的 user 消息一一关联（reply_to_id 唯一索引兜底）。 */
    Optional<AssistantMessage> findByReplyToId(String replyToId);
}
