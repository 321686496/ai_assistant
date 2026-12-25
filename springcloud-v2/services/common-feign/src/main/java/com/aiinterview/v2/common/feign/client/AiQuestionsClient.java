package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/**
 * ai-service question 组 Agent 的内部契约（计划③ Task 10 实现 /internal/ai/questions/* 两个端点）。
 * generateQuestionSet 输出题组 JSON（AiQuestionGenAgent），feedback 输出单题批改 JSON（AnswerFeedbackAgent）。
 * AI 不可用或降级时返回 success=false 的 ApiResponse（HTTP 200 不抛 5xx），question-service 侧据此
 * 返回 generated=false、保持 aiFeedback 为空，并触发配额退款；成功 data 形状见计划③ Produces 第 6 节。
 * contextId 用于与同名 ai-service 客户端（AiCareerClient）区分 Feign 配置 Bean，避免重复注册冲突。
 */
@FeignClient(name = "ai-service", contextId = "aiQuestionsClient", path = "/internal/ai/questions")
public interface AiQuestionsClient {

    /** 生题：positionAnalysis / resumeProfile 可空（无关联职位或简历时按通用方向出题）。 */
    @PostMapping("/generate")
    ApiResponse<JsonNode> generateQuestionSet(@RequestBody QuestionGenCommand command);

    /** 批改：question 为题面 JSON 对象（题库题或 AI 题归一化形态）；referenceAnswer 可空。 */
    @PostMapping("/feedback")
    ApiResponse<JsonNode> feedback(@RequestBody FeedbackCommand command);

    /** count 期望题数（1~10，缺省 5）；types 期望题型（空数组或 null = 由模型自由搭配）；topic 出题主题。 */
    record QuestionGenCommand(String userId, String requestId, JsonNode positionAnalysis,
                              JsonNode resumeProfile, Integer count, List<String> types, String topic) {
        public QuestionGenCommand(String userId, String requestId, JsonNode positionAnalysis,
                                  JsonNode resumeProfile, Integer count, List<String> types) {
            this(userId, requestId, positionAnalysis, resumeProfile, count, types, null);
        }
    }

    /** questionType 为题面 type（CONCEPT/CODING/SYSTEM_DESIGN/PROJECT/BEHAVIOR），可空。 */
    record FeedbackCommand(String userId, String recordId, JsonNode question,
                           String questionType, String userAnswer, String referenceAnswer) {
    }
}
