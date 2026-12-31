package com.aiinterview.v2.question.dto;

import com.aiinterview.v2.question.entity.GradingMode;
import java.util.List;

/** AI 生题命令：count 1~10（缺省 5）；types 期望题型（非法值忽略，空 = 模型自由搭配）；requestId 幂等。 */
public record AiGenerateCommand(String positionId, String resumeId, Integer count,
                                List<String> types, String requestId, String topic, GradingMode gradingMode) {
    public AiGenerateCommand(String positionId, String resumeId, Integer count,
                             List<String> types, String requestId, String topic) {
        this(positionId, resumeId, count, types, requestId, topic, null);
    }

    public AiGenerateCommand(String positionId, String resumeId, Integer count,
                             List<String> types, String requestId) {
        this(positionId, resumeId, count, types, requestId, null);
    }
}
