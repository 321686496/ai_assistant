package com.aiinterview.v2.question.dto;

import com.aiinterview.v2.question.entity.PracticeSession;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;

/**
 * 刷题会话视图。records 仅 detail / 创建响应携带（list 为 null）；context 为溯源 JSON 对象
 * （positionId/resumeId/requestId/count/types 等实际传入项，无溯源信息时为 null）。
 */
public record PracticeSessionView(String id, String source, String status, JsonNode context,
                                  Instant createdAt, Instant finishedAt, List<PracticeRecordView> records) {

    public static PracticeSessionView of(PracticeSession session, ObjectMapper mapper) {
        return new PracticeSessionView(session.getId(), session.getSource().name(), session.getStatus().name(),
                contextOf(session, mapper), session.getCreatedAt(), session.getFinishedAt(), null);
    }

    public static PracticeSessionView of(PracticeSession session, List<PracticeRecordView> records,
                                         ObjectMapper mapper) {
        return new PracticeSessionView(session.getId(), session.getSource().name(), session.getStatus().name(),
                contextOf(session, mapper), session.getCreatedAt(), session.getFinishedAt(), records);
    }

    private static JsonNode contextOf(PracticeSession session, ObjectMapper mapper) {
        if (session.getContextJson() == null) {
            return null;
        }
        try {
            return mapper.readTree(session.getContextJson());
        } catch (Exception e) {
            return null;
        }
    }
}
