package com.aiinterview.v2.ai.prepare;

import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class PreparationSessions {
    private static final int HISTORY_CHARACTER_BUDGET = 48_000;
    private final JdbcTemplate jdbc;
    private final PreparationAgent agent;
    private final ObjectMapper mapper;

    public PreparationSessions(JdbcTemplate jdbc, PreparationAgent agent, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.agent = agent;
        this.mapper = mapper;
    }

    public record Session(String id, String title, Instant updatedAt) { }
    public record Message(String id, String role, String content, JsonNode artifacts) { }

    private record StoredMessage(String id, String role, String content, JsonNode artifacts) { }

    private static final RowMapper<Session> SESSION_ROW = (rs, row) -> new Session(
            rs.getString("id"), rs.getString("title"), rs.getTimestamp("updated_at").toInstant());

    private final RowMapper<StoredMessage> messageRow = (rs, row) -> new StoredMessage(
            rs.getString("id"), rs.getString("role"), rs.getString("content"), readJson(rs));

    private final RowMapper<Message> visibleMessageRow = (rs, row) -> new Message(
            rs.getString("id"), rs.getString("role"), rs.getString("content"), readJson(rs));

    @Transactional
    public Session create(String userId) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO ai.preparation_sessions (id,user_id,title) VALUES (?,?,?)", id, userId, "新的备战计划");
        return jdbc.queryForObject("SELECT id,title,updated_at FROM ai.preparation_sessions WHERE id=?", SESSION_ROW, id);
    }

    @Transactional(readOnly = true)
    public List<Session> list(String userId) {
        return jdbc.query("SELECT id,title,updated_at FROM ai.preparation_sessions WHERE user_id=? ORDER BY updated_at DESC", SESSION_ROW, userId);
    }

    @Transactional(readOnly = true)
    public List<Message> messages(String userId, String sessionId) {
        requireSession(userId, sessionId, false);
        return visibleMessages(sessionId);
    }

    @Transactional
    public List<Message> send(String userId, String sessionId, String requestId, String content) {
        requireSession(userId, sessionId, true);
        List<String> existing = jdbc.query("SELECT id FROM ai.preparation_messages WHERE session_id=? AND request_id=?",
                (rs, row) -> rs.getString(1), sessionId, requestId);
        if (!existing.isEmpty()) return visibleMessages(sessionId);

        List<StoredMessage> prior = jdbc.query("SELECT id,role,content,artifacts FROM ai.preparation_messages WHERE session_id=? ORDER BY created_at,id", messageRow, sessionId);
        List<ChatMessage> history = buildHistory(prior, content);
        PreparationAgent.Reply reply = agent.reply(userId, history);
        String userMessageId = UUID.randomUUID().toString();
        String assistantMessageId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO ai.preparation_messages(id,session_id,request_id,role,content) VALUES (?,?,?,'user',?)",
                userMessageId, sessionId, requestId, content);
        try {
            jdbc.update("INSERT INTO ai.preparation_messages(id,session_id,role,content,artifacts) VALUES (?,?,'assistant',?,?)",
                    assistantMessageId, sessionId, reply.content(), mapper.writeValueAsString(reply.artifacts()));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Unable to serialize preparation artifacts", e);
        }
        jdbc.update("UPDATE ai.preparation_sessions SET updated_at=now(),title=CASE WHEN title='新的备战计划' THEN ? ELSE title END WHERE id=?",
                truncate(content, 160), sessionId);
        return visibleMessages(sessionId);
    }

    private void requireSession(String userId, String sessionId, boolean lock) {
        String sql = "SELECT id FROM ai.preparation_sessions WHERE id=? AND user_id=?" + (lock ? " FOR UPDATE" : "");
        if (jdbc.query(sql, (rs, row) -> rs.getString(1), sessionId, userId).isEmpty()) {
            throw BusinessException.notFound("PREPARATION_SESSION_NOT_FOUND", "备战会话不存在");
        }
    }

    private List<Message> visibleMessages(String sessionId) {
        return jdbc.query("SELECT id,role,content,artifacts FROM ai.preparation_messages WHERE session_id=? ORDER BY created_at,CASE role WHEN 'user' THEN 0 ELSE 1 END,id", visibleMessageRow, sessionId);
    }

    private List<ChatMessage> buildHistory(List<StoredMessage> prior, String current) {
        List<ChatMessage> history = new ArrayList<>();
        history.add(UserMessage.from(current));
        int characters = current.length();
        for (int i = prior.size() - 1; i >= 0;) {
            StoredMessage assistant = prior.get(i--);
            StoredMessage user = i >= 0 ? prior.get(i--) : null;
            if (!"assistant".equals(assistant.role()) || user == null || !"user".equals(user.role())) continue;
            String fullAssistant = assistant.content() + planContext(assistant.artifacts());
            int size = user.content().length() + fullAssistant.length();
            if (characters + size > HISTORY_CHARACTER_BUDGET) break;
            history.add(0, AiMessage.from(fullAssistant));
            history.add(0, UserMessage.from(user.content()));
            characters += size;
        }
        return history;
    }

    private String planContext(JsonNode artifacts) {
        JsonNode plan = artifacts == null ? null : artifacts.get("plan");
        return plan == null || plan.isNull() || plan.isEmpty() ? "" : "\n\n已有备考计划：\n" + plan;
    }

    private JsonNode readJson(ResultSet rs) throws SQLException {
        try {
            String json = rs.getString("artifacts");
            return json == null ? mapper.createObjectNode() : mapper.readTree(json);
        } catch (java.io.IOException e) {
            throw new SQLException("Invalid stored artifacts JSON", e);
        }
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
