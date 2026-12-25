package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.Instant;
import java.util.List;

/**
 * question-service 对内契约（计划④新增，供全局智能体工具 recommend_questions /
 * generate_question_set 消费）。userId 为必传参数——内部调用不经过网关身份链路，
 * 必须显式指定数据归属用户，越权或不存在一律 404。
 * aiGenerate 复用对外 AI 生题链路（配额扣减/退款在 question-service 内完成）：
 * generated=false 时 sessionId 为 null、error 带说明（AI 失败 HTTP 200 不抛 5xx）。
 * contextId 用于与各服务本地同名 question-service 客户端（如 admin-service 的
 * QuestionAdminClient）区分 Feign 配置 Bean，避免整包扫描时重复注册冲突。
 */
@FeignClient(name = "question-service", contextId = "questionInternalClient", path = "/internal/questions")
public interface QuestionInternalClient {

    @GetMapping("/recommend")
    ApiResponse<List<QuestionInternalView>> recommend(@RequestParam("userId") String userId,
                                                      @RequestParam(value = "positionId", required = false) String positionId,
                                                      @RequestParam(value = "resumeId", required = false) String resumeId,
                                                      @RequestParam(value = "size", required = false) Integer size);

    @PostMapping("/ai-generate")
    ApiResponse<QuestionAiGenerateView> aiGenerate(@RequestBody QuestionAiGenerateCommand command);

    /** 与对外 QuestionView 字段对齐；referenceAnswer 未作答场景为 null。 */
    record QuestionInternalView(String id, String title, String content, String type, String category,
                                String difficulty, List<String> tags, String referenceAnswer,
                                String source, String status, Instant createdAt, Instant updatedAt) {
    }

    /** count 期望题数（1~10，缺省 5）；types 期望题型（空/缺省 = 模型自由搭配）；topic 用户指定主题。 */
    record QuestionAiGenerateCommand(String userId, String requestId, String positionId, String resumeId,
                                     Integer count, List<String> types, String topic) {
        public QuestionAiGenerateCommand(String userId, String requestId, String positionId, String resumeId,
                                         Integer count, List<String> types) {
            this(userId, requestId, positionId, resumeId, count, types, null);
        }
    }

    /** records 为按题组预创建的作答记录（题面来自 AI，adopted=false）。 */
    record QuestionAiGenerateView(boolean generated, String sessionId,
                                  List<PracticeRecordInternalView> records, String error) {
    }

    record PracticeRecordInternalView(String id, String sessionId, String title, String content, String type,
                                      String difficulty, List<String> tags, String referenceAnswer, boolean adopted) {
    }
}
