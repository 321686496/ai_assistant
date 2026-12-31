package com.aiinterview.v2.question.dto;

import com.aiinterview.v2.question.entity.GradingMode;
import java.util.List;

/**
 * 刷题会话创建命令。source：BANK_RECOMMEND（按推荐选题，size 生效）/ MANUAL（自选 questionIds，必填非空）；
 * AI_GENERATED 禁止从此端点创建（走 /questions/ai-generate）。
 */
public record PracticeSessionCreateCommand(String source, String positionId, String resumeId,
                                           List<String> questionIds, Integer size, GradingMode gradingMode) {
    public PracticeSessionCreateCommand(String source, String positionId, String resumeId,
                                        List<String> questionIds, Integer size) {
        this(source, positionId, resumeId, questionIds, size, null);
    }
}
