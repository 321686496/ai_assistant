package com.aiinterview.v2.ai.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SSE 事件写入器：把智能体流式回调编码为单行 JSON（event: xxx / data: {...}）。
 * 客户端断开或超时后置为 closed，后续事件静默丢弃，智能体任务本身继续完成落库。
 */
final class AssistantStreamWriter implements AssistantAgent.StreamListener {

    private final SseEmitter emitter;
    private final ObjectMapper mapper;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    AssistantStreamWriter(SseEmitter emitter, ObjectMapper mapper) {
        this.emitter = emitter;
        this.mapper = mapper;
    }

    boolean isClosed() {
        return closed.get();
    }

    void markClosed() {
        closed.set(true);
    }

    void event(String name, Object payload) {
        if (closed.get()) {
            return;
        }
        try {
            String json = mapper.writeValueAsString(payload);
            synchronized (this) {
                emitter.send(SseEmitter.event().name(name).data(json, MediaType.TEXT_PLAIN));
            }
        } catch (Exception e) {
            // 客户端断开/超时：停止写入，不向上抛出
            closed.set(true);
        }
    }

    @Override
    public void onThinkingDelta(String delta) {
        event("thinking", deltaPayload(delta));
    }

    @Override
    public void onContentDelta(String delta) {
        event("delta", deltaPayload(delta));
    }

    @Override
    public void onToolStart(int seq, String name, JsonNode arguments) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("seq", seq);
        payload.put("name", name);
        payload.put("arguments", arguments == null ? Map.of() : arguments);
        event("tool_start", payload);
    }

    @Override
    public void onToolEnd(JsonNode call) {
        event("tool_end", call);
    }

    private static Map<String, Object> deltaPayload(String delta) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("delta", delta);
        return payload;
    }
}
