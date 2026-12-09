package com.aiinterview.v2.interview.ws;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 下行事件 JSON 序列化，保持与原版一致的扁平结构。
 */
final class EventJson {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private EventJson() {
    }

    static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            return "{\"type\":\"error\",\"code\":\"SERIALIZE_FAILED\",\"message\":\"事件序列化失败\"}";
        }
    }
}
