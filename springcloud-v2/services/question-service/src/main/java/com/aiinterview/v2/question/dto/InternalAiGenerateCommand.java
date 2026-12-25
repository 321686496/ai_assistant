package com.aiinterview.v2.question.dto;

import java.util.List;

/** 内部 AI 生题命令：userId 必填（数据归属显式传入），其余字段与对外 AiGenerateCommand 一致。 */
public record InternalAiGenerateCommand(String userId, String requestId, String positionId, String resumeId,
                                        Integer count, List<String> types, String topic) {
    public InternalAiGenerateCommand(String userId, String requestId, String positionId, String resumeId,
                                     Integer count, List<String> types) {
        this(userId, requestId, positionId, resumeId, count, types, null);
    }
}
