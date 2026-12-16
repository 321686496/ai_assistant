package com.aiinterview.v2.interview.dto;

/**
 * 智能体确认动作创建模拟面试命令（计划④ InterviewInternalClient.mockCreate 的服务端入参）。
 * userId 必填显式归属；applicationId/roundId/scenarioId/title 均可空。
 */
public record MockInterviewCommand(String userId, String applicationId, String roundId,
                                   String scenarioId, String title) {
}
