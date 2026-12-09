package com.aiinterview.v2.report.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 从模型输出中提取 JSON 对象：兼容 ```json 围栏与前后解释性文字。
 */
public final class ReportJson {

    private ReportJson() {
    }

    public static JsonNode extract(ObjectMapper mapper, String raw) throws JsonProcessingException {
        if (raw == null || raw.isBlank()) {
            throw invalid("模型返回为空");
        }
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstLine = text.indexOf('\n');
            if (firstLine > 0) {
                text = text.substring(firstLine + 1);
            }
            int fence = text.lastIndexOf("```");
            if (fence >= 0) {
                text = text.substring(0, fence);
            }
            text = text.trim();
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw invalid("模型返回中未找到 JSON 对象");
        }
        return mapper.readTree(text.substring(start, end + 1));
    }

    private static JsonProcessingException invalid(String message) {
        return new JsonProcessingException(message) {
        };
    }
}
