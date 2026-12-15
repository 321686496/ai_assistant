# 计划③：question-service 刷题系统 + AI 生题批改 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 新增第 11 个微服务 `question-service`（端口 8090，schema `questions`），承载题库管理（CRUD/发布/下架/统计）、面向用户的题目推荐（按申请职位与简历技能标签匹配 + 全局热门兜底）、刷题会话闭环（选题 → 逐题作答 → AI 批改 → 自评 → 结束）、AI 生题与采纳入库、复盘统计（错题本 + category 正确率 + source 溯源 + 薄弱标签）；同步落地 common 配额 key `aiQuestionGen`、common-feign `AiQuestionsClient` 契约、ai-service `com.aiinterview.v2.ai.question` 包（`AiQuestionGenAgent`/`AnswerFeedbackAgent` + `/internal/ai/questions/*` 内部端点 + skills 提示词）、api-gateway `/api/v2/questions/**` 路由、deploy compose 与 admin-service 题库管理接口。

**Architecture:** question-service 完全对齐 interview-service / career-service 的既有模式：Spring Boot 3.5 + Nacos 注册 + PostgreSQL 独立 schema（`questions`）+ Flyway + common-web 鉴权（IdentityFilter/InternalAuthFilter/GlobalExceptionHandler）+ common-feign 内部调用（`CareerInternalClient` 取职位/简历上下文、`UserAiQuotaClient` 幂等扣减、`AiQuestionsClient` 调 AI）。溯源设计：AI 生成的题**不入 Question 表**，题组随 PracticeSession 预创建为 PracticeRecord（`generatedQuestionJson` 存原始题 JSON），仅用户"采纳入库"后写入 Question（`source=AI_ADOPTED`，直接 PUBLISHED）。AI 产出字段（`aiFeedbackJson`）允许为空，AI 失败/降级返回 `{"generated":false}` 不抛 5xx 并退回配额。刷题会话创建时即预创建全部 PracticeRecord（题库题挂 `questionId`、AI 题挂 `generatedQuestionJson`），作答按 `recordId` 提交，天然防重复作答且会话可恢复。

**Tech Stack:** Java 21 / Spring Boot 3.5.11 / Spring Cloud 2025.0.1 / Nacos / PostgreSQL + Flyway / OpenFeign / JPA + JpaSpecificationExecutor / Jackson / JUnit 5 + Mockito + AssertJ + MockMvc standalone / Docker Compose

**Spec:** `docs/superpowers/specs/2026-12-15-career-pipeline-design.md` 第 4 节（AiQuestionGenAgent/AnswerFeedbackAgent）、第 5 节（题库与刷题）、第 7 节（question API 清单与配额策略）、第 9 节（错误处理）
**依赖前置：** 计划① `docs/superpowers/plans/2026-12-15-01-infra-career-service.md` 已完成（`ApiPaths.QUESTIONS` 常量、`CareerInternalClient`/`UserAiQuotaClient` Feign 客户端、user-service AI 配额扣减/退款端点、career-service 服务本体均已存在）

## Global Constraints

- **Java 21 必须**：所有构建/测试命令在 `springcloud-v2` 目录下执行；全量回归 `npm run java:test`（即 `mvn -B -f pom.xml test`），单模块 `mvn -q -f services/pom.xml -pl <module> test`。Java 17 环境会因 `release version 21 not supported` 编译失败。
- **Nacos 注册**：question-service 的 `spring.application.name=question-service`，主类 `@EnableDiscoveryClient`；主类必须声明 `@EnableFeignClients(basePackages = {"com.aiinterview.v2.question", "com.aiinterview.v2.common.feign"})`（common-feign 客户端在默认扫描包之外）。
- **UserContext 鉴权**：对外接口一律 `UserContext.requireUserId()` 取用户；资源归属校验失败（访问他人会话/记录）一律返回 404（`*_NOT_FOUND`），不暴露资源存在性。管理侧题库端点（GET/POST/PATCH/DELETE `/questions`、publish/disable、stats）一律 `UserContext.requireAdmin()`。`/internal/**` 路径由 common-web `InternalAuthFilter`（X-Internal-Token）保护，不经网关签名。
- **AI 字段可空可重试**：`practice_records.ai_feedback_json` 数据库列允许 NULL；AI 批改失败不抛 5xx（record 照常落库，`feedbackGenerated=false` 并带 error 说明）；AI 生题失败返回 `{"generated":false,"error":...}`，**不创建会话不扣费留下脏数据**（配额已在网关内退款）。重试可带同 `requestId`（配额幂等不重复扣，AI 重新生成）或新 `requestId`。
- **requestId 幂等**：AI 类 POST 均接受可选 `requestId`，配额 operationId 统一为 `question:{action}:{requestId}`（生题 `question:ai-generate:{requestId}`、批改 `question:feedback:{requestId}`），复用 user-service `quota_operation` 幂等表；`requestId` 缺省时取 traceId 再缺省 UUID。adopt 非 AI 动作不扣费，幂等靠 `record.questionId` 回写（重复 adopt 返回已有题目）。
- **配额矩阵**：仅 `POST /questions/ai-generate` 扣减 `aiQuestionGen`（每次 1 credit，对齐规格第 7 节"AI 生题复用 user-service 幂等扣减"）；AI 批改、推荐、复盘**不扣配额**（对齐计划① JD 分析/briefing 不扣减模式）。
- **溯源硬约束**：AI 生题的题目永远不写 Question 表，只存在于 `PracticeRecord.generatedQuestionJson`；采纳入库（`POST /practice-records/{recordId}/adopt`）才创建 Question（`source=AI_ADOPTED`、`status=PUBLISHED`、`createdBy=采纳用户`），并把 `record.questionId` 回写为题目 id（幂等标记）。
- **仅 PUBLISHED 可练**：推荐与刷题会话只取 `status=PUBLISHED` 的题库题；DISABLED/DRAFT 的题不可被推荐或手动加入会话（`QUESTION_NOT_PRACTICABLE`）。
- **未作答不下发参考答案**：`PracticeRecordView.referenceAnswer` 仅在该 record 已作答（`userAnswer` 非空）时填充，防止刷题页面提前泄题；AI 题同理（`generatedQuestionJson.referenceAnswer` 只在作答后下发）。
- **向后兼容**：本计划不改任何既有服务的对外行为；common 仅追加（`QuotaKeys.AI_QUESTION_GEN` + `ALL` 第 4 项——user-service 校验引用 `QuotaKeys.ALL`，无需改 user-service 代码）；api-gateway 只加 `/api/v2/questions/**` 路由；compose 只加 question-service 定义。
- 所有代码注释使用中文；JPA `ddl-auto: validate`，schema 变更必须走 Flyway 迁移文件；question 数据独立在 PostgreSQL `questions` schema；tags/questionIds 以 JSON 数组字符串列存储。
- 每个 Task 结束执行 git commit（中文提交信息），commit 命令的工作目录为仓库根 `D:\projects\ai_interview_assistant`（PowerShell 5 下多条命令用分号分隔，不使用 `&&`）。

## 跨计划接口合同（Produces 汇总）

> 本节是计划④（全局智能体）、⑤⑥（Web/Flutter）的引用基准。实现完成后以下签名即为稳定契约，后续计划按此消费。

### 1. common 配额 key（Task 1）

- `com.aiinterview.v2.common.quota.QuotaKeys` 追加：
  - `public static final String AI_QUESTION_GEN = "aiQuestionGen";`
  - `public static final java.util.Set<String> ALL = Set.of(RESUME_PARSE, OFFER_COMPARE, ONBOARDING_PLAN, AI_QUESTION_GEN);`（计划①版本为 3 项，本计划扩为 4 项；user-service `QuotaService.aiDebit/aiRefund` 校验引用 `ALL`，**自动放行新 key，无需改 user-service 代码**）
- 配额扣减复用计划① `UserAiQuotaClient.aiDebit/refundQuietly`（`/internal/users/{id}/quota/ai-debit|ai-refund`），operationId 前缀 `question:`。

### 2. common-feign `AiQuestionsClient`（Task 2，包 `com.aiinterview.v2.common.feign.client`）

```java
@FeignClient(name = "ai-service", path = "/internal/ai/questions")
public interface AiQuestionsClient {
    @PostMapping("/generate")
    ApiResponse<JsonNode> generateQuestionSet(@RequestBody QuestionGenCommand command);

    @PostMapping("/feedback")
    ApiResponse<JsonNode> feedback(@RequestBody FeedbackCommand command);

    record QuestionGenCommand(String userId, String requestId, JsonNode positionAnalysis,
                              JsonNode resumeProfile, Integer count, List<String> types) {
    }

    record FeedbackCommand(String userId, String recordId, JsonNode question,
                           String questionType, String userAnswer, String referenceAnswer) {
    }
}
```

- 消费方：question-service（Task 7/8）；实现方：ai-service `com.aiinterview.v2.ai.question.InternalAiQuestionController`（Task 10）。
- 响应约定：成功 `ApiResponse.ok(JsonNode)`，data 形状见第 6 节；AI 不可用/降级返回 `ApiResponse.failure(ApiError)`（HTTP 200、`success=false`，**不抛 5xx**），question-service 网关据此返回 `generated=false` 并退款。
- ai-service 的 pom 追加 `common-feign` 依赖（仅复用命令 record 类型，不加 Feign 扫描——question 包只被调用不调外部；计划②若需调用侧客户端再自行补 basePackages）。

### 3. question-service 服务与领域模型（Task 3）

- 服务名 `question-service`、端口 `8090`、schema `questions`、包 `com.aiinterview.v2.question`（子包 `entity/repository/service/web/dto`）。
- 表：`questions / practice_sessions / practice_records`（列定义见 Task 3 V1 迁移）。
- 枚举（`com.aiinterview.v2.question.entity`，全部 `@Enumerated(EnumType.STRING)` 落库）：
  - `QuestionType`：`CONCEPT / CODING / SYSTEM_DESIGN / PROJECT / BEHAVIOR`（含 `parseOrDefault(String, QuestionType)`）
  - `Difficulty`：`EASY / MEDIUM / HARD`（含 `parseOrDefault`）
  - `QuestionSource`：`MANUAL / AI_ADOPTED`
  - `QuestionStatus`：`DRAFT / PUBLISHED / DISABLED`（管理侧自由切换，无状态机限制；publish 幂等）
  - `PracticeSource`：`BANK_RECOMMEND / AI_GENERATED / MANUAL`
  - `PracticeSessionStatus`：`ONGOING / FINISHED`
  - `SelfRating`：`MASTERED / FUZZY / FAILED`（`parse(String)` 非法返回 null，由 Service 转 400）
- 实体：`Question`（`title/content/type/category/difficulty/tags(JSON 数组串)/referenceAnswer(Markdown)/source/status/publishedAt/createdBy`，工厂 `create/adopt`，方法 `update/publish/disable/applyTags/tagList`）、`PracticeSession`（`userId/source/contextJson(可空)/questionIds(JSON 数组串)/status/finishedAt`，工厂 `create`，方法 `finish/questionIdList`）、`PracticeRecord`（`sessionId/questionId(可空)/generatedQuestionJson(可空)/userAnswer/selfRating(可空)/aiFeedbackJson(可空)/answeredAt(可空)`，工厂 `forBankQuestion/forGeneratedQuestion`，方法 `answer/attachFeedback/applySelfRating/markAdopted/isAnswered`）。
- Repository：`QuestionRepository`（含 `JpaSpecificationExecutor` + `findByStatus`/`findByIdIn`/`countByStatus*`/聚合查询）、`PracticeSessionRepository`（`findByIdAndUserId`/`findByUserId` 分页/`findByUserIdOrderByCreatedAtDesc`）、`PracticeRecordRepository`（`findBySessionIdOrderByAnsweredAtAsc`/`findBySessionIdInOrderByAnsweredAtDesc`/`findByIdAndSessionId`/`countAnsweredByQuestionId()` 聚合/`findAllByUserId(userId)` 子查询）。

### 4. question-service 对外 API 全量清单（前缀 `ApiPaths.QUESTIONS = /api/v2/questions`，Task 4/5/7/8/9）

```
用户端（requireUserId）：
GET  /questions/recommend?positionId?&resumeId?&size?          → ApiResponse<List<QuestionView>>
GET  /questions/practice-sessions?status?&page=&size=          → ApiResponse<List<PracticeSessionView>>（不含 records）
POST /questions/practice-sessions                              → ApiResponse<PracticeSessionView>
GET  /questions/practice-sessions/{sessionId}                  → ApiResponse<PracticeSessionView>（含 records）
POST /questions/practice-sessions/{sessionId}/answers          → ApiResponse<AnswerResultView>
POST /questions/practice-sessions/{sessionId}/records/{recordId}/self-rating → ApiResponse<PracticeRecordView>
POST /questions/practice-sessions/{sessionId}/finish           → ApiResponse<PracticeSessionView>
POST /questions/practice-records/{recordId}/adopt              → ApiResponse<QuestionView>
GET  /questions/practice/review?source?&limit=                 → ApiResponse<ReviewView>
POST /questions/ai-generate                                    → ApiResponse<AiGenerateView>

管理端（requireAdmin）：
GET    /questions?status?&type?&category?&keyword?&page=&size= → ApiResponse<QuestionPageView>
POST   /questions                                              → ApiResponse<QuestionView>
GET    /questions/{id}                                         → ApiResponse<QuestionView>
PATCH  /questions/{id}                                         → ApiResponse<QuestionView>
DELETE /questions/{id}                                         → ApiResponse<Map<String,Object>>（{"ok":true}）
POST   /questions/{id}/publish                                 → ApiResponse<QuestionView>
POST   /questions/{id}/disable                                 → ApiResponse<QuestionView>
GET    /questions/stats                                        → ApiResponse<QuestionStatsView>
```

**请求/响应 JSON 形状（camelCase，计划⑤⑥按此渲染）：**

- `QuestionView`：
  ```json
  {
    "id": "…", "title": "什么是 HashMap", "content": "Markdown 题目描述",
    "type": "CONCEPT", "category": "后端开发", "difficulty": "MEDIUM",
    "tags": ["Java", "集合"], "referenceAnswer": "Markdown 或 null",
    "source": "MANUAL", "status": "PUBLISHED",
    "createdAt": "2026-12-15T00:00:00Z", "updatedAt": "…"
  }
  ```
  `referenceAnswer` 仅管理端与"已作答 record"组装时非 null；用户推荐/未作答 record 一律 null。
- 创建/更新命令 `QuestionCommand`：`{"title"(必填,≤200), "content"?, "type"?(CONCEPT/CODING/SYSTEM_DESIGN/PROJECT/BEHAVIOR), "category"?, "difficulty"?(EASY/MEDIUM/HARD), "tags"?: [string], "referenceAnswer"?, "status"?("DRAFT"/"PUBLISHED"，非法值 400 INVALID_STATUS)}`；PATCH 全字段可选（null = 不改）。
- `QuestionPageView`：`{"items": [QuestionView…], "total": 0, "page": 0, "size": 20}`。
- `QuestionStatsView`：`{"total": 0, "draft": 0, "published": 0, "disabled": 0, "byType": {"CONCEPT": 3}, "byCategory": {"后端开发": 5}}`。
- `PracticeSessionView`：`{"id","source","status","context"(对象或 null，见下),"createdAt","finishedAt"(null 直至结束),"records"(仅 detail/创建响应携带，list 为 null)}`。
  - `context`（溯源，由 `contextJson` 解析）：`{"positionId": "…", "resumeId": "…", "requestId": "…", "count": 5, "types": ["CODING"]}`——键按实际传入项输出。
  - `PracticeRecordView`：
    ```json
    {
      "id": "…", "sessionId": "…", "questionId": "…" 或 null,
      "generatedQuestion": {"title","content","type","difficulty","tags","referenceAnswer"} 或 null,
      "title": "…", "content": "…", "type": "CODING", "difficulty": "HARD", "tags": ["…"],
      "referenceAnswer": "Markdown 或 null（未作答不下发）",
      "userAnswer": "…", "selfRating": "MASTERED|FUZZY|FAILED|null",
      "aiFeedback": {…第 6 节 feedback 对象…} 或 null,
      "answered": true, "answeredAt": "…" 或 null, "adopted": false
    }
    ```
    题面字段组装规则：题库题取 Question 实体；AI 题从 `generatedQuestionJson` 宽容提取。`generatedQuestion` 原样返回原始题 JSON（溯源展示用）。
- `POST /questions/practice-sessions` 请求：`{"source"?("BANK_RECOMMEND"/"MANUAL"，缺省 BANK_RECOMMEND), "positionId"?, "resumeId"?, "questionIds"?(MANUAL 必填), "size"?(推荐题数，1~20 缺省 10)}`；`AI_GENERATED` 禁止从此端点创建（400 `INVALID_SOURCE`）。MANUAL 的 `questionIds` 必须全为 PUBLISHED，否则 400 `QUESTION_NOT_PRACTICABLE`。
- `POST …/answers` 请求：`{"recordId"(必填), "userAnswer"(必填非空), "requestId"?}`；响应 `AnswerResultView`：`{"record": PracticeRecordView, "feedbackGenerated": true, "error": null}`。会话已结束 409 `SESSION_FINISHED`；record 已作答 409 `RECORD_ANSWERED`；record 不属于该会话或会话不属于当前用户 404 `SESSION_NOT_FOUND`/`RECORD_NOT_FOUND`。
- `POST …/self-rating` 请求：`{"selfRating": "MASTERED|FUZZY|FAILED"}`，非法值 400 `INVALID_SELF_RATING`。
- `POST /questions/ai-generate` 请求：`{"positionId"?, "resumeId"?, "count"?(1~10 缺省 5), "types"?(["CODING"…]), "requestId"?}`；响应 `AiGenerateView`：`{"generated": true, "sessionId": "…", "records": [PracticeRecordView…], "error": null}`；失败 `{"generated": false, "sessionId": null, "records": [], "error": "AI 服务暂不可用，可稍后重试"}`（配额已退）。
- `GET /questions/practice/review` 响应 `ReviewView`：
  ```json
  {
    "wrongRecords": [PracticeRecordView…（FUZZY/FAILED，answeredAt 倒序，默认 50 条）],
    "categoryAccuracy": [{"category": "后端开发", "total": 12, "mastered": 8, "accuracy": 0.67}],
    "sourceBreakdown": [{"source": "AI_GENERATED", "total": 10, "mastered": 4, "fuzzy": 3, "failed": 3}],
    "weakTags": [{"tag": "Redis", "count": 4}]（错题标签频次 top 5）
  }
  ```
  统计口径：`categoryAccuracy` 仅统计题库题且已自评的 record（total=已自评数，mastered=MASTERED 数，accuracy 两位小数）；`sourceBreakdown` 按 record 所属会话的 source 聚合全部已自评 record；`source` 查询参数过滤（BANK_RECOMMEND/AI_GENERATED/MANUAL）。

### 5. question-service 内部接口（Task 4，供 admin-service Feign 消费，InternalAuthFilter 保护）

```
GET    /internal/questions?status?&type?&category?&keyword?&page=&size=
POST   /internal/questions
GET    /internal/questions/{id}
PATCH  /internal/questions/{id}
DELETE /internal/questions/{id}
POST   /internal/questions/{id}/publish
POST   /internal/questions/{id}/disable
GET    /internal/questions/stats
```

请求/响应形状与对外管理端完全一致（同一 `QuestionAdminService`），仅鉴权方式不同（X-Internal-Token，无 UserContext）。

### 6. ai-service 内部端点与 AI 输出 JSON schema（Task 10）

```
POST /internal/ai/questions/generate   body = AiQuestionsClient.QuestionGenCommand
POST /internal/ai/questions/feedback   body = AiQuestionsClient.FeedbackCommand
```

- **题组 schema（AiQuestionGenAgent 成功输出，`data` 节点）**——计划④ `generate_question_set` 工具与计划⑤刷题页渲染的合同：
  ```json
  {
    "generated": true,
    "questions": [
      {
        "title": "string（≤60 字题干标题）",
        "content": "string（Markdown 完整题目描述与作答要求）",
        "type": "CONCEPT | CODING | SYSTEM_DESIGN | PROJECT | BEHAVIOR",
        "difficulty": "EASY | MEDIUM | HARD",
        "tags": ["string（技能/知识点标签）"],
        "referenceAnswer": "string（Markdown 参考答案要点）"
      }
    ]
  }
  ```
  归一化规则（Agent 内实现，调用方可按此容错）：`type` 非法 → `CONCEPT`；`difficulty` 非法 → `MEDIUM`；`tags` 非数组 → `[]`；`title` 缺失 → 取 `content` 前 60 字；`content` 缺失 → 丢弃该题；题数截断到 `count`（1~10，缺省 5）；`questions` 为空 → 按 `generated=false` 失败返回。
- **批改 schema（AnswerFeedbackAgent 成功输出，`data` 节点）**——计划⑤批改卡片与计划④复盘引用的合同：
  ```json
  {
    "generated": true,
    "feedback": {
      "score": 0,
      "verdict": "GOOD | PARTIAL | POOR",
      "strengths": ["string（答得好的点）"],
      "gaps": ["string（遗漏/错误点）"],
      "referenceComparison": "string（Markdown，与参考答案逐点对照）",
      "suggestions": ["string（改进建议）"],
      "keyPoints": ["string（参考答案要点，未提供参考答案时 AI 自拟）"]
    }
  }
  ```
  归一化规则：`score` 非 0~100 整数 → clamp；`verdict` 非法 → `PARTIAL`；数组缺失 → `[]`；文本缺失 → `""`。
- **失败/降级**：无 `AI_API_KEY`、模型调用失败、JSON 提取失败时返回 `ApiResponse.failure(ApiError(code, message))`（HTTP 200 不抛 5xx），code ∈ `AI_UNAVAILABLE / AI_GENERATION_FAILED / AI_PARSE_FAILED / EMPTY_INPUT`；**不返回** `{"generated":false}` data 节点（失败语义走 ApiResponse.failure，question-service 网关统一翻译为 `generated=false`）。

### 7. 部署、路由与管理端（Task 11/12）

- api-gateway 新增路由 `question-service`：`Path=/api/v2/questions/**` → `lb://question-service`（插在 career-service 路由之后）。
- compose 新增服务 `question-service`，端口 `8090`（8080-8089 已占用），无 MinIO/对象存储依赖；gateway `depends_on` 追加 question-service。
- admin-service 新增 `QuestionAdminClient`（`@FeignClient(name="question-service", path="/internal/questions")`，返回 `ApiResponse<JsonNode>` 全量透传）与管理端点：`GET/POST /api/v2/admin/questions`、`GET/PATCH/DELETE /api/v2/admin/questions/{id}`、`POST /api/v2/admin/questions/{id}/publish|disable`、`GET /api/v2/admin/questions/stats`（全部 `UserContext.requireAdmin()`，下游不可用时异常冒泡由 GlobalExceptionHandler 兜底，对齐现有 users 端点风格）。

---

### Task 1: common 追加 QuotaKeys.AI_QUESTION_GEN 配额 key

**Files:**
- Modify: `springcloud-v2/services/common/src/main/java/com/aiinterview/v2/common/quota/QuotaKeys.java`
- Modify: `springcloud-v2/services/common/src/test/java/com/aiinterview/v2/common/quota/QuotaKeysTest.java`

**Interfaces:**
- Consumes: 计划① Task 1 创建的 `QuotaKeys`（RESUME_PARSE/OFFER_COMPARE/ONBOARDING_PLAN 三项版本）。
- Produces（跨计划合同）:
  - `QuotaKeys.AI_QUESTION_GEN = "aiQuestionGen"`（Task 7 生题扣减、Task 8 ai-generate 消费、计划④智能体工具确认卡片引用）。
  - `QuotaKeys.ALL` 扩为 4 项——user-service `QuotaService.aiDebit/aiRefund` 与 Task 8 校验均引用 `ALL`，**无需改 user-service 代码**。

- [ ] **Step 1: 编写失败测试（整文件替换计划①版本）**

替换 `springcloud-v2/services/common/src/test/java/com/aiinterview/v2/common/quota/QuotaKeysTest.java` 全部内容：

```java
package com.aiinterview.v2.common.quota;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QuotaKeysTest {

    @Test
    void 四个配额key的值与规格一致() {
        assertThat(QuotaKeys.RESUME_PARSE).isEqualTo("resumeParse");
        assertThat(QuotaKeys.OFFER_COMPARE).isEqualTo("offerCompare");
        assertThat(QuotaKeys.ONBOARDING_PLAN).isEqualTo("onboardingPlan");
        assertThat(QuotaKeys.AI_QUESTION_GEN).isEqualTo("aiQuestionGen");
    }

    @Test
    void all集合恰好包含四个key() {
        assertThat(QuotaKeys.ALL).containsExactlyInAnyOrder(
                "resumeParse", "offerCompare", "onboardingPlan", "aiQuestionGen");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl common test -Dtest=QuotaKeysTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 变量 AI_QUESTION_GEN`。

- [ ] **Step 3: 实现 QuotaKeys（整文件替换计划①版本）**

```java
package com.aiinterview.v2.common.quota;

import java.util.Set;

/**
 * AI 动作配额项 key（跨服务合同）：career-service / question-service 等服务经 user-service
 * 幂等扣减时携带。语义为"每次 AI 动作扣 1 次 credit"，key 仅用于流水记录与后台统计，不设独立余额池。
 */
public final class QuotaKeys {

    /** 简历 AI 解析（上传触发 / 手动重试）。 */
    public static final String RESUME_PARSE = "resumeParse";
    /** 多 Offer 对比。 */
    public static final String OFFER_COMPARE = "offerCompare";
    /** Offer 接受后自动生成入职计划。 */
    public static final String ONBOARDING_PLAN = "onboardingPlan";
    /** AI 生题（question-service POST /questions/ai-generate）。 */
    public static final String AI_QUESTION_GEN = "aiQuestionGen";

    /** 全部合法 key；服务端据此校验未知 key（新增 key 只需在此追加一行）。 */
    public static final Set<String> ALL = Set.of(RESUME_PARSE, OFFER_COMPARE, ONBOARDING_PLAN, AI_QUESTION_GEN);

    private QuotaKeys() {
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl common test`（cwd: `springcloud-v2`）
Expected: `Tests run: 4, Failures: 0, Errors: 0`（含 ApiPathsTest 与原有 common 测试）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/common; git commit -m "feat(common): QuotaKeys 追加 AI 生题配额 key aiQuestionGen"
```

---

### Task 2: common-feign 新增 AiQuestionsClient

**Files:**
- Create: `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/AiQuestionsClient.java`
- Modify: `springcloud-v2/services/common-feign/src/test/java/com/aiinterview/v2/common/feign/client/InternalClientsContractTest.java`

**Interfaces:**
- Consumes: common 模块 `ApiResponse`；计划① `InternalClientsContractTest`（契约锁定测试）。
- Produces（跨计划合同）:
  - `AiQuestionsClient.generateQuestionSet(QuestionGenCommand)` / `feedback(FeedbackCommand)` → **计划③ Task 10 必须实现的 ai-service 内部契约**（`/internal/ai/questions/{generate,feedback}`，返回 `ApiResponse<JsonNode>`）；Task 7 批改与 Task 8 生题在 question-service 侧消费。
  - 关键约定：ai-service 的 pom 需追加 `common-feign` 依赖以复用命令 record（Task 10）；ai-service 主类的 Feign 扫描由计划②负责（question 包只被调用、不调外部）。

- [ ] **Step 1: 编写失败测试（契约存在性）**

在 `InternalClientsContractTest.java` 的 `aiCareerClient契约()` 测试方法之后追加：

```java
    @Test
    void aiQuestionsClient契约() {
        FeignClient annotation = AiQuestionsClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("ai-service");
        assertThat(annotation.path()).isEqualTo("/internal/ai/questions");
        assertThat(methodNames(AiQuestionsClient.class)).containsExactly("generateQuestionSet", "feedback");
    }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl common-feign test -Dtest=InternalClientsContractTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: AiQuestionsClient`。

- [ ] **Step 3: 实现 AiQuestionsClient**

创建 `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/AiQuestionsClient.java`：

```java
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
 */
@FeignClient(name = "ai-service", path = "/internal/ai/questions")
public interface AiQuestionsClient {

    /** 生题：positionAnalysis / resumeProfile 可空（无关联职位或简历时按通用方向出题）。 */
    @PostMapping("/generate")
    ApiResponse<JsonNode> generateQuestionSet(@RequestBody QuestionGenCommand command);

    /** 批改：question 为题面 JSON 对象（题库题或 AI 题归一化形态）；referenceAnswer 可空。 */
    @PostMapping("/feedback")
    ApiResponse<JsonNode> feedback(@RequestBody FeedbackCommand command);

    /** count 期望题数（1~10，缺省 5）；types 期望题型（空数组或 null = 由模型自由搭配）。 */
    record QuestionGenCommand(String userId, String requestId, JsonNode positionAnalysis,
                              JsonNode resumeProfile, Integer count, List<String> types) {
    }

    /** questionType 为题面 type（CONCEPT/CODING/SYSTEM_DESIGN/PROJECT/BEHAVIOR），可空。 */
    record FeedbackCommand(String userId, String recordId, JsonNode question,
                           String questionType, String userAnswer, String referenceAnswer) {
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl common-feign test`（cwd: `springcloud-v2`）
Expected: `Tests run: 6, Failures: 0, Errors: 0`（原 5 用例 + 新 1 用例）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/common-feign; git commit -m "feat(common-feign): 新增 ai-service 题组生成与作答批改内部契约 AiQuestionsClient"
```

---

### Task 3: question-service 骨架（pom / 配置 / 主类 / Flyway / 枚举 / 实体 / Repository / 聚合注册）

**Files:**
- Create: `springcloud-v2/services/question-service/pom.xml`
- Create: `springcloud-v2/services/question-service/src/main/resources/application.yml`
- Create: `springcloud-v2/services/question-service/src/main/resources/db/migration/V1__init_questions.sql`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/QuestionServiceApplication.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/QuestionType.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/Difficulty.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/QuestionSource.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/QuestionStatus.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/PracticeSource.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/PracticeSessionStatus.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/SelfRating.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/Question.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/PracticeSession.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/entity/PracticeRecord.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/repository/QuestionRepository.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/repository/QuestionSpecs.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/repository/PracticeSessionRepository.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/repository/PracticeRecordRepository.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/entity/QuestionDomainTest.java`
- Modify: `springcloud-v2/services/pom.xml`（modules 追加 question-service）

**Interfaces:**
- Consumes: 父 POM `v2-services`（Spring Boot 3.5.11 / Java 21 / loadbalancer / surefire）；common-web 自动装配（TraceId/InternalAuth/Identity 过滤器 + GlobalExceptionHandler）；common-feign。
- Produces（跨计划合同）:
  - 服务名 `question-service`、端口 `8090`、schema `questions`（Task 11 gateway/compose 引用）。
  - 7 个枚举与 3 个实体（Task 4-9 的 Service/Controller、计划④⑤⑥消费其 View）。
  - `Question.adopt(...)` 工厂：AI 采纳入库唯一入口（`source=AI_ADOPTED`、`status=PUBLISHED`、`difficulty=MEDIUM`、`category=""`）。
  - `PracticeRecord.forGeneratedQuestion(id, sessionId, questionJson)`：AI 题持久化唯一入口（不入 Question 表）。
  - 3 个 Repository 及 `QuestionSpecs.withFilters(status, type, category, keyword)`（Task 4 管理列表消费）。

- [ ] **Step 1: 创建 pom.xml 并注册聚合模块**

创建 `springcloud-v2/services/question-service/pom.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent><groupId>com.aiinterview.v2</groupId><artifactId>v2-services</artifactId><version>2.0.0-SNAPSHOT</version></parent>
  <artifactId>question-service</artifactId>
  <name>question-service</name>
  <description>题库与刷题：题目管理、推荐、刷题会话、AI 生题批改与复盘统计</description>
  <dependencies>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-web</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-validation</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-actuator</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-data-jpa</artifactId></dependency>
    <dependency><groupId>org.springframework.cloud</groupId><artifactId>spring-cloud-starter-openfeign</artifactId></dependency>
    <dependency><groupId>com.alibaba.cloud</groupId><artifactId>spring-cloud-starter-alibaba-nacos-discovery</artifactId></dependency>
    <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-core</artifactId></dependency>
    <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-database-postgresql</artifactId></dependency>
    <dependency><groupId>org.postgresql</groupId><artifactId>postgresql</artifactId><scope>runtime</scope></dependency>
    <dependency><groupId>com.aiinterview.v2</groupId><artifactId>common</artifactId><version>${project.version}</version></dependency>
    <dependency><groupId>com.aiinterview.v2</groupId><artifactId>common-web</artifactId><version>${project.version}</version></dependency>
    <dependency><groupId>com.aiinterview.v2</groupId><artifactId>common-feign</artifactId><version>${project.version}</version></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
    <dependency><groupId>com.h2database</groupId><artifactId>h2</artifactId><scope>test</scope></dependency>
  </dependencies>
  <build><plugins><plugin><groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId></plugin></plugins></build>
</project>
```

修改 `springcloud-v2/services/pom.xml`：`<modules>` 中 `<module>career-service</module>` 之后追加一行：

```xml
    <module>question-service</module>
```

- [ ] **Step 2: 编写失败测试（领域工厂与不变式）**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/entity/QuestionDomainTest.java`：

```java
package com.aiinterview.v2.question.entity;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QuestionDomainTest {

    @Test
    void 手动创建题目默认草稿状态与宽容解析() {
        Question question = Question.create("q-1", "admin-1", "什么是 HashMap", "描述底层结构",
                QuestionType.parseOrDefault("CODING", QuestionType.CONCEPT), "后端开发",
                Difficulty.parseOrDefault("HARD", Difficulty.MEDIUM),
                List.of("Java", "集合"), "数组+链表+红黑树", QuestionStatus.PUBLISHED);

        assertThat(question.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(question.getPublishedAt()).isNotNull();
        assertThat(question.getSource()).isEqualTo(QuestionSource.MANUAL);
        assertThat(question.tagList()).containsExactly("Java", "集合");
        assertThat(QuestionType.parseOrDefault("WRONG", QuestionType.CONCEPT)).isEqualTo(QuestionType.CONCEPT);
        assertThat(Difficulty.parseOrDefault(null, Difficulty.MEDIUM)).isEqualTo(Difficulty.MEDIUM);
    }

    @Test
    void 发布与下架幂等且记录发布时间() {
        Question question = Question.create("q-1", "admin-1", "t", "", QuestionType.CONCEPT,
                "", Difficulty.MEDIUM, List.of(), "", QuestionStatus.DRAFT);
        question.publish();
        var first = question.getPublishedAt();
        question.publish();
        assertThat(question.getPublishedAt()).isEqualTo(first);
        question.disable();
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.DISABLED);
        question.disable();
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.DISABLED);
    }

    @Test
    void ai采纳工厂直接发布并标记来源() {
        Question adopted = Question.adopt("q-2", "u-1", "AI 生成的题", "内容",
                QuestionType.CODING, List.of("Redis"), "要点");

        assertThat(adopted.getSource()).isEqualTo(QuestionSource.AI_ADOPTED);
        assertThat(adopted.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(adopted.getCreatedBy()).isEqualTo("u-1");
        assertThat(adopted.getDifficulty()).isEqualTo(Difficulty.MEDIUM);
        assertThat(adopted.getCategory()).isEmpty();
    }

    @Test
    void 会话创建与结束状态机() {
        PracticeSession session = PracticeSession.create("s-1", "u-1", PracticeSource.AI_GENERATED,
                "{\"requestId\":\"r1\"}", List.of());
        assertThat(session.getStatus()).isEqualTo(PracticeSessionStatus.ONGOING);
        assertThat(session.getFinishedAt()).isNull();
        assertThat(session.questionIdList()).isEmpty();

        session.finish();
        assertThat(session.getStatus()).isEqualTo(PracticeSessionStatus.FINISHED);
        assertThat(session.getFinishedAt()).isNotNull();
        session.finish();
        assertThat(session.getFinishedAt()).isNotNull();
    }

    @Test
    void 作答记录只允许作答一次且采纳回写幂等标记() {
        PracticeRecord record = PracticeRecord.forGeneratedQuestion("r-1", "s-1",
                "{\"title\":\"AI 题\",\"type\":\"CODING\",\"tags\":[\"Redis\"]}");

        assertThat(record.isAnswered()).isFalse();
        assertThat(record.getQuestionId()).isNull();
        record.answer("我的作答");
        assertThat(record.isAnswered()).isTrue();
        assertThat(record.getAnsweredAt()).isNotNull();

        record.applySelfRating(SelfRating.parse("FUZZY"));
        assertThat(record.getSelfRating()).isEqualTo(SelfRating.FUZZY);
        assertThat(SelfRating.parse("WRONG")).isNull();

        record.markAdopted("q-9");
        assertThat(record.isAdopted()).isTrue();

        PracticeRecord bankRecord = PracticeRecord.forBankQuestion("r-2", "s-1", "q-1");
        assertThat(bankRecord.isAdopted()).isFalse();
    }
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl question-service test -Dtest=QuestionDomainTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 Question`（聚合模块已注册，模块可解析）。

- [ ] **Step 4: 实现 application.yml 与主类**

创建 `springcloud-v2/services/question-service/src/main/resources/application.yml`：

```yaml
spring:
  application:
    name: question-service
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:5432/aiinterview}
    username: ${DB_USERNAME:postgres}
    password: ${DB_PASSWORD:postgres}
    hikari:
      maximum-pool-size: 10
  jpa:
    open-in-view: false
    hibernate:
      ddl-auto: validate
    properties:
      hibernate:
        default_schema: questions
        jdbc:
          time_zone: Asia/Shanghai
  flyway:
    enabled: true
    create-schemas: true
    schemas: questions
    locations: classpath:db/migration
  cloud:
    nacos:
      discovery:
        server-addr: ${NACOS_SERVER_ADDR:localhost:8848}
        username: ${NACOS_USERNAME:nacos}
        password: ${NACOS_PASSWORD:nacos}
    openfeign:
      client:
        config:
          default:
            connect-timeout: 3000
            read-timeout: 30000
server:
  port: ${SERVER_PORT:8090}
ai:
  security:
    jwt-secret: ${JWT_SECRET:dev-only-secret-change-me-please}
    jwt-ttl: ${JWT_TTL:12h}
    gateway-secret: ${GATEWAY_SECRET:dev-only-secret-change-me-please}
    internal-token: ${INTERNAL_TOKEN:dev-only-secret-change-me-please}
management:
  endpoints:
    web:
      exposure:
        include: health,info
  endpoint:
    health:
      probes:
        enabled: true
logging:
  pattern:
    level: "%5p [${spring.application.name:},%X{traceId:-}]"
```

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/QuestionServiceApplication.java`：

```java
package com.aiinterview.v2.question;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 题库与刷题服务。common-feign 的内部客户端位于 com.aiinterview.v2.common.feign 包，
 * 默认组件扫描覆盖不到，必须显式加入 basePackages。
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableFeignClients(basePackages = {"com.aiinterview.v2.question", "com.aiinterview.v2.common.feign"})
public class QuestionServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(QuestionServiceApplication.class, args);
    }
}
```

- [ ] **Step 5: 实现 Flyway 迁移 V1__init_questions.sql**

创建 `springcloud-v2/services/question-service/src/main/resources/db/migration/V1__init_questions.sql`：

```sql
-- 题库与刷题领域模型（schema: questions，由 flyway.create-schemas 自动创建）

create table questions (
    id varchar(36) primary key,
    title varchar(255) not null,
    content text not null default '',
    type varchar(32) not null default 'CONCEPT',
    category varchar(64) not null default '',
    difficulty varchar(16) not null default 'MEDIUM',
    tags text not null default '[]',
    reference_answer text not null default '',
    source varchar(16) not null default 'MANUAL',
    status varchar(16) not null default 'DRAFT',
    published_at timestamp with time zone,
    created_by varchar(36) not null default '',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    version bigint not null default 0
);
create index idx_questions_status_created on questions (status, created_at desc);
create index idx_questions_category on questions (category);
create index idx_questions_type on questions (type);

create table practice_sessions (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    source varchar(16) not null default 'BANK_RECOMMEND',
    context_json text,
    question_ids text not null default '[]',
    status varchar(16) not null default 'ONGOING',
    created_at timestamp with time zone not null,
    finished_at timestamp with time zone,
    version bigint not null default 0
);
create index idx_practice_sessions_user_created on practice_sessions (user_id, created_at desc);

create table practice_records (
    id varchar(36) primary key,
    session_id varchar(36) not null,
    question_id varchar(36),
    generated_question_json text,
    user_answer text not null default '',
    self_rating varchar(16),
    ai_feedback_json text,
    answered_at timestamp with time zone,
    version bigint not null default 0
);
create index idx_practice_records_session on practice_records (session_id, answered_at);
create index idx_practice_records_question on practice_records (question_id);
```

- [ ] **Step 6: 实现 7 个枚举**

创建 `QuestionType.java`：

```java
package com.aiinterview.v2.question.entity;

/** 题目类型。AI 输出非法值时按 parseOrDefault 宽容归一为 CONCEPT。 */
public enum QuestionType {
    CONCEPT, CODING, SYSTEM_DESIGN, PROJECT, BEHAVIOR;

    public static QuestionType parseOrDefault(String value, QuestionType fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
```

创建 `Difficulty.java`：

```java
package com.aiinterview.v2.question.entity;

/** 难度。AI 输出非法值时按 parseOrDefault 宽容归一为 MEDIUM。 */
public enum Difficulty {
    EASY, MEDIUM, HARD;

    public static Difficulty parseOrDefault(String value, Difficulty fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
```

创建 `QuestionSource.java`：

```java
package com.aiinterview.v2.question.entity;

/** 题目来源：MANUAL 后台人工录入；AI_ADOPTED 用户采纳入库的 AI 题。 */
public enum QuestionSource {
    MANUAL, AI_ADOPTED
}
```

创建 `QuestionStatus.java`：

```java
package com.aiinterview.v2.question.entity;

/**
 * 题目状态：仅 PUBLISHED 会被推荐与刷题会话使用；管理侧可在三种状态间自由切换，无状态机限制。
 */
public enum QuestionStatus {
    DRAFT, PUBLISHED, DISABLED
}
```

创建 `PracticeSource.java`：

```java
package com.aiinterview.v2.question.entity;

/** 刷题会话来源。AI_GENERATED 只能由 /questions/ai-generate 创建。 */
public enum PracticeSource {
    BANK_RECOMMEND, AI_GENERATED, MANUAL;

    public static PracticeSource parseOrDefault(String value, PracticeSource fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
```

创建 `PracticeSessionStatus.java`：

```java
package com.aiinterview.v2.question.entity;

/** 刷题会话状态：ONGOING 可继续作答；FINISHED 后作答返回 409（finish 幂等）。 */
public enum PracticeSessionStatus {
    ONGOING, FINISHED
}
```

创建 `SelfRating.java`：

```java
package com.aiinterview.v2.question.entity;

/** 用户自评：MASTERED 掌握 / FUZZY 模糊 / FAILED 失败（后两者进错题本）。 */
public enum SelfRating {
    MASTERED, FUZZY, FAILED;

    /** 严格解析：非法值返回 null，由 Service 层转 400 INVALID_SELF_RATING。 */
    public static SelfRating parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
```

- [ ] **Step 7: 实现 3 个实体**

创建 `Question.java`：

```java
package com.aiinterview.v2.question.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 题库题目。仅 PUBLISHED 会被推荐与刷题会话使用；tags 以 JSON 数组字符串存储（如 ["Java","并发"]）。
 * AI 生成的题不进本表，用户采纳入库（adopt 工厂）后以 AI_ADOPTED 来源落地。
 */
@Entity
@Table(name = "questions")
public class Question {

    private static final ObjectMapper TAGS_MAPPER = new ObjectMapper();

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String content = "";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private QuestionType type = QuestionType.CONCEPT;

    @Column(nullable = false, length = 64)
    private String category = "";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Difficulty difficulty = Difficulty.MEDIUM;

    @Column(nullable = false, columnDefinition = "text")
    private String tags = "[]";

    @Column(name = "reference_answer", nullable = false, columnDefinition = "text")
    private String referenceAnswer = "";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private QuestionSource source = QuestionSource.MANUAL;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private QuestionStatus status = QuestionStatus.DRAFT;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "created_by", nullable = false, length = 36)
    private String createdBy = "";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected Question() {
    }

    public static Question create(String id, String createdBy, String title, String content,
                                  QuestionType type, String category, Difficulty difficulty,
                                  List<String> tags, String referenceAnswer, QuestionStatus status) {
        Question question = new Question();
        Instant now = Instant.now();
        question.id = id;
        question.createdBy = createdBy == null ? "" : createdBy;
        question.title = title;
        question.content = content == null ? "" : content;
        question.type = type == null ? QuestionType.CONCEPT : type;
        question.category = category == null ? "" : category.trim();
        question.difficulty = difficulty == null ? Difficulty.MEDIUM : difficulty;
        question.referenceAnswer = referenceAnswer == null ? "" : referenceAnswer;
        question.status = status == null ? QuestionStatus.DRAFT : status;
        question.createdAt = now;
        question.updatedAt = now;
        question.applyTags(tags);
        if (question.status == QuestionStatus.PUBLISHED) {
            question.publishedAt = now;
        }
        return question;
    }

    /** AI 采纳入库：source=AI_ADOPTED，直接 PUBLISHED 使其可被推荐刷到；分类与难度由后台编辑完善。 */
    public static Question adopt(String id, String userId, String title, String content,
                                 QuestionType type, List<String> tags, String referenceAnswer) {
        Question question = create(id, userId, title, content, type, "", Difficulty.MEDIUM,
                tags, referenceAnswer, QuestionStatus.PUBLISHED);
        question.source = QuestionSource.AI_ADOPTED;
        return question;
    }

    public void update(String title, String content, QuestionType type, String category,
                       Difficulty difficulty, List<String> tags, String referenceAnswer) {
        if (title != null && !title.isBlank()) {
            this.title = title.trim();
        }
        if (content != null) {
            this.content = content;
        }
        if (type != null) {
            this.type = type;
        }
        if (category != null) {
            this.category = category.trim();
        }
        if (difficulty != null) {
            this.difficulty = difficulty;
        }
        if (tags != null) {
            applyTags(tags);
        }
        if (referenceAnswer != null) {
            this.referenceAnswer = referenceAnswer;
        }
        this.updatedAt = Instant.now();
    }

    /** 发布幂等：首次发布记录 publishedAt，供全局热门兜底排序。 */
    public void publish() {
        this.status = QuestionStatus.PUBLISHED;
        if (this.publishedAt == null) {
            this.publishedAt = Instant.now();
        }
        this.updatedAt = Instant.now();
    }

    public void disable() {
        this.status = QuestionStatus.DISABLED;
        this.updatedAt = Instant.now();
    }

    public void applyTags(List<String> tagList) {
        try {
            this.tags = TAGS_MAPPER.writeValueAsString(tagList == null ? List.of() : tagList);
        } catch (Exception e) {
            this.tags = "[]";
        }
    }

    public List<String> tagList() {
        try {
            JsonNode node = TAGS_MAPPER.readTree(tags == null || tags.isBlank() ? "[]" : tags);
            List<String> result = new ArrayList<>();
            if (node.isArray()) {
                node.forEach(item -> result.add(item.asText("")));
            }
            return result.stream().filter(t -> !t.isBlank()).toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getContent() {
        return content;
    }

    public QuestionType getType() {
        return type;
    }

    public String getCategory() {
        return category;
    }

    public Difficulty getDifficulty() {
        return difficulty;
    }

    public String getReferenceAnswer() {
        return referenceAnswer;
    }

    public QuestionSource getSource() {
        return source;
    }

    public QuestionStatus getStatus() {
        return status;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
```

创建 `PracticeSession.java`：

```java
package com.aiinterview.v2.question.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 一次刷题会话。source=BANK_RECOMMEND/MANUAL 由用户端点创建（预创建题库题 record），
 * source=AI_GENERATED 仅由 /questions/ai-generate 创建（预创建 AI 题 record，题目存 PracticeRecord）。
 * contextJson 为溯源对象（positionId/resumeId/requestId/count/types 等实际传入项）。
 */
@Entity
@Table(name = "practice_sessions")
public class PracticeSession {

    private static final ObjectMapper IDS_MAPPER = new ObjectMapper();

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PracticeSource source = PracticeSource.BANK_RECOMMEND;

    @Column(name = "context_json", columnDefinition = "text")
    private String contextJson;

    @Column(name = "question_ids", nullable = false, columnDefinition = "text")
    private String questionIds = "[]";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PracticeSessionStatus status = PracticeSessionStatus.ONGOING;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected PracticeSession() {
    }

    public static PracticeSession create(String id, String userId, PracticeSource source,
                                         String contextJson, List<String> questionIds) {
        PracticeSession session = new PracticeSession();
        session.id = id;
        session.userId = userId;
        session.source = source == null ? PracticeSource.BANK_RECOMMEND : source;
        session.contextJson = contextJson == null || contextJson.isBlank() ? null : contextJson;
        session.createdAt = Instant.now();
        session.applyQuestionIds(questionIds);
        return session;
    }

    /** 结束幂等：已 FINISHED 再调用不变更 finishedAt。 */
    public void finish() {
        if (this.status == PracticeSessionStatus.FINISHED) {
            return;
        }
        this.status = PracticeSessionStatus.FINISHED;
        this.finishedAt = Instant.now();
    }

    public boolean isOngoing() {
        return this.status == PracticeSessionStatus.ONGOING;
    }

    public void applyQuestionIds(List<String> ids) {
        try {
            this.questionIds = IDS_MAPPER.writeValueAsString(ids == null ? List.of() : ids);
        } catch (Exception e) {
            this.questionIds = "[]";
        }
    }

    public List<String> questionIdList() {
        try {
            JsonNode node = IDS_MAPPER.readTree(questionIds == null || questionIds.isBlank() ? "[]" : questionIds);
            List<String> result = new ArrayList<>();
            if (node.isArray()) {
                node.forEach(item -> result.add(item.asText("")));
            }
            return result.stream().filter(t -> !t.isBlank()).toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public PracticeSource getSource() {
        return source;
    }

    public String getContextJson() {
        return contextJson;
    }

    public PracticeSessionStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }
}
```

创建 `PracticeRecord.java`：

```java
package com.aiinterview.v2.question.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * 单题作答记录，会话创建时按题预创建：题库题挂 questionId、AI 题挂 generatedQuestionJson（原始题 JSON）。
 * AI 批改产出存 aiFeedbackJson（可空，失败不阻塞作答落库）；采纳回写 questionId 后即为"已采纳"标记。
 */
@Entity
@Table(name = "practice_records")
public class PracticeRecord {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "session_id", nullable = false, length = 36)
    private String sessionId;

    @Column(name = "question_id", length = 36)
    private String questionId;

    @Column(name = "generated_question_json", columnDefinition = "text")
    private String generatedQuestionJson;

    @Column(name = "user_answer", nullable = false, columnDefinition = "text")
    private String userAnswer = "";

    @Enumerated(EnumType.STRING)
    @Column(name = "self_rating", length = 16)
    private SelfRating selfRating;

    @Column(name = "ai_feedback_json", columnDefinition = "text")
    private String aiFeedbackJson;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected PracticeRecord() {
    }

    public static PracticeRecord forBankQuestion(String id, String sessionId, String questionId) {
        PracticeRecord record = new PracticeRecord();
        record.id = id;
        record.sessionId = sessionId;
        record.questionId = questionId;
        return record;
    }

    public static PracticeRecord forGeneratedQuestion(String id, String sessionId, String questionJson) {
        PracticeRecord record = new PracticeRecord();
        record.id = id;
        record.sessionId = sessionId;
        record.generatedQuestionJson = questionJson == null || questionJson.isBlank() ? null : questionJson;
        return record;
    }

    /** 作答只允许一次（重复提交由 Service 层以 409 RECORD_ANSWERED 拦截，此处为最后防线）。 */
    public void answer(String userAnswer) {
        if (isAnswered()) {
            return;
        }
        this.userAnswer = userAnswer == null ? "" : userAnswer;
        this.answeredAt = Instant.now();
    }

    public void attachFeedback(String feedbackJson) {
        this.aiFeedbackJson = feedbackJson;
    }

    public void applySelfRating(SelfRating rating) {
        this.selfRating = rating;
    }

    /** 采纳回写：AI 题 record 持有 questionId 即已采纳（幂等标记）。 */
    public void markAdopted(String questionId) {
        this.questionId = questionId;
    }

    public boolean isAnswered() {
        return userAnswer != null && !userAnswer.isBlank();
    }

    /** AI 题 + 已回写题库 id = 已采纳。 */
    public boolean isAdopted() {
        return generatedQuestionJson != null && questionId != null;
    }

    public String getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getQuestionId() {
        return questionId;
    }

    public String getGeneratedQuestionJson() {
        return generatedQuestionJson;
    }

    public String getUserAnswer() {
        return userAnswer;
    }

    public SelfRating getSelfRating() {
        return selfRating;
    }

    public String getAiFeedbackJson() {
        return aiFeedbackJson;
    }

    public Instant getAnsweredAt() {
        return answeredAt;
    }
}
```

- [ ] **Step 8: 实现 3 个 Repository 与 QuestionSpecs**

创建 `QuestionRepository.java`：

```java
package com.aiinterview.v2.question.repository;

import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface QuestionRepository extends JpaRepository<Question, String>, JpaSpecificationExecutor<Question> {

    /** 推荐候选池（题库量级冷启动阶段可控，全量拉取后内存打分；量大后再引入分页）。 */
    List<Question> findByStatus(QuestionStatus status);

    List<Question> findByIdIn(Collection<String> ids);

    long countByStatus(QuestionStatus status);

    @Query("select q.type, count(q) from Question q group by q.type")
    List<Object[]> countByType();

    @Query("select q.category, count(q) from Question q group by q.category")
    List<Object[]> countByCategory();
}
```

创建 `QuestionSpecs.java`：

```java
package com.aiinterview.v2.question.repository;

import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;

/** 管理侧题目列表筛选：status/type/category/keyword（title 模糊），全部可选。 */
public final class QuestionSpecs {

    private QuestionSpecs() {
    }

    public static Specification<Question> withFilters(QuestionStatus status, QuestionType type,
                                                      String category, String keyword) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (category != null && !category.isBlank()) {
                predicates.add(cb.equal(root.get("category"), category.trim()));
            }
            if (keyword != null && !keyword.isBlank()) {
                predicates.add(cb.like(cb.lower(root.get("title")),
                        "%" + keyword.trim().toLowerCase() + "%"));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
```

创建 `PracticeSessionRepository.java`：

```java
package com.aiinterview.v2.question.repository;

import com.aiinterview.v2.question.entity.PracticeSession;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PracticeSessionRepository extends JpaRepository<PracticeSession, String> {

    /** 归属校验唯一入口：查不到或不是本人一律 404。 */
    Optional<PracticeSession> findByIdAndUserId(String id, String userId);

    Page<PracticeSession> findByUserId(String userId, Pageable pageable);

    /** 复盘统计全量拉取（个人数据量可控）。 */
    List<PracticeSession> findByUserIdOrderByCreatedAtDesc(String userId);
}
```

创建 `PracticeRecordRepository.java`：

```java
package com.aiinterview.v2.question.repository;

import com.aiinterview.v2.question.entity.PracticeRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PracticeRecordRepository extends JpaRepository<PracticeRecord, String> {

    List<PracticeRecord> findBySessionIdOrderByAnsweredAtAsc(String sessionId);

    List<PracticeRecord> findBySessionIdInOrderByAnsweredAtDesc(Collection<String> sessionIds);

    /** 归属校验唯一入口：record 必须属于指定会话。 */
    Optional<PracticeRecord> findByIdAndSessionId(String id, String sessionId);

    /** 全局热门兜底：按题统计真实作答次数（空作答不计）。row[0]=questionId, row[1]=count。 */
    @Query("select r.questionId, count(r) from PracticeRecord r "
            + "where r.questionId is not null and r.userAnswer <> '' group by r.questionId")
    List<Object[]> countAnsweredByQuestionId();

    /** 复盘统计：该用户全部 record（经会话子查询关联），review 的 categoryAccuracy/sourceBreakdown/weakTags 数据源。 */
    @Query("select r from PracticeRecord r where r.sessionId in "
            + "(select s.id from PracticeSession s where s.userId = :userId) "
            + "order by r.answeredAt desc")
    List<PracticeRecord> findAllByUserId(@Param("userId") String userId);
}
```

- [ ] **Step 9: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: `QuestionDomainTest` 5 用例通过。

- [ ] **Step 10: 提交**

```powershell
git add springcloud-v2/services/pom.xml springcloud-v2/services/question-service; git commit -m "feat(question): question-service 骨架与题库/会话/作答领域模型"
```

---

### Task 4: 题库管理侧（CRUD + 发布/下架 + 统计，对外与管理内部接口）

**Files:**
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/QuestionView.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/QuestionCommand.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/QuestionPageView.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/QuestionStatsView.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/QuestionAdminService.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/QuestionBankController.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/InternalQuestionController.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/QuestionAdminEndpointTest.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/QuestionAdminServiceTest.java`

**Interfaces:**
- Consumes: Task 3 实体/Repository/QuestionSpecs、common-web `UserContext`/`GlobalExceptionHandler`、`ApiPaths.QUESTIONS`（计划① Task 1 常量）。
- Produces（跨计划合同）:
  - 对外管理端（`requireAdmin`，Produces 第 4 节"管理端"全部 8 个端点）与内部接口（Produces 第 5 节全部 8 个端点），同一 `QuestionAdminService`。
  - `QuestionView.from(Question, boolean includeReferenceAnswer)`（Task 7 组装 PracticeRecordView 复用）；`QuestionCommand`（创建/更新共用）；`QuestionPageView`/`QuestionStatsView`（Task 12 admin 透传、计划⑤题库管理页渲染）。
  - 错误码：`QUESTION_NOT_FOUND`（404）、`INVALID_STATUS`（400）、`INVALID_TYPE`（400，type/difficulty 无法解析时）、`INVALID_SELF_RATING`/`SESSION_FINISHED` 等见后续 Task。

- [ ] **Step 1: 编写失败测试（Service 层）**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/QuestionAdminServiceTest.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.QuestionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionAdminServiceTest {

    private QuestionRepository questionRepository;
    private QuestionAdminService service;

    @BeforeEach
    void setUp() {
        questionRepository = mock(QuestionRepository.class);
        service = new QuestionAdminService(questionRepository);
    }

    @Test
    void 创建题目并按命令解析类型难度与状态() {
        QuestionCommand command = new QuestionCommand("什么是 B+ 树", "描述索引结构", "coding",
                "后端开发", "hard", List.of("MySQL", "索引"), "B+ 树要点", "published");

        service.create("admin-1", command);

        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionRepository).save(captor.capture());
        Question saved = captor.getValue();
        assertThat(saved.getType()).isEqualTo(QuestionType.CODING);
        assertThat(saved.getDifficulty()).isEqualTo(Difficulty.HARD);
        assertThat(saved.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(saved.getPublishedAt()).isNotNull();
        assertThat(saved.getCategory()).isEqualTo("后端开发");
        assertThat(saved.getTagList()).containsExactly("MySQL", "索引");
    }

    @Test
    void 非法状态值返回400() {
        QuestionCommand command = new QuestionCommand("t", null, null, null, null, null, null, "FROZEN");
        assertThatThrownBy(() -> service.create("admin-1", command))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("INVALID_STATUS"));
    }

    @Test
    void 发布不存在的题目返回404() {
        when(questionRepository.findById("q-x")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.publish("q-x"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("QUESTION_NOT_FOUND"));
    }

    @Test
    void 更新仅覆盖非空字段() {
        Question question = Question.create("q-1", "admin-1", "旧标题", "旧内容",
                QuestionType.CONCEPT, "通用", Difficulty.EASY, List.of("旧标签"), "旧答案", QuestionStatus.DRAFT);
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(question));

        service.update("q-1", new QuestionCommand("新标题", null, "SYSTEM_DESIGN", null,
                "MEDIUM", List.of("新标签"), null, null));

        assertThat(question.getTitle()).isEqualTo("新标题");
        assertThat(question.getType()).isEqualTo(QuestionType.SYSTEM_DESIGN);
        assertThat(question.getDifficulty()).isEqualTo(Difficulty.MEDIUM);
        assertThat(question.getTagList()).containsExactly("新标签");
        assertThat(question.getContent()).isEqualTo("旧内容");
        assertThat(question.getReferenceAnswer()).isEqualTo("旧答案");
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.DRAFT);
    }

    @Test
    void view组装未授权时参考答案为空() {
        Question question = Question.create("q-1", "admin-1", "t", "c",
                QuestionType.CONCEPT, "通用", Difficulty.MEDIUM, List.of("tag"), "参考答案", QuestionStatus.PUBLISHED);
        QuestionView view = QuestionView.from(question, false);
        assertThat(view.referenceAnswer()).isNull();
        assertThat(QuestionView.from(question, true).referenceAnswer()).isEqualTo("参考答案");
        assertThat(view.type()).isEqualTo("CONCEPT");
        assertThat(view.tags()).containsExactly("tag");
    }
}
```

- [ ] **Step 2: 编写失败测试（Endpoint 层）**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/QuestionAdminEndpointTest.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.service.QuestionAdminService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class QuestionAdminEndpointTest {

    private QuestionAdminService questionAdminService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        questionAdminService = mock(QuestionAdminService.class);
        QuestionBankController controller = new QuestionBankController(questionAdminService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("admin-1", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 管理员可创建题目() throws Exception {
        Question question = Question.create("q-1", "admin-1", "什么是 HashMap", "描述底层结构",
                QuestionType.CONCEPT, "后端开发", com.aiinterview.v2.question.entity.Difficulty.MEDIUM,
                List.of("Java", "集合"), "数组+链表", QuestionStatus.PUBLISHED);
        when(questionAdminService.create(eq("admin-1"), any(QuestionCommand.class)))
                .thenReturn(com.aiinterview.v2.question.dto.QuestionView.from(question, true));

        mockMvc.perform(post("/api/v2/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"什么是 HashMap","content":"描述底层结构","type":"CONCEPT","category":"后端开发","difficulty":"MEDIUM","tags":["Java","集合"],"referenceAnswer":"数组+链表","status":"PUBLISHED"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("什么是 HashMap"))
                .andExpect(jsonPath("$.data.tags[0]").value("Java"))
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));
    }

    @Test
    void 非管理员创建返回403() throws Exception {
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));
        mockMvc.perform(post("/api/v2/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"t\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void 管理员可发布与下架() throws Exception {
        Question question = Question.create("q-1", "admin-1", "t", "",
                QuestionType.CONCEPT, "", com.aiinterview.v2.question.entity.Difficulty.MEDIUM,
                List.of(), "", QuestionStatus.DRAFT);
        question.publish();
        when(questionAdminService.publish("q-1"))
                .thenReturn(com.aiinterview.v2.question.dto.QuestionView.from(question, true));
        mockMvc.perform(post("/api/v2/questions/q-1/publish"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));

        question.disable();
        when(questionAdminService.disable("q-1"))
                .thenReturn(com.aiinterview.v2.question.dto.QuestionView.from(question, true));
        mockMvc.perform(post("/api/v2/questions/q-1/disable"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISABLED"));
    }
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 QuestionAdminService / QuestionView / QuestionCommand / QuestionBankController`。

- [ ] **Step 4: 实现 DTO**

创建 `QuestionView.java`：

```java
package com.aiinterview.v2.question.dto;

import com.aiinterview.v2.question.entity.Question;

import java.time.Instant;
import java.util.List;

/**
 * 题目视图。referenceAnswer 仅在 includeReferenceAnswer=true（管理端）或已作答 record 组装时非 null，
 * 防止刷题页面在作答前泄题；type/difficulty/source/status 为枚举名（JSON 中出现的值见 Produces 第 4 节）。
 */
public record QuestionView(String id, String title, String content, String type, String category,
                           String difficulty, List<String> tags, String referenceAnswer,
                           String source, String status, Instant createdAt, Instant updatedAt) {

    public static QuestionView from(Question question, boolean includeReferenceAnswer) {
        return new QuestionView(
                question.getId(),
                question.getTitle(),
                question.getContent(),
                question.getType().name(),
                question.getCategory(),
                question.getDifficulty().name(),
                question.tagList(),
                includeReferenceAnswer ? question.getReferenceAnswer() : null,
                question.getSource().name(),
                question.getStatus().name(),
                question.getCreatedAt(),
                question.getUpdatedAt());
    }
}
```

创建 `QuestionCommand.java`：

```java
package com.aiinterview.v2.question.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 题目创建/更新命令。type/difficulty/status 传枚举名字符串，非法值由 Service 转 400；
 * 更新（PATCH）时全字段可选，null 表示不修改。
 */
public record QuestionCommand(
        @NotBlank(message = "标题不能为空") @Size(max = 200, message = "标题不能超过 200 字") String title,
        @Size(max = 20000, message = "题目内容过长") String content,
        String type,
        String category,
        String difficulty,
        List<String> tags,
        String referenceAnswer,
        String status) {
}
```

创建 `QuestionPageView.java`：

```java
package com.aiinterview.v2.question.dto;

import java.util.List;

/** 管理侧分页结果（Task 12 admin-service 原样透传、计划⑤题库管理页渲染）。 */
public record QuestionPageView(List<QuestionView> items, long total, int page, int size) {
}
```

创建 `QuestionStatsView.java`：

```java
package com.aiinterview.v2.question.dto;

import java.util.Map;

/** 题库统计（管理端题库页顶部）；byType/byCategory 为全量题目按类型/岗位方向聚合。 */
public record QuestionStatsView(long total, long draft, long published, long disabled,
                                Map<String, Long> byType, Map<String, Long> byCategory) {
}
```

- [ ] **Step 5: 实现 QuestionAdminService**

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/QuestionAdminService.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.dto.QuestionPageView;
import com.aiinterview.v2.question.dto.QuestionStatsView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.aiinterview.v2.question.repository.QuestionSpecs;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 题库管理：CRUD + 发布/下架 + 统计。对外管理端（requireAdmin）与 /internal/questions 内部接口共用本服务。
 * 仅 PUBLISHED 的题目会被推荐与刷题会话使用。
 */
@Service
public class QuestionAdminService {

    private static final int MAX_PAGE_SIZE = 100;

    private final QuestionRepository questionRepository;

    public QuestionAdminService(QuestionRepository questionRepository) {
        this.questionRepository = questionRepository;
    }

    @Transactional
    public QuestionView create(String operatorId, QuestionCommand command) {
        QuestionStatus status = parseStatus(command.status());
        Question question = Question.create(UUID.randomUUID().toString(), operatorId,
                command.title().trim(), command.content(),
                parseType(command.type()), command.category(), parseDifficulty(command.difficulty()),
                command.tags(), command.referenceAnswer(), status);
        return QuestionView.from(questionRepository.save(question), true);
    }

    @Transactional
    public QuestionView update(String id, QuestionCommand command) {
        Question question = requireQuestion(id);
        question.update(command.title(), command.content(), parseType(command.type()),
                command.category(), parseDifficulty(command.difficulty()),
                command.tags(), command.referenceAnswer());
        return QuestionView.from(questionRepository.save(question), true);
    }

    @Transactional
    public void delete(String id) {
        Question question = requireQuestion(id);
        questionRepository.delete(question);
    }

    @Transactional
    public QuestionView publish(String id) {
        Question question = requireQuestion(id);
        question.publish();
        return QuestionView.from(questionRepository.save(question), true);
    }

    @Transactional
    public QuestionView disable(String id) {
        Question question = requireQuestion(id);
        question.disable();
        return QuestionView.from(questionRepository.save(question), true);
    }

    @Transactional(readOnly = true)
    public QuestionView get(String id) {
        return QuestionView.from(requireQuestion(id), true);
    }

    @Transactional(readOnly = true)
    public QuestionPageView list(QuestionStatus status, QuestionType type, String category,
                                 String keyword, int page, int size) {
        int safeSize = Math.min(Math.max(size <= 0 ? 20 : size, 1), MAX_PAGE_SIZE);
        Page<Question> result = questionRepository.findAll(
                QuestionSpecs.withFilters(status, type, category, keyword),
                PageRequest.of(Math.max(page, 0), safeSize, Sort.by(Sort.Direction.DESC, "createdAt")));
        return new QuestionPageView(
                result.getContent().stream().map(q -> QuestionView.from(q, true)).toList(),
                result.getTotalElements(), result.getNumber(), safeSize);
    }

    @Transactional(readOnly = true)
    public QuestionStatsView stats() {
        Map<String, Long> byType = new LinkedHashMap<>();
        for (Object[] row : questionRepository.countByType()) {
            byType.put(((QuestionType) row[0]).name(), (Long) row[1]);
        }
        Map<String, Long> byCategory = new LinkedHashMap<>();
        for (Object[] row : questionRepository.countByCategory()) {
            String category = (String) row[0];
            byCategory.put(category == null || category.isBlank() ? "未分类" : category, (Long) row[1]);
        }
        return new QuestionStatsView(
                questionRepository.count(),
                questionRepository.countByStatus(QuestionStatus.DRAFT),
                questionRepository.countByStatus(QuestionStatus.PUBLISHED),
                questionRepository.countByStatus(QuestionStatus.DISABLED),
                byType, byCategory);
    }

    private Question requireQuestion(String id) {
        return questionRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("QUESTION_NOT_FOUND", "题目不存在或已删除"));
    }

    private QuestionStatus parseStatus(String value) {
        QuestionStatus status = QuestionStatus.DRAFT;
        if (value != null && !value.isBlank()) {
            try {
                status = QuestionStatus.valueOf(value.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw BusinessException.badRequest("INVALID_STATUS", "非法的题目状态：" + value);
            }
        }
        return status;
    }

    private QuestionType parseType(String value) {
        if (value == null || value.isBlank()) {
            return QuestionType.CONCEPT;
        }
        try {
            return QuestionType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_TYPE", "非法的题目类型：" + value);
        }
    }

    private Difficulty parseDifficulty(String value) {
        if (value == null || value.isBlank()) {
            return Difficulty.MEDIUM;
        }
        try {
            return Difficulty.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_DIFFICULTY", "非法的难度：" + value);
        }
    }
}
```

- [ ] **Step 6: 实现两个 Controller**

创建 `QuestionBankController.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.dto.QuestionPageView;
import com.aiinterview.v2.question.dto.QuestionStatsView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.service.QuestionAdminService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 题库管理对外接口（全部 requireAdmin，走网关 JWT 身份）。与用户端 controller 共用
 * ApiPaths.QUESTIONS 基址：/recommend、/ai-generate、/stats 等字面量路径优先于 /{id} 模板匹配。
 */
@RestController
@RequestMapping(ApiPaths.QUESTIONS)
public class QuestionBankController {

    private final QuestionAdminService questionAdminService;

    public QuestionBankController(QuestionAdminService questionAdminService) {
        this.questionAdminService = questionAdminService;
    }

    @GetMapping
    public ApiResponse<QuestionPageView> list(@RequestParam(required = false) String status,
                                              @RequestParam(required = false) String type,
                                              @RequestParam(required = false) String category,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        UserContext.requireAdmin();
        return ApiResponse.ok(questionAdminService.list(parseStatus(status), parseType(type),
                category, keyword, page, size));
    }

    @PostMapping
    public ApiResponse<QuestionView> create(@Valid @RequestBody QuestionCommand command) {
        UserContext.requireAdmin();
        return ApiResponse.ok(questionAdminService.create(UserContext.requireUserId(), command));
    }

    @GetMapping("/{id}")
    public ApiResponse<QuestionView> get(@PathVariable String id) {
        UserContext.requireAdmin();
        return ApiResponse.ok(questionAdminService.get(id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<QuestionView> update(@PathVariable String id,
                                            @Valid @RequestBody QuestionCommand command) {
        UserContext.requireAdmin();
        return ApiResponse.ok(questionAdminService.update(id, command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        UserContext.requireAdmin();
        questionAdminService.delete(id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @PostMapping("/{id}/publish")
    public ApiResponse<QuestionView> publish(@PathVariable String id) {
        UserContext.requireAdmin();
        return ApiResponse.ok(questionAdminService.publish(id));
    }

    @PostMapping("/{id}/disable")
    public ApiResponse<QuestionView> disable(@PathVariable String id) {
        UserContext.requireAdmin();
        return ApiResponse.ok(questionAdminService.disable(id));
    }

    private QuestionStatus parseStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return QuestionStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "非法的题目状态：" + value);
        }
    }

    private QuestionType parseType(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return QuestionType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_TYPE", "非法的题目类型：" + value);
        }
    }
}
```

创建 `InternalQuestionController.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.dto.QuestionPageView;
import com.aiinterview.v2.question.dto.QuestionStatsView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.service.QuestionAdminService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * admin-service 题库管理透传契约（Task 12 QuestionAdminClient 消费）。
 * 由 common-web InternalAuthFilter（X-Internal-Token）保护，不经网关，无 UserContext。
 * 路径与请求/响应形状与对外管理端一致（Produces 第 5 节）。
 */
@RestController
@RequestMapping("/internal/questions")
public class InternalQuestionController {

    private final QuestionAdminService questionAdminService;

    public InternalQuestionController(QuestionAdminService questionAdminService) {
        this.questionAdminService = questionAdminService;
    }

    @GetMapping
    public ApiResponse<QuestionPageView> list(@RequestParam(required = false) String status,
                                              @RequestParam(required = false) String type,
                                              @RequestParam(required = false) String category,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(questionAdminService.list(parseStatus(status), parseType(type),
                category, keyword, page, size));
    }

    @PostMapping
    public ApiResponse<QuestionView> create(@Valid @RequestBody QuestionCommand command) {
        return ApiResponse.ok(questionAdminService.create("admin-internal", command));
    }

    @GetMapping("/{id}")
    public ApiResponse<QuestionView> get(@PathVariable String id) {
        return ApiResponse.ok(questionAdminService.get(id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<QuestionView> update(@PathVariable String id,
                                            @Valid @RequestBody QuestionCommand command) {
        return ApiResponse.ok(questionAdminService.update(id, command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        questionAdminService.delete(id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @PostMapping("/{id}/publish")
    public ApiResponse<QuestionView> publish(@PathVariable String id) {
        return ApiResponse.ok(questionAdminService.publish(id));
    }

    @PostMapping("/{id}/disable")
    public ApiResponse<QuestionView> disable(@PathVariable String id) {
        return ApiResponse.ok(questionAdminService.disable(id));
    }

    @GetMapping("/stats")
    public ApiResponse<QuestionStatsView> stats() {
        return ApiResponse.ok(questionAdminService.stats());
    }

    private QuestionStatus parseStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return QuestionStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "非法的题目状态：" + value);
        }
    }

    private QuestionType parseType(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return QuestionType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_TYPE", "非法的题目类型：" + value);
        }
    }
}
```

- [ ] **Step 7: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: `QuestionAdminServiceTest` 5 用例 + `QuestionAdminEndpointTest` 3 用例 + `QuestionDomainTest` 5 用例全部通过。

- [ ] **Step 8: 提交**

```powershell
git add springcloud-v2/services/question-service; git commit -m "feat(question): 题库管理 CRUD/发布下架/统计与内部接口"
```

---

### Task 5: 题库推荐（职位/简历标签匹配 + 全局热门兜底）

**Files:**
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/RecommendService.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/QuestionPracticeController.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/RecommendServiceTest.java`

**Interfaces:**
- Consumes: Task 3 `QuestionRepository.findByStatus(PUBLISHED)`/`PracticeRecordRepository.countAnsweredByQuestionId()`；计划① Task 2 `CareerInternalClient`（`position(positionId, userId)` / `resumeProfile(resumeId, userId)`，payload 含 `analysis`/`profile` JsonNode）。
- Produces（跨计划合同）:
  - `RecommendService.recommend(userId, positionId, resumeId, Integer size) -> List<Question>`（Task 7 BANK_RECOMMEND 会话创建复用）。
  - `GET /questions/recommend` → `ApiResponse<List<QuestionView>>`（`referenceAnswer` 恒为 null）；size 1~20 缺省 10。
  - 关键词宽容提取规则：`position.analysis.category|jobCategory|positionCategory` → category（缺省回落 title）；`analysis.techStack/focusPoints/keywords/requirements/tags` 与 `resume.profile.skills`（字符串或 `{name}` 对象）→ tags 集合；career-service 不可用/数据缺失 → 空关键词（全局热门兜底），**不阻塞推荐**。
  - 排序规则：命中 tags 数 desc（category 相等再 +2，得分为 0 的题按 id 稳定垫底，不做热门补齐以保持推荐针对性）；无职位/简历或关键词为空时全局热门兜底（作答次数 desc → publishedAt desc）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/RecommendServiceTest.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerResumeProfilePayload;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RecommendServiceTest {

    private static final String USER_ID = "u-1";

    private QuestionRepository questionRepository;
    private PracticeRecordRepository practiceRecordRepository;
    private CareerInternalClient careerInternalClient;
    private RecommendService service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        questionRepository = mock(QuestionRepository.class);
        practiceRecordRepository = mock(PracticeRecordRepository.class);
        careerInternalClient = mock(CareerInternalClient.class);
        service = new RecommendService(questionRepository, practiceRecordRepository, careerInternalClient);
        when(practiceRecordRepository.countAnsweredByQuestionId()).thenReturn(List.of());
    }

    private Question question(String id, String category, List<String> tags) {
        return Question.create(id, "admin-1", id, "内容", QuestionType.CONCEPT, category,
                Difficulty.MEDIUM, tags, "", QuestionStatus.PUBLISHED);
    }

    @Test
    void 按职位分析与简历技能标签匹配排序() throws Exception {
        when(questionRepository.findByStatus(QuestionStatus.PUBLISHED)).thenReturn(List.of(
                question("q-front", "前端开发", List.of("Vue")),
                question("q-back", "后端开发", List.of("Java", "并发")),
                question("q-mid", "后端开发", List.of("Java", "Redis", "并发"))));

        CareerPositionPayload position = new CareerPositionPayload("p-1", USER_ID, null, "某公司",
                "Java 后端工程师", "JD", mapper.readTree("""
                {"category":"后端开发","techStack":["Java","Redis"],"focusPoints":["并发"]}"""), "OPEN");
        when(careerInternalClient.position("p-1", USER_ID)).thenReturn(ApiResponse.ok(position));

        CareerResumeProfilePayload resume = new CareerResumeProfilePayload("r-1", USER_ID, 1,
                "简历.pdf", "READY", mapper.readTree("""
                {"skills":[{"name":"Java"},"Redis"]}"""));
        when(careerInternalClient.resumeProfile("r-1", USER_ID)).thenReturn(ApiResponse.ok(resume));

        List<Question> result = service.recommend(USER_ID, "p-1", "r-1", 10);

        assertThat(result).extracting(Question::getId)
                .containsExactly("q-mid", "q-back", "q-front"); // q-mid 命中 3 tag + category；q-back 2 tag；q-front 0 分垫底
    }

    @Test
    void 职位不可用时降级全局热门按作答次数排序() {
        when(questionRepository.findByStatus(QuestionStatus.PUBLISHED)).thenReturn(List.of(
                question("q-cold", "通用", List.of("冷门")),
                question("q-hot", "通用", List.of("热门"))));
        when(careerInternalClient.position("p-1", USER_ID))
                .thenThrow(new RuntimeException("connection refused"));
        when(practiceRecordRepository.countAnsweredByQuestionId())
                .thenReturn(List.<Object[]>of(new Object[]{"q-hot", 7L}));

        List<Question> result = service.recommend(USER_ID, "p-1", null, 10);

        assertThat(result).extracting(Question::getId).containsExactly("q-hot", "q-cold");
    }

    @Test
    void 得分为零的题目按id稳定垫底() throws Exception {
        when(questionRepository.findByStatus(QuestionStatus.PUBLISHED)).thenReturn(List.of(
                question("q-b", "后端开发", List.of("Java")),
                question("q-a", "通用", List.of("无关"))));
        CareerPositionPayload position = new CareerPositionPayload("p-1", USER_ID, null, "某公司",
                "Java 后端", "", mapper.readTree("{\"category\":\"后端开发\",\"techStack\":[\"Java\"]}"), "OPEN");
        when(careerInternalClient.position("p-1", USER_ID)).thenReturn(ApiResponse.ok(position));

        List<Question> result = service.recommend(USER_ID, "p-1", null, 2);

        assertThat(result).extracting(Question::getId).containsExactly("q-b", "q-a"); // 命中在前，0 分垫底
    }

    @Test
    void size超界收敛到1到20() {
        when(questionRepository.findByStatus(QuestionStatus.PUBLISHED)).thenReturn(List.of(
                question("q-1", "通用", List.of())));
        when(careerInternalClient.position(any(), any())).thenReturn(ApiResponse.ok(null));

        assertThat(service.recommend(USER_ID, null, null, 99)).hasSize(1);
        assertThat(service.recommend(USER_ID, null, null, 0)).hasSize(1);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl question-service test -Dtest=RecommendServiceTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 RecommendService / QuestionPracticeController`。

- [ ] **Step 3: 实现 RecommendService**

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/RecommendService.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerResumeProfilePayload;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 题库推荐：按申请职位（career-service position 的 AI 分析 category/techStack 等）+ 简历技能标签
 * 与题目 tags 匹配打分排序；无职位/简历或下游不可用时全局热门兜底（作答次数 desc → 发布时间 desc）。
 * 推荐失败永不阻塞刷题：任何下游异常都降级为热门排序。
 */
@Service
public class RecommendService {

    private static final Logger log = LoggerFactory.getLogger(RecommendService.class);
    static final int DEFAULT_SIZE = 10;
    static final int MAX_SIZE = 20;
    /** category 相等视为强匹配，额外加 2 分（相当于两个 tag 命中）。 */
    private static final long CATEGORY_BONUS = 2;

    private final QuestionRepository questionRepository;
    private final PracticeRecordRepository practiceRecordRepository;
    private final CareerInternalClient careerInternalClient;

    public RecommendService(QuestionRepository questionRepository,
                            PracticeRecordRepository practiceRecordRepository,
                            CareerInternalClient careerInternalClient) {
        this.questionRepository = questionRepository;
        this.practiceRecordRepository = practiceRecordRepository;
        this.careerInternalClient = careerInternalClient;
    }

    record PositionKeywords(String category, Set<String> tags) {

        boolean isEmpty() {
            return (category == null || category.isBlank()) && (tags == null || tags.isEmpty());
        }
    }

    public List<Question> recommend(String userId, String positionId, String resumeId, Integer size) {
        int limit = Math.min(size == null || size <= 0 ? DEFAULT_SIZE : size, MAX_SIZE);
        PositionKeywords keywords = extractKeywords(userId, positionId, resumeId);
        List<Question> candidates = questionRepository.findByStatus(QuestionStatus.PUBLISHED);
        if (keywords.isEmpty()) {
            return popular(candidates, limit);
        }
        // 关键词存在时全候选按得分排序（category 相等 +2 / 每 tag 命中 +1；得分为 0 的题按 id 稳定垫底，
        // 不做热门补齐——避免把无关题混进针对性推荐稀释命中）
        return candidates.stream()
                .sorted(Comparator.comparingLong((Question q) -> score(q, keywords)).reversed()
                        .thenComparing(Question::getId))
                .limit(limit)
                .toList();
    }

    /** 热门排序：先按真实作答次数 desc，再按发布时间 desc（从未作答的新题排在其发布批次前部）。 */
    List<Question> popular(List<Question> candidates, int limit) {
        Map<String, Long> counts = answerCounts();
        return candidates.stream()
                .sorted(Comparator
                        .comparingLong((Question q) -> counts.getOrDefault(q.getId(), 0L)).reversed()
                        .thenComparing(q -> q.getPublishedAt() == null ? Instant.EPOCH : q.getPublishedAt(),
                                Comparator.reverseOrder()))
                .limit(Math.max(limit, 0))
                .toList();
    }

    private Map<String, Long> answerCounts() {
        Map<String, Long> counts = new HashMap<>();
        for (Object[] row : practiceRecordRepository.countAnsweredByQuestionId()) {
            counts.put((String) row[0], (Long) row[1]);
        }
        return counts;
    }

    private long score(Question question, PositionKeywords keywords) {
        long s = question.tagList().stream().filter(keywords.tags()::contains).count();
        if (!keywords.category().isBlank() && keywords.category().equals(question.getCategory())) {
            s += CATEGORY_BONUS;
        }
        return s;
    }

    /** 宽容提取：analysis/profile 字段缺失、类型不符、下游异常一律吞掉，返回尽力而为的关键词。 */
    PositionKeywords extractKeywords(String userId, String positionId, String resumeId) {
        Set<String> tags = new LinkedHashSet<>();
        String category = "";
        try {
            if (positionId != null && !positionId.isBlank()) {
                CareerPositionPayload position = careerInternalClient.position(positionId, userId).data();
                if (position != null) {
                    JsonNode analysis = position.analysis();
                    if (analysis != null && analysis.isObject()) {
                        category = firstText(analysis, "category", "jobCategory", "positionCategory");
                        collectArrayTexts(analysis,
                                List.of("techStack", "focusPoints", "keywords", "requirements", "tags"), tags);
                    }
                    if (category.isBlank() && position.title() != null && !position.title().isBlank()) {
                        category = position.title().trim();
                    }
                }
            }
            if (resumeId != null && !resumeId.isBlank()) {
                CareerResumeProfilePayload resume = careerInternalClient.resumeProfile(resumeId, userId).data();
                if (resume != null && resume.profile() != null && resume.profile().isObject()) {
                    collectSkills(resume.profile().path("skills"), tags);
                }
            }
        } catch (Exception e) {
            log.warn("提取职位/简历关键词失败，降级为全局热门 userId={}: {}", userId, e.getMessage());
        }
        return new PositionKeywords(category, tags);
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.path(field);
            if (!value.isMissingNode() && !value.isNull() && value.isTextual() && !value.asText().isBlank()) {
                return value.asText().trim();
            }
        }
        return "";
    }

    private void collectArrayTexts(JsonNode node, List<String> fields, Set<String> target) {
        for (String field : fields) {
            JsonNode array = node.path(field);
            if (array.isArray()) {
                array.forEach(item -> addTagText(item, target));
            }
        }
    }

    /** skills 数组元素兼容字符串与对象（取 name 字段）两种形态。 */
    private void collectSkills(JsonNode skills, Set<String> target) {
        if (skills.isArray()) {
            skills.forEach(item -> addTagText(item, target));
        }
    }

    private void addTagText(JsonNode item, Set<String> target) {
        String text;
        if (item.isTextual()) {
            text = item.asText();
        } else if (item.isObject() && item.has("name") && item.get("name").isTextual()) {
            text = item.get("name").asText();
        } else {
            return;
        }
        if (text != null && !text.isBlank()) {
            target.add(text.trim());
        }
    }
}
```

- [ ] **Step 4: 实现 QuestionPracticeController（本 Task 先挂 recommend 端点）**

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/QuestionPracticeController.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.service.RecommendService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 刷题用户端接口（requireUserId，Task 7/8/9 继续追加 practice-sessions / ai-generate / review 端点）。
 */
@RestController
@RequestMapping(ApiPaths.QUESTIONS)
public class QuestionPracticeController {

    private final RecommendService recommendService;

    public QuestionPracticeController(RecommendService recommendService) {
        this.recommendService = recommendService;
    }

    @GetMapping("/recommend")
    public ApiResponse<List<QuestionView>> recommend(@RequestParam(required = false) String positionId,
                                                     @RequestParam(required = false) String resumeId,
                                                     @RequestParam(required = false) Integer size) {
        String userId = UserContext.requireUserId();
        List<QuestionView> views = recommendService.recommend(userId, positionId, resumeId, size)
                .stream()
                .map(question -> QuestionView.from(question, false))
                .toList();
        return ApiResponse.ok(views);
    }
}
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: `RecommendServiceTest` 4 用例与既有用例全部通过。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/question-service; git commit -m "feat(question): 题库推荐（职位简历标签匹配 + 全局热门兜底）"
```

---

### Task 6: QuestionAiGateway（幂等配额扣减 + AI 调用 + 失败退款降级）

**Files:**
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/QuestionAiGateway.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/QuestionAiGatewayTest.java`

**Interfaces:**
- Consumes: 计划① Task 2 `UserAiQuotaClient`（`aiDebit`/`refundQuietly`）、`AiQuestionsClient`（Task 2）；interview-service `QuotaGateway` 的异常翻译模式。
- Produces（跨计划合同）:
  - `QuestionAiGateway.call(String userId, String quotaKeyOrNull, String action, String requestId, String note, Supplier<JsonNode> aiCall) -> AiCallResult`
    - 配额：`quotaKey != null` 时先 `aiDebit`，operationId = `question:{action}:{requestId}`；402 `INSUFFICIENT_QUOTA` 冒泡，403 停用冒泡，其他错误 503 `USER_SERVICE_UNAVAILABLE`。
    - AI 成功：`new AiCallResult(true, payload, null)`；AI 失败/降级：`new AiCallResult(false, null, error)`，不抛 5xx，且以 `operationId + ":refund"` 退款（退款失败仅告警）。
    - `requestId` 为空时取 traceId 再缺省 UUID（`normalizeRequestId` 静态方法，Task 8 生题在构造 AI 命令前复用）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/QuestionAiGatewayTest.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiDebitCommand;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiQuotaPayload;
import com.aiinterview.v2.common.quota.QuotaKeys;
import feign.FeignException;
import feign.Request;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionAiGatewayTest {

    private static final String USER_ID = "u-1";

    private UserAiQuotaClient userAiQuotaClient;
    private QuestionAiGateway gateway;

    @BeforeEach
    void setUp() {
        userAiQuotaClient = mock(UserAiQuotaClient.class);
        gateway = new QuestionAiGateway(userAiQuotaClient);
    }

    @Test
    void 扣减成功且AI成功时operationId为question前缀() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.AI_QUESTION_GEN)));

        QuestionAiGateway.AiCallResult result = gateway.call(USER_ID, QuotaKeys.AI_QUESTION_GEN,
                "ai-generate", "rid-1", "AI 生题", () -> null);

        assertThat(result.generated()).isTrue();
        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).aiDebit(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("question:ai-generate:rid-1");
        assertThat(captor.getValue().quotaKey()).isEqualTo(QuotaKeys.AI_QUESTION_GEN);
    }

    @Test
    void 额度不足402冒泡且不调用AI() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenThrow(BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足"));

        assertThatThrownBy(() -> gateway.call(USER_ID, QuotaKeys.AI_QUESTION_GEN,
                "ai-generate", "rid-1", "AI 生题", () -> null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(402));
    }

    @Test
    void ai失败时退款并返回generatedFalse() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.AI_QUESTION_GEN)));

        QuestionAiGateway.AiCallResult result = gateway.call(USER_ID, QuotaKeys.AI_QUESTION_GEN,
                "ai-generate", "rid-2", "AI 生题", () -> {
                    throw feignError(503, "{\"error\":{\"code\":\"AI_DOWN\"}}");
                });

        assertThat(result.generated()).isFalse();
        assertThat(result.payload()).isNull();
        assertThat(result.error()).isNotBlank();
        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).refundQuietly(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("question:ai-generate:rid-2:refund");
    }

    @Test
    void quotaKey为空时跳过扣减且失败不退款() {
        QuestionAiGateway.AiCallResult ok = gateway.call(USER_ID, null,
                "feedback", "rid-3", "批改", () -> null);
        assertThat(ok.generated()).isTrue();

        QuestionAiGateway.AiCallResult failed = gateway.call(USER_ID, null,
                "feedback", "rid-3", "批改", () -> {
                    throw new RuntimeException("boom");
                });
        assertThat(failed.generated()).isFalse();
        verify(userAiQuotaClient, org.mockito.Mockito.never()).aiDebit(any(), any());
        verify(userAiQuotaClient, org.mockito.Mockito.never()).refundQuietly(any(), any());
    }

    @Test
    void requestId为空时取traceId兜底() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.AI_QUESTION_GEN)));

        gateway.call(USER_ID, QuotaKeys.AI_QUESTION_GEN, "ai-generate", "", "AI 生题", () -> null);

        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).aiDebit(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).matches("question:ai-generate:.+");
    }

    private FeignException feignError(int status, String body) {
        return FeignException.errorStatus("aiCall", Request.create(
                        Request.HttpMethod.POST, "/internal/ai/questions/generate", Map.of(), null, null, null),
                status, "error", body.getBytes(StandardCharsets.UTF_8), Map.of());
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl question-service test -Dtest=QuestionAiGatewayTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 QuestionAiGateway`。

- [ ] **Step 3: 实现 QuestionAiGateway**

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/QuestionAiGateway.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiDebitCommand;
import com.fasterxml.jackson.databind.JsonNode;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * question-service 的 AI 触发统一网关：配额幂等扣减 → 调用 ai-service → 失败退款并降级。
 * operationId 契约为 question:{action}:{requestId}（无 entityId 段，与 career 的四段格式区分）；
 * AI 失败永不抛 5xx（返回 generated=false），quotaKey=null 的动作（批改/无配额动作）跳过扣减与退款。
 */
@Component
public class QuestionAiGateway {

    private static final Logger log = LoggerFactory.getLogger(QuestionAiGateway.class);

    private final UserAiQuotaClient userAiQuotaClient;

    public QuestionAiGateway(UserAiQuotaClient userAiQuotaClient) {
        this.userAiQuotaClient = userAiQuotaClient;
    }

    public record AiCallResult(boolean generated, JsonNode payload, String error) {
    }

    /**
     * @param quotaKeyOrNull 配额 key（QuotaKeys 之一）；null 表示该动作不扣配额（AI 批改不扣费）。
     * @param aiCall         实际 AI 调用，返回 data 节点（调用方自行决定调用哪个端点；解析失败抛 BusinessException 即视为 AI 失败）。
     */
    public AiCallResult call(String userId, String quotaKeyOrNull, String action,
                             String requestId, String note, Supplier<JsonNode> aiCall) {
        String rid = normalizeRequestId(requestId);
        String operationId = "question:" + action + ":" + rid;
        if (quotaKeyOrNull != null) {
            debit(userId, new AiDebitCommand(operationId, quotaKeyOrNull, note));
        }
        try {
            JsonNode payload = aiCall.get();
            return new AiCallResult(true, payload, null);
        } catch (BusinessException e) {
            log.warn("AI 调用语义失败 action={} rid={}: {}", action, rid, e.getMessage());
            if (quotaKeyOrNull != null) {
                refundQuietly(userId, operationId, quotaKeyOrNull, note);
            }
            return new AiCallResult(false, null, e.getMessage());
        } catch (FeignException e) {
            log.warn("AI 调用失败 action={} rid={} status={}: {}", action, rid, e.status(), e.getMessage());
            if (quotaKeyOrNull != null) {
                refundQuietly(userId, operationId, quotaKeyOrNull, note);
            }
            return new AiCallResult(false, null, "AI 服务暂不可用，可稍后重试");
        } catch (Exception e) {
            log.warn("AI 调用异常 action={} rid={}", action, rid, e);
            if (quotaKeyOrNull != null) {
                refundQuietly(userId, operationId, quotaKeyOrNull, note);
            }
            return new AiCallResult(false, null, "AI 服务暂不可用，可稍后重试");
        }
    }

    private void debit(String userId, AiDebitCommand command) {
        try {
            unwrap(userAiQuotaClient.aiDebit(userId, command));
        } catch (FeignException e) {
            if (e.status() == 402) {
                throw BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足");
            }
            if (e.status() == 403) {
                throw BusinessException.forbidden("账号已被停用");
            }
            log.error("AI 配额扣减失败 userId={}: {}", userId, e.getMessage());
            throw new BusinessException(503, "USER_SERVICE_UNAVAILABLE", "用户服务暂不可用");
        }
    }

    private void refundQuietly(String userId, String operationId, String quotaKey, String note) {
        try {
            userAiQuotaClient.refundQuietly(userId,
                    new AiDebitCommand(operationId + ":refund", quotaKey, note));
        } catch (Exception e) {
            log.warn("AI 配额退款失败 userId={} operationId={}: {}", userId, operationId, e.getMessage());
        }
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            String code = error == null ? "REMOTE_ERROR" : error.code();
            String message = error == null ? "远程服务返回失败" : error.message();
            throw BusinessException.badRequest(code, message);
        }
        return response.data();
    }

    /** requestId 缺省取 traceId 再缺省 UUID，保证 operationId 总是确定可重试。 */
    static String normalizeRequestId(String requestId) {
        if (requestId != null && !requestId.isBlank()) {
            return requestId.trim();
        }
        String traceId = MDC.get("traceId");
        return traceId != null && !traceId.isBlank() ? traceId : UUID.randomUUID().toString();
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: `QuestionAiGatewayTest` 5 用例与既有用例全部通过。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/question-service; git commit -m "feat(question): QuestionAiGateway 幂等配额扣减/AI 调用/失败退款降级"
```

### Task 7: 刷题会话与作答闭环（sessions CRUD / answers 批改 / self-rating / finish）

**Files:**
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/PracticeSessionView.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/PracticeRecordView.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/PracticeSessionCreateCommand.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/AnswerSubmitCommand.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/SelfRatingCommand.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/AnswerResultView.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/PracticeSessionService.java`
- Modify: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/QuestionPracticeController.java`（构造器追加 PracticeSessionService，追加 5 个端点）
- Modify: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/repository/PracticeSessionRepository.java`（追加 findByUserIdAndStatus）
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/PracticeSessionServiceTest.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/PracticeSessionEndpointTest.java`

**Interfaces:**
- Consumes: Task 3 实体/Repository、Task 5 `RecommendService`、Task 6 `QuestionAiGateway`（含 `normalizeRequestId`）、Task 2 `AiQuestionsClient`。
- Produces（跨计划合同）:
  - Produces 第 4 节"用户端"会话相关 6 个端点（POST/GET practice-sessions、GET detail、POST answers、POST self-rating、POST finish）。
  - `PracticeSessionView.of(...)` / `PracticeRecordView.of(record, question, mapper)`（Task 8/9 组装复用）；`PracticeRecordView.stringList(...)`/`textOr(...)` 包内静态工具（Task 9 weakTags 解析 AI 题标签复用）。
  - 核心行为约定：会话创建即预创建全部 record（题库题 `forBankQuestion`）；作答按 `recordId` 提交且只允许一次（409 `RECORD_ANSWERED`）；AI 批改失败不阻塞落库（`feedbackGenerated=false`）；`referenceAnswer` 未作答不下发；归属校验失败 404；结束幂等。

- [ ] **Step 1: 编写失败测试（Service 层）**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/PracticeSessionServiceTest.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.aiinterview.v2.question.dto.AnswerResultView;
import com.aiinterview.v2.question.dto.AnswerSubmitCommand;
import com.aiinterview.v2.question.dto.PracticeSessionCreateCommand;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.SelfRatingCommand;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PracticeSessionServiceTest {

    private static final String USER_ID = "u-1";

    private PracticeSessionRepository sessionRepository;
    private PracticeRecordRepository recordRepository;
    private QuestionRepository questionRepository;
    private RecommendService recommendService;
    private QuestionAiGateway aiGateway;
    private AiQuestionsClient aiQuestionsClient;
    private PracticeSessionService service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        sessionRepository = mock(PracticeSessionRepository.class);
        recordRepository = mock(PracticeRecordRepository.class);
        questionRepository = mock(QuestionRepository.class);
        recommendService = mock(RecommendService.class);
        aiGateway = mock(QuestionAiGateway.class);
        aiQuestionsClient = mock(AiQuestionsClient.class);
        service = new PracticeSessionService(sessionRepository, recordRepository, questionRepository,
                recommendService, aiGateway, aiQuestionsClient, mapper);
    }

    private Question bankQuestion(String id) {
        return Question.create(id, "admin-1", "题目 " + id, "内容", QuestionType.CODING, "后端开发",
                Difficulty.MEDIUM, List.of("Java"), "参考答案 " + id, QuestionStatus.PUBLISHED);
    }

    @Test
    void 创建推荐会话并预创建全部作答记录() {
        when(recommendService.recommend(eq(USER_ID), eq("p-1"), eq("r-1"), eq(10)))
                .thenReturn(List.of(bankQuestion("q-1"), bankQuestion("q-2")));

        var view = service.create(USER_ID,
                new PracticeSessionCreateCommand("BANK_RECOMMEND", "p-1", "r-1", null, 10));

        ArgumentCaptor<PracticeSession> sessionCaptor = ArgumentCaptor.forClass(PracticeSession.class);
        verify(sessionRepository).save(sessionCaptor.capture());
        assertThat(sessionCaptor.getValue().getSource()).isEqualTo(PracticeSource.BANK_RECOMMEND);
        assertThat(sessionCaptor.getValue().questionIdList()).containsExactly("q-1", "q-2");
        verify(recordRepository).saveAll(argThat(list -> ((List<PracticeRecord>) list).size() == 2));
        assertThat(view.records()).hasSize(2);
        assertThat(view.records().get(0).referenceAnswer()).isNull(); // 未作答不下发参考答案
        assertThat(view.context().path("positionId").asText()).isEqualTo("p-1");
        assertThat(view.context().path("resumeId").asText()).isEqualTo("r-1");
    }

    @Test
    void aiGenerated来源禁止从会话端点创建() {
        assertThatThrownBy(() -> service.create(USER_ID,
                new PracticeSessionCreateCommand("AI_GENERATED", null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("INVALID_SOURCE"));
    }

    @Test
    void manual自选题目过滤非published且全空时返回400() {
        Question draft = Question.create("q-d", "admin-1", "草稿", "", QuestionType.CONCEPT, "",
                Difficulty.MEDIUM, List.of(), "", QuestionStatus.DRAFT);
        when(questionRepository.findByIdIn(List.of("q-d"))).thenReturn(List.of(draft));

        assertThatThrownBy(() -> service.create(USER_ID,
                new PracticeSessionCreateCommand("MANUAL", null, null, List.of("q-d"), null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("QUESTION_NOT_PRACTICABLE"));
    }

    @Test
    void 作答题库题触发批改且作答后下发参考答案() throws Exception {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND,
                null, List.of("q-1"));
        PracticeRecord record = PracticeRecord.forBankQuestion("r-1", "s-1", "q-1");
        when(sessionRepository.findByIdAndUserId("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findByIdAndSessionId("r-1", "s-1")).thenReturn(Optional.of(record));
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(bankQuestion("q-1")));
        when(aiGateway.call(eq(USER_ID), eq(null), eq("feedback"), any(), any(), any()))
                .thenReturn(new QuestionAiGateway.AiCallResult(true,
                        mapper.readTree("{\"generated\":true,\"feedback\":{\"score\":80}}"), null));

        AnswerResultView result = service.answer(USER_ID, "s-1",
                new AnswerSubmitCommand("r-1", "我的作答", "rid-1"));

        assertThat(result.feedbackGenerated()).isTrue();
        assertThat(result.error()).isNull();
        assertThat(result.record().answered()).isTrue();
        assertThat(result.record().referenceAnswer()).isEqualTo("参考答案 q-1");
        assertThat(result.record().aiFeedback().path("score").asInt()).isEqualTo(80);
    }

    @Test
    void 批改失败时作答照常落库且不抛5xx() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND,
                null, List.of("q-1"));
        when(sessionRepository.findByIdAndUserId("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findByIdAndSessionId("r-1", "s-1"))
                .thenReturn(Optional.of(PracticeRecord.forBankQuestion("r-1", "s-1", "q-1")));
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(bankQuestion("q-1")));
        when(aiGateway.call(eq(USER_ID), eq(null), eq("feedback"), any(), any(), any()))
                .thenReturn(new QuestionAiGateway.AiCallResult(false, null, "AI 服务暂不可用，可稍后重试"));

        AnswerResultView result = service.answer(USER_ID, "s-1",
                new AnswerSubmitCommand("r-1", "我的作答", null));

        assertThat(result.feedbackGenerated()).isFalse();
        assertThat(result.error()).isNotBlank();
        assertThat(result.record().answered()).isTrue();
        assertThat(result.record().aiFeedback()).isNull();
    }

    @Test
    void 重复作答与已结束会话返回409() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND,
                null, List.of("q-1"));
        PracticeRecord answered = PracticeRecord.forBankQuestion("r-1", "s-1", "q-1");
        answered.answer("已答过");
        when(sessionRepository.findByIdAndUserId("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findByIdAndSessionId("r-1", "s-1")).thenReturn(Optional.of(answered));
        assertThatThrownBy(() -> service.answer(USER_ID, "s-1", new AnswerSubmitCommand("r-1", "再次作答", null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(409));

        PracticeSession finished = PracticeSession.create("s-2", USER_ID, PracticeSource.MANUAL, null, List.of());
        finished.finish();
        when(sessionRepository.findByIdAndUserId("s-2", USER_ID)).thenReturn(Optional.of(finished));
        assertThatThrownBy(() -> service.answer(USER_ID, "s-2", new AnswerSubmitCommand("r-9", "作答", null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SESSION_FINISHED"));
    }

    @Test
    void 他人会话与记录一律404() {
        when(sessionRepository.findByIdAndUserId("s-1", USER_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.detail(USER_ID, "s-1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SESSION_NOT_FOUND"));

        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND, null, List.of());
        when(sessionRepository.findByIdAndUserId("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findByIdAndSessionId("r-other", "s-1")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.applySelfRating(USER_ID, "s-1", "r-other", new SelfRatingCommand("MASTERED")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("RECORD_NOT_FOUND"));
    }

    @Test
    void 非法自评返回400且合法自评生效() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND, null, List.of());
        when(sessionRepository.findByIdAndUserId("s-1", USER_ID)).thenReturn(Optional.of(session));
        assertThatThrownBy(() -> service.applySelfRating(USER_ID, "s-1", "r-1", new SelfRatingCommand("OK")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("INVALID_SELF_RATING"));

        when(recordRepository.findByIdAndSessionId("r-1", "s-1"))
                .thenReturn(Optional.of(PracticeRecord.forBankQuestion("r-1", "s-1", "q-1")));
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(bankQuestion("q-1")));
        PracticeRecordView view = service.applySelfRating(USER_ID, "s-1", "r-1", new SelfRatingCommand("fuzzy"));
        assertThat(view.selfRating()).isEqualTo("FUZZY");
    }

    @Test
    void 结束会话幂等且AI题记录不触发题库查询() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.AI_GENERATED,
                "{\"requestId\":\"rid\"}", List.of());
        when(sessionRepository.findByIdAndUserId("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findBySessionIdOrderByAnsweredAtAsc("s-1"))
                .thenReturn(List.of(PracticeRecord.forGeneratedQuestion("r-1", "s-1",
                        "{\"title\":\"AI 题\",\"content\":\"描述\",\"type\":\"CODING\",\"difficulty\":\"HARD\",\"tags\":[\"Redis\"],\"referenceAnswer\":\"要点\"}")));

        var view = service.finish(USER_ID, "s-1");
        assertThat(view.status()).isEqualTo("FINISHED");
        assertThat(view.finishedAt()).isNotNull();
        assertThat(view.records().get(0).title()).isEqualTo("AI 题");
        verify(questionRepository, never()).findById(any());
    }
}
```

- [ ] **Step 2: 编写失败测试（Endpoint 层）**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/PracticeSessionEndpointTest.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.question.dto.PracticeSessionCreateCommand;
import com.aiinterview.v2.question.dto.PracticeSessionView;
import com.aiinterview.v2.question.service.PracticeSessionService;
import com.aiinterview.v2.question.service.RecommendService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PracticeSessionEndpointTest {

    private PracticeSessionService practiceSessionService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        practiceSessionService = mock(PracticeSessionService.class);
        RecommendService recommendService = mock(RecommendService.class);
        QuestionPracticeController controller = new QuestionPracticeController(recommendService, practiceSessionService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 创建刷题会话返回会话视图() throws Exception {
        when(practiceSessionService.create(eq("u-1"), any(PracticeSessionCreateCommand.class)))
                .thenReturn(new PracticeSessionView("s-1", "BANK_RECOMMEND", "ONGOING", null,
                        java.time.Instant.now(), null,
                        List.of(new com.aiinterview.v2.question.dto.PracticeRecordView("r-1", "s-1", "q-1",
                                null, "题目", "内容", "CODING", "MEDIUM", List.of("Java"), null,
                                "", null, null, false, null, false))));

        mockMvc.perform(post("/api/v2/questions/practice-sessions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"BANK_RECOMMEND\",\"size\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("s-1"))
                .andExpect(jsonPath("$.data.status").value("ONGOING"))
                .andExpect(jsonPath("$.data.records[0].questionId").value("q-1"))
                .andExpect(jsonPath("$.data.records[0].referenceAnswer").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void 未登录创建会话返回401() throws Exception {
        UserContext.clear();
        mockMvc.perform(post("/api/v2/questions/practice-sessions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
    }
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 PracticeSessionService / PracticeSessionView / AnswerResultView` 及 `QuestionPracticeController` 构造器不匹配。

- [ ] **Step 4: 实现 DTO（6 个文件）**

创建 `PracticeSessionView.java`：

```java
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
```

创建 `PracticeRecordView.java`：

```java
package com.aiinterview.v2.question.dto;

import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.Question;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 作答记录视图（含题面）。题库题取 Question 实体；AI 题从 generatedQuestionJson 宽容提取；
 * referenceAnswer 仅在已作答时下发（未作答为 null，防泄题）；generatedQuestion 为 AI 原始题 JSON（溯源展示）。
 */
public record PracticeRecordView(String id, String sessionId, String questionId, JsonNode generatedQuestion,
                                 String title, String content, String type, String difficulty, List<String> tags,
                                 String referenceAnswer, String userAnswer, String selfRating, JsonNode aiFeedback,
                                 boolean answered, Instant answeredAt, boolean adopted) {

    public static PracticeRecordView of(PracticeRecord record, Question question, ObjectMapper mapper) {
        JsonNode generated = null;
        if (record.getGeneratedQuestionJson() != null) {
            try {
                generated = mapper.readTree(record.getGeneratedQuestionJson());
            } catch (Exception ignored) {
                generated = null;
            }
        }
        boolean answered = record.isAnswered();
        String title;
        String content;
        String type;
        String difficulty;
        List<String> tags;
        String referenceAnswer = null;
        if (question != null) {
            title = question.getTitle();
            content = question.getContent();
            type = question.getType().name();
            difficulty = question.getDifficulty().name();
            tags = question.tagList();
            if (answered) {
                referenceAnswer = question.getReferenceAnswer();
            }
        } else if (generated != null && generated.isObject()) {
            title = textOr(generated, "title", "");
            content = textOr(generated, "content", "");
            type = textOr(generated, "type", "CONCEPT");
            difficulty = textOr(generated, "difficulty", "MEDIUM");
            tags = stringList(generated.path("tags"));
            if (answered) {
                referenceAnswer = textOr(generated, "referenceAnswer", null);
            }
        } else {
            title = "题目已删除";
            content = "";
            type = "CONCEPT";
            difficulty = "MEDIUM";
            tags = List.of();
        }
        JsonNode aiFeedback = null;
        if (record.getAiFeedbackJson() != null) {
            try {
                aiFeedback = mapper.readTree(record.getAiFeedbackJson());
            } catch (Exception ignored) {
                aiFeedback = null;
            }
        }
        return new PracticeRecordView(record.getId(), record.getSessionId(), record.getQuestionId(), generated,
                title, content, type, difficulty, tags, referenceAnswer, record.getUserAnswer(),
                record.getSelfRating() == null ? null : record.getSelfRating().name(),
                aiFeedback, answered, record.getAnsweredAt(), record.isAdopted());
    }

    static String textOr(JsonNode node, String field, String fallback) {
        JsonNode value = node.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : fallback;
    }

    static List<String> stringList(JsonNode array) {
        List<String> result = new ArrayList<>();
        if (array.isArray()) {
            array.forEach(item -> {
                if (item.isTextual() && !item.asText().isBlank()) {
                    result.add(item.asText());
                }
            });
        }
        return result;
    }
}
```

创建 `PracticeSessionCreateCommand.java`：

```java
package com.aiinterview.v2.question.dto;

import java.util.List;

/**
 * 刷题会话创建命令。source：BANK_RECOMMEND（按推荐选题，size 生效）/ MANUAL（自选 questionIds，必填非空）；
 * AI_GENERATED 禁止从此端点创建（走 /questions/ai-generate）。
 */
public record PracticeSessionCreateCommand(String source, String positionId, String resumeId,
                                           List<String> questionIds, Integer size) {
}
```

创建 `AnswerSubmitCommand.java`：

```java
package com.aiinterview.v2.question.dto;

import jakarta.validation.constraints.NotBlank;

/** 作答提交命令：recordId 定位预创建记录；requestId 用于 AI 批改幂等（可选）。 */
public record AnswerSubmitCommand(
        @NotBlank(message = "recordId 不能为空") String recordId,
        @NotBlank(message = "作答内容不能为空") String userAnswer,
        String requestId) {
}
```

创建 `SelfRatingCommand.java`：

```java
package com.aiinterview.v2.question.dto;

import jakarta.validation.constraints.NotBlank;

/** 自评命令：MASTERED / FUZZY / FAILED 之一（非法值由 Service 转 400 INVALID_SELF_RATING）。 */
public record SelfRatingCommand(@NotBlank(message = "selfRating 不能为空") String selfRating) {
}
```

创建 `AnswerResultView.java`：

```java
package com.aiinterview.v2.question.dto;

/** 作答提交结果：AI 批改失败时 feedbackGenerated=false 且 error 带说明（作答本身已落库）。 */
public record AnswerResultView(PracticeRecordView record, boolean feedbackGenerated, String error) {
}
```

- [ ] **Step 5: 实现 PracticeSessionService 与 Repository 追加**

修改 `PracticeSessionRepository.java`，在 `Page<PracticeSession> findByUserId(String userId, Pageable pageable);` 之后追加：

```java
    Page<PracticeSession> findByUserIdAndStatus(String userId, com.aiinterview.v2.question.entity.PracticeSessionStatus status,
                                                Pageable pageable);
```

（若偏好 import 风格，可在文件头追加 `import com.aiinterview.v2.question.entity.PracticeSessionStatus;` 后写为 `findByUserIdAndStatus(String userId, PracticeSessionStatus status, Pageable pageable);`——两种写法等价，任选其一。）

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/PracticeSessionService.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient.FeedbackCommand;
import com.aiinterview.v2.question.dto.AnswerResultView;
import com.aiinterview.v2.question.dto.AnswerSubmitCommand;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.PracticeSessionCreateCommand;
import com.aiinterview.v2.question.dto.PracticeSessionView;
import com.aiinterview.v2.question.dto.SelfRatingCommand;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSessionStatus;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.SelfRating;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 刷题会话闭环：创建（预创建全部 record）→ 列表/详情 → 逐题作答（AI 批改）→ 自评 → 结束。
 * 约束：AI 批改失败不阻塞作答落库（feedbackGenerated=false，永不抛 5xx）；
 * 作答按 recordId 提交且只允许一次；会话/记录归属校验失败一律 404。
 */
@Service
public class PracticeSessionService {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 50;

    private final PracticeSessionRepository sessionRepository;
    private final PracticeRecordRepository recordRepository;
    private final QuestionRepository questionRepository;
    private final RecommendService recommendService;
    private final QuestionAiGateway aiGateway;
    private final AiQuestionsClient aiQuestionsClient;
    private final ObjectMapper mapper;

    public PracticeSessionService(PracticeSessionRepository sessionRepository,
                                  PracticeRecordRepository recordRepository,
                                  QuestionRepository questionRepository,
                                  RecommendService recommendService,
                                  QuestionAiGateway aiGateway,
                                  AiQuestionsClient aiQuestionsClient,
                                  ObjectMapper mapper) {
        this.sessionRepository = sessionRepository;
        this.recordRepository = recordRepository;
        this.questionRepository = questionRepository;
        this.recommendService = recommendService;
        this.aiGateway = aiGateway;
        this.aiQuestionsClient = aiQuestionsClient;
        this.mapper = mapper;
    }

    @Transactional
    public PracticeSessionView create(String userId, PracticeSessionCreateCommand command) {
        PracticeSource source = PracticeSource.parseOrDefault(command.source(), PracticeSource.BANK_RECOMMEND);
        if (source == PracticeSource.AI_GENERATED) {
            throw BusinessException.badRequest("INVALID_SOURCE", "AI 生题会话请使用 POST /questions/ai-generate 创建");
        }
        List<Question> questions;
        if (source == PracticeSource.MANUAL) {
            if (command.questionIds() == null || command.questionIds().isEmpty()) {
                throw BusinessException.badRequest("EMPTY_QUESTION_IDS", "自选刷题必须携带 questionIds");
            }
            List<Question> selected = questionRepository.findByIdIn(command.questionIds());
            questions = selected.stream().filter(q -> q.getStatus() == QuestionStatus.PUBLISHED).toList();
            if (questions.isEmpty()) {
                throw BusinessException.badRequest("QUESTION_NOT_PRACTICABLE", "所选题目均不可练习（需 PUBLISHED 状态）");
            }
        } else {
            questions = recommendService.recommend(userId, command.positionId(), command.resumeId(), command.size());
            if (questions.isEmpty()) {
                throw BusinessException.badRequest("EMPTY_BANK", "题库暂无可推荐题目，请先发布题目或使用 AI 生题");
            }
        }
        ObjectNode context = mapper.createObjectNode();
        if (command.positionId() != null && !command.positionId().isBlank()) {
            context.put("positionId", command.positionId());
        }
        if (command.resumeId() != null && !command.resumeId().isBlank()) {
            context.put("resumeId", command.resumeId());
        }
        PracticeSession session = PracticeSession.create(UUID.randomUUID().toString(), userId, source,
                context.size() == 0 ? null : context.toString(),
                questions.stream().map(Question::getId).toList());
        sessionRepository.save(session);

        // 会话创建即预创建全部作答记录：作答按 recordId 提交，天然防重复且会话可恢复
        List<PracticeRecord> records = new ArrayList<>();
        List<PracticeRecordView> views = new ArrayList<>();
        for (Question question : questions) {
            PracticeRecord record = PracticeRecord.forBankQuestion(UUID.randomUUID().toString(),
                    session.getId(), question.getId());
            records.add(record);
            views.add(PracticeRecordView.of(record, question, mapper));
        }
        recordRepository.saveAll(records);
        return PracticeSessionView.of(session, views, mapper);
    }

    @Transactional(readOnly = true)
    public List<PracticeSessionView> list(String userId, String status, int page, int size) {
        int safeSize = Math.min(Math.max(size <= 0 ? DEFAULT_PAGE_SIZE : size, 1), MAX_PAGE_SIZE);
        PageRequest pageRequest = PageRequest.of(Math.max(page, 0), safeSize,
                Sort.by(Sort.Direction.DESC, "createdAt"));
        PracticeSessionStatus filter = parseStatus(status);
        Page<PracticeSession> result = filter == null
                ? sessionRepository.findByUserId(userId, pageRequest)
                : sessionRepository.findByUserIdAndStatus(userId, filter, pageRequest);
        return result.getContent().stream()
                .map(session -> PracticeSessionView.of(session, mapper))
                .toList();
    }

    @Transactional(readOnly = true)
    public PracticeSessionView detail(String userId, String sessionId) {
        PracticeSession session = requireSession(userId, sessionId);
        List<PracticeRecordView> records = recordRepository.findBySessionIdOrderByAnsweredAtAsc(sessionId).stream()
                .map(record -> PracticeRecordView.of(record,
                        record.getQuestionId() == null ? null
                                : questionRepository.findById(record.getQuestionId()).orElse(null),
                        mapper))
                .toList();
        return PracticeSessionView.of(session, records, mapper);
    }

    @Transactional
    public AnswerResultView answer(String userId, String sessionId, AnswerSubmitCommand command) {
        PracticeSession session = requireSession(userId, sessionId);
        if (!session.isOngoing()) {
            throw BusinessException.conflict("SESSION_FINISHED", "刷题会话已结束，不能再作答");
        }
        PracticeRecord record = recordRepository.findByIdAndSessionId(command.recordId(), sessionId)
                .orElseThrow(() -> BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在"));
        if (record.isAnswered()) {
            throw BusinessException.conflict("RECORD_ANSWERED", "该题已作答，可在原记录上进行自评");
        }
        String questionType = null;
        String referenceAnswer = null;
        JsonNode questionJson = null;
        Question bankQuestion = null;
        if (record.getQuestionId() != null) {
            bankQuestion = questionRepository.findById(record.getQuestionId())
                    .orElseThrow(() -> BusinessException.notFound("QUESTION_NOT_FOUND", "题目不存在或已删除"));
            questionType = bankQuestion.getType().name();
            referenceAnswer = bankQuestion.getReferenceAnswer();
            questionJson = questionToJson(bankQuestion);
        } else if (record.getGeneratedQuestionJson() != null) {
            questionJson = readTree(record.getGeneratedQuestionJson());
            if (questionJson != null) {
                questionType = textOrNull(questionJson, "type");
                referenceAnswer = textOrNull(questionJson, "referenceAnswer");
            }
        } else {
            throw BusinessException.badRequest("RECORD_NO_QUESTION", "该记录未关联任何题目");
        }
        // AI 批改：不扣配额（quotaKey=null），requestId 幂等；失败不阻塞作答落库
        String rid = QuestionAiGateway.normalizeRequestId(command.requestId());
        QuestionAiGateway.AiCallResult result = aiGateway.call(userId, null, "feedback", rid, "作答批改",
                () -> unwrapAi(aiQuestionsClient.feedback(new FeedbackCommand(userId, record.getId(),
                        questionJson, questionType, command.userAnswer(), referenceAnswer))));
        record.answer(command.userAnswer());
        if (result.generated() && result.payload() != null) {
            record.attachFeedback(result.payload().path("feedback").toString());
        }
        recordRepository.save(record);
        PracticeRecordView view = PracticeRecordView.of(record, bankQuestion, mapper);
        return new AnswerResultView(view, result.generated(), result.error());
    }

    @Transactional
    public PracticeRecordView applySelfRating(String userId, String sessionId, String recordId,
                                              SelfRatingCommand command) {
        requireSession(userId, sessionId);
        PracticeRecord record = recordRepository.findByIdAndSessionId(recordId, sessionId)
                .orElseThrow(() -> BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在"));
        SelfRating rating = SelfRating.parse(command.selfRating());
        if (rating == null) {
            throw BusinessException.badRequest("INVALID_SELF_RATING", "自评必须为 MASTERED / FUZZY / FAILED 之一");
        }
        record.applySelfRating(rating);
        recordRepository.save(record);
        return PracticeRecordView.of(record,
                record.getQuestionId() == null ? null
                        : questionRepository.findById(record.getQuestionId()).orElse(null),
                mapper);
    }

    @Transactional
    public PracticeSessionView finish(String userId, String sessionId) {
        PracticeSession session = requireSession(userId, sessionId);
        session.finish(); // 幂等：已 FINISHED 不再变更 finishedAt
        sessionRepository.save(session);
        List<PracticeRecordView> records = recordRepository.findBySessionIdOrderByAnsweredAtAsc(sessionId).stream()
                .map(record -> PracticeRecordView.of(record,
                        record.getQuestionId() == null ? null
                                : questionRepository.findById(record.getQuestionId()).orElse(null),
                        mapper))
                .toList();
        return PracticeSessionView.of(session, records, mapper);
    }

    private PracticeSession requireSession(String userId, String sessionId) {
        return sessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> BusinessException.notFound("SESSION_NOT_FOUND", "刷题会话不存在"));
    }

    private JsonNode unwrapAi(ApiResponse<JsonNode> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            throw BusinessException.badRequest(error == null ? "AI_UNAVAILABLE" : error.code(),
                    error == null ? "AI 服务返回失败" : error.message());
        }
        return response.data();
    }

    private JsonNode questionToJson(Question question) {
        ObjectNode node = mapper.createObjectNode();
        node.put("questionId", question.getId());
        node.put("title", question.getTitle());
        node.put("content", question.getContent());
        node.put("type", question.getType().name());
        node.put("difficulty", question.getDifficulty().name());
        node.set("tags", mapper.valueToTree(question.tagList()));
        node.put("referenceAnswer", question.getReferenceAnswer());
        return node;
    }

    private JsonNode readTree(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    private PracticeSessionStatus parseStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return PracticeSessionStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "非法的会话状态：" + value);
        }
    }
}
```

- [ ] **Step 6: 修改 QuestionPracticeController**

在 `QuestionPracticeController.java` 中：

1. 字段与构造器追加 `PracticeSessionService`（保持 `RecommendService` 为第一个参数）：

```java
    private final RecommendService recommendService;
    private final PracticeSessionService practiceSessionService;

    public QuestionPracticeController(RecommendService recommendService,
                                      PracticeSessionService practiceSessionService) {
        this.recommendService = recommendService;
        this.practiceSessionService = practiceSessionService;
    }
```

2. imports 追加：

```java
import com.aiinterview.v2.question.dto.AnswerResultView;
import com.aiinterview.v2.question.dto.AnswerSubmitCommand;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.PracticeSessionCreateCommand;
import com.aiinterview.v2.question.dto.PracticeSessionView;
import com.aiinterview.v2.question.dto.SelfRatingCommand;
import com.aiinterview.v2.question.service.PracticeSessionService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
```

3. 在 `recommend()` 方法之后追加：

```java
    @PostMapping("/practice-sessions")
    public ApiResponse<PracticeSessionView> createSession(@Valid @RequestBody PracticeSessionCreateCommand command) {
        return ApiResponse.ok(practiceSessionService.create(UserContext.requireUserId(), command));
    }

    @GetMapping("/practice-sessions")
    public ApiResponse<List<PracticeSessionView>> listSessions(@RequestParam(required = false) String status,
                                                               @RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(practiceSessionService.list(UserContext.requireUserId(), status, page, size));
    }

    @GetMapping("/practice-sessions/{sessionId}")
    public ApiResponse<PracticeSessionView> sessionDetail(@PathVariable String sessionId) {
        return ApiResponse.ok(practiceSessionService.detail(UserContext.requireUserId(), sessionId));
    }

    @PostMapping("/practice-sessions/{sessionId}/answers")
    public ApiResponse<AnswerResultView> answer(@PathVariable String sessionId,
                                                @Valid @RequestBody AnswerSubmitCommand command) {
        return ApiResponse.ok(practiceSessionService.answer(UserContext.requireUserId(), sessionId, command));
    }

    @PostMapping("/practice-sessions/{sessionId}/records/{recordId}/self-rating")
    public ApiResponse<PracticeRecordView> selfRating(@PathVariable String sessionId,
                                                      @PathVariable String recordId,
                                                      @Valid @RequestBody SelfRatingCommand command) {
        return ApiResponse.ok(practiceSessionService.applySelfRating(UserContext.requireUserId(),
                sessionId, recordId, command));
    }

    @PostMapping("/practice-sessions/{sessionId}/finish")
    public ApiResponse<PracticeSessionView> finish(@PathVariable String sessionId) {
        return ApiResponse.ok(practiceSessionService.finish(UserContext.requireUserId(), sessionId));
    }
```

- [ ] **Step 7: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: 全部测试通过（新增 `PracticeSessionServiceTest` 9 用例 + `PracticeSessionEndpointTest` 2 用例）。

- [ ] **Step 8: 提交**

```powershell
git add springcloud-v2/services/question-service; git commit -m "feat(question): 刷题会话闭环（预创建记录/作答批改/自评/结束）"
```

---

### Task 8: AI 生题 + 采纳入库（ai-generate / adopt）

**Files:**
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/AiGenerateCommand.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/AiGenerateView.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/AiGenerateService.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/QuestionAiGenerateController.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/AiGenerateServiceTest.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/QuestionAiGenerateEndpointTest.java`

**Interfaces:**
- Consumes: Task 6 `QuestionAiGateway`（`AI_QUESTION_GEN` 配额）、Task 2 `AiQuestionsClient.generateQuestionSet`、计划① `CareerInternalClient`（预取 positionAnalysis/resumeProfile）、Task 3 `Question.adopt`/`PracticeRecord.forGeneratedQuestion`、Task 7 `PracticeRecordView`。
- Produces（跨计划合同）:
  - `POST /questions/ai-generate` 与 `POST /practice-records/{recordId}/adopt`（Produces 第 4 节用户端）。
  - `AiGenerateService.generate(userId, AiGenerateCommand)` / `adopt(userId, recordId)`（计划④智能体工具 `generate_question_set` 的执行后端）。
  - 溯源硬约束的落地：AI 题组只写 `PracticeRecord.generatedQuestionJson`（`verify(questionRepository, never()).save(...)` 由测试锁定）；adopt 才创建 `AI_ADOPTED`/`PUBLISHED` 题目并回写 `record.questionId`（重复 adopt 幂等返回已有题目）。
  - 生题 operationId：`question:ai-generate:{requestId}`，失败自动退款；contextJson 记录 `positionId/resumeId/requestId/count/types`。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/AiGenerateServiceTest.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.aiinterview.v2.question.dto.AiGenerateCommand;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionSource;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.Request;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiGenerateServiceTest {

    private static final String USER_ID = "u-1";

    private PracticeSessionRepository sessionRepository;
    private PracticeRecordRepository recordRepository;
    private QuestionRepository questionRepository;
    private CareerInternalClient careerInternalClient;
    private QuestionAiGateway aiGateway;
    private com.aiinterview.v2.common.feign.client.AiQuestionsClient aiQuestionsClient;
    private AiGenerateService service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        sessionRepository = mock(PracticeSessionRepository.class);
        recordRepository = mock(PracticeRecordRepository.class);
        questionRepository = mock(QuestionRepository.class);
        careerInternalClient = mock(CareerInternalClient.class);
        aiGateway = mock(QuestionAiGateway.class);
        aiQuestionsClient = mock(com.aiinterview.v2.common.feign.client.AiQuestionsClient.class);
        service = new AiGenerateService(sessionRepository, recordRepository, questionRepository,
                careerInternalClient, aiGateway, aiQuestionsClient, mapper);
    }

    @Test
    void 生题成功创建AI会话与预创建记录且不写题库() throws Exception {
        String questionSet = """
                {"generated":true,"questions":[
                  {"title":"设计短链服务","content":"给出架构","type":"SYSTEM_DESIGN","difficulty":"HARD","tags":["系统设计"],"referenceAnswer":"要点"},
                  {"title":"HashMap 原理","content":"描述底层结构","type":"CODING","difficulty":"MEDIUM","tags":["Java"],"referenceAnswer":"要点"}
                ]}""";
        when(aiGateway.call(eq(USER_ID), eq(QuotaKeys.AI_QUESTION_GEN), eq("ai-generate"), eq("rid-1"),
                any(), any()))
                .thenReturn(new QuestionAiGateway.AiCallResult(true, mapper.readTree(questionSet), null));
        when(careerInternalClient.position("p-1", USER_ID))
                .thenThrow(feignError(503, "{}"));  // 预取失败宽容降级，不阻塞生题

        AiGenerateView view = service.generate(USER_ID,
                new AiGenerateCommand("p-1", null, 2, List.of("CODING"), "rid-1"));

        assertThat(view.generated()).isTrue();
        assertThat(view.sessionId()).isNotBlank();
        assertThat(view.records()).hasSize(2);
        assertThat(view.records().get(0).generatedQuestion()).isNotNull();
        verify(questionRepository, never()).save(any());  // AI 题永不入题库
        ArgumentCaptor<PracticeSession> sessionCaptor = ArgumentCaptor.forClass(PracticeSession.class);
        verify(sessionRepository).save(sessionCaptor.capture());
        assertThat(sessionCaptor.getValue().getSource()).isEqualTo(PracticeSource.AI_GENERATED);
        assertThat(sessionCaptor.getValue().getContextJson()).contains("\"requestId\":\"rid-1\"");
        verify(recordRepository).saveAll(argThat(list -> ((List<PracticeRecord>) list).size() == 2));
    }

    @Test
    void 配额不足402冒泡且不创建会话() {
        when(aiGateway.call(eq(USER_ID), eq(QuotaKeys.AI_QUESTION_GEN), eq("ai-generate"), any(),
                any(), any()))
                .thenThrow(BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足"));

        assertThatThrownBy(() -> service.generate(USER_ID, new AiGenerateCommand(null, null, 5, null, "rid-2")))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(402));
        verify(sessionRepository, never()).save(any());
    }

    @Test
    void AI失败返回generatedFalse且无会话() {
        when(aiGateway.call(eq(USER_ID), eq(QuotaKeys.AI_QUESTION_GEN), eq("ai-generate"), any(),
                any(), any()))
                .thenReturn(new QuestionAiGateway.AiCallResult(false, null, "AI 服务暂不可用，可稍后重试"));

        AiGenerateView view = service.generate(USER_ID, new AiGenerateCommand(null, null, null, null, null));

        assertThat(view.generated()).isFalse();
        assertThat(view.error()).isNotBlank();
        assertThat(view.sessionId()).isNull();
        assertThat(view.records()).isEmpty();
        verify(sessionRepository, never()).save(any());
    }

    @Test
    void 采纳成功入库为AI_ADOPTED且直接发布并回写记录() throws Exception {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.AI_GENERATED,
                "{\"requestId\":\"rid\"}", List.of());
        PracticeRecord record = PracticeRecord.forGeneratedQuestion("r-1", "s-1",
                "{\"title\":\"AI 题\",\"content\":\"描述\",\"type\":\"CODING\",\"tags\":[\"Redis\"],\"referenceAnswer\":\"要点\"}");
        when(recordRepository.findById("r-1")).thenReturn(Optional.of(record));
        when(sessionRepository.findById("s-1")).thenReturn(Optional.of(session));

        Question adopted = service.adopt(USER_ID, "r-1");

        assertThat(adopted.getSource()).isEqualTo(QuestionSource.AI_ADOPTED);
        assertThat(adopted.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(adopted.getCreatedBy()).isEqualTo(USER_ID);
        assertThat(record.isAdopted()).isTrue();
        verify(questionRepository).save(any(Question.class));
        verify(recordRepository).save(record);
    }

    @Test
    void 重复采纳幂等返回已有题目() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.AI_GENERATED, null, List.of());
        PracticeRecord record = PracticeRecord.forGeneratedQuestion("r-1", "s-1", "{\"title\":\"AI 题\"}");
        record.markAdopted("q-exist");
        Question existing = Question.adopt("q-exist", USER_ID, "AI 题", "描述",
                com.aiinterview.v2.question.entity.QuestionType.CODING, List.of(), "要点");
        when(recordRepository.findById("r-1")).thenReturn(Optional.of(record));
        when(sessionRepository.findById("s-1")).thenReturn(Optional.of(session));
        when(questionRepository.findById("q-exist")).thenReturn(Optional.of(existing));

        Question result = service.adopt(USER_ID, "r-1");

        assertThat(result.getId()).isEqualTo("q-exist");
        verify(questionRepository, never()).save(any());  // 幂等：不重复建题
    }

    @Test
    void 非AI题与他人的记录分别400与404() {
        PracticeRecord bankRecord = PracticeRecord.forBankQuestion("r-2", "s-2", "q-1");
        when(recordRepository.findById("r-2")).thenReturn(Optional.of(bankRecord));
        when(sessionRepository.findById("s-2")).thenReturn(Optional.of(
                PracticeSession.create("s-2", USER_ID, PracticeSource.MANUAL, null, List.of("q-1"))));
        assertThatThrownBy(() -> service.adopt(USER_ID, "r-2"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("NOT_AI_QUESTION"));

        when(recordRepository.findById("r-3")).thenReturn(Optional.of(
                PracticeRecord.forGeneratedQuestion("r-3", "s-3", "{\"title\":\"别人的 AI 题\"}")));
        when(sessionRepository.findById("s-3")).thenReturn(Optional.of(
                PracticeSession.create("s-3", "u-other", PracticeSource.AI_GENERATED, null, List.of())));
        assertThatThrownBy(() -> service.adopt(USER_ID, "r-3"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("RECORD_NOT_FOUND"));
    }

    private FeignException feignError(int status, String body) {
        return FeignException.errorStatus("careerCall", Request.create(
                        Request.HttpMethod.GET, "/internal/career/positions/p-1", Map.of(), null, null, null),
                status, "error", body.getBytes(StandardCharsets.UTF_8), Map.of());
    }
}
```

> 说明：第一个用例依赖 `ApiResponse` 的静态导入不需要；`ApiResponse.ok` 仅在 `unwrapAi` 内部路径使用，而 gateway 已被 mock，故不需要 mock `aiQuestionsClient` 返回。`argThat` 处 unchecked 转型由测试注释容忍（javac 仅警告不失败）。

- [ ] **Step 2: 编写失败测试（Endpoint 层）**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/QuestionAiGenerateEndpointTest.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.service.AiGenerateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class QuestionAiGenerateEndpointTest {

    private AiGenerateService aiGenerateService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        aiGenerateService = mock(AiGenerateService.class);
        QuestionAiGenerateController controller = new QuestionAiGenerateController(aiGenerateService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void ai生题成功返回会话与记录() throws Exception {
        when(aiGenerateService.generate(eq("u-1"), any()))
                .thenReturn(new AiGenerateView(true, "s-1", List.of(), null));

        mockMvc.perform(post("/api/v2/questions/ai-generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"count\":5,\"types\":[\"CODING\"],\"requestId\":\"rid-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.generated").value(true))
                .andExpect(jsonPath("$.data.sessionId").value("s-1"));
    }

    @Test
    void ai生题失败返回generatedFalse而非5xx() throws Exception {
        when(aiGenerateService.generate(eq("u-1"), any()))
                .thenReturn(new AiGenerateView(false, null, List.of(), "AI 服务暂不可用，可稍后重试"));

        mockMvc.perform(post("/api/v2/questions/ai-generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.generated").value(false))
                .andExpect(jsonPath("$.data.error").isNotEmpty());
    }
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 AiGenerateService / AiGenerateView / QuestionAiGenerateController`。

- [ ] **Step 4: 实现 DTO 与 AiGenerateService**

创建 `AiGenerateCommand.java`：

```java
package com.aiinterview.v2.question.dto;

import java.util.List;

/** AI 生题命令：count 1~10（缺省 5）；types 期望题型（非法值忽略，空 = 模型自由搭配）；requestId 幂等。 */
public record AiGenerateCommand(String positionId, String resumeId, Integer count,
                                List<String> types, String requestId) {
}
```

创建 `AiGenerateView.java`：

```java
package com.aiinterview.v2.question.dto;

import java.util.List;

/**
 * AI 生题结果。generated=false 时 sessionId 为 null、records 为空、error 带说明（配额已退款，可重试）；
 * records 为按题组预创建的作答记录（题面来自 AI，referenceAnswer 未作答为 null）。
 */
public record AiGenerateView(boolean generated, String sessionId, List<PracticeRecordView> records, String error) {
}
```

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/AiGenerateService.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient.QuestionGenCommand;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerResumeProfilePayload;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.aiinterview.v2.question.dto.AiGenerateCommand;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * AI 生题与采纳入库。溯源硬约束：AI 题组永不写 Question 表，只随会话预创建进
 * PracticeRecord.generatedQuestionJson；用户采纳（adopt）才以 AI_ADOPTED/PUBLISHED 入库并回写
 * record.questionId（重复采纳幂等返回已有题目）。
 * 生题配额 key=aiQuestionGen，operationId=question:ai-generate:{requestId}，AI 失败由网关退款并返回 generated=false。
 */
@Service
public class AiGenerateService {

    private static final Logger log = LoggerFactory.getLogger(AiGenerateService.class);
    static final int DEFAULT_COUNT = 5;
    static final int MAX_COUNT = 10;
    private static final int TITLE_FALLBACK_LENGTH = 60;

    private final PracticeSessionRepository sessionRepository;
    private final PracticeRecordRepository recordRepository;
    private final QuestionRepository questionRepository;
    private final CareerInternalClient careerInternalClient;
    private final QuestionAiGateway aiGateway;
    private final AiQuestionsClient aiQuestionsClient;
    private final ObjectMapper mapper;

    public AiGenerateService(PracticeSessionRepository sessionRepository,
                             PracticeRecordRepository recordRepository,
                             QuestionRepository questionRepository,
                             CareerInternalClient careerInternalClient,
                             QuestionAiGateway aiGateway,
                             AiQuestionsClient aiQuestionsClient,
                             ObjectMapper mapper) {
        this.sessionRepository = sessionRepository;
        this.recordRepository = recordRepository;
        this.questionRepository = questionRepository;
        this.careerInternalClient = careerInternalClient;
        this.aiGateway = aiGateway;
        this.aiQuestionsClient = aiQuestionsClient;
        this.mapper = mapper;
    }

    public AiGenerateView generate(String userId, AiGenerateCommand command) {
        int count = command.count() == null || command.count() <= 0
                ? DEFAULT_COUNT : Math.min(command.count(), MAX_COUNT);
        List<String> types = command.types() == null ? List.of()
                : command.types().stream()
                        .map(type -> QuestionType.parseOrDefault(type, null))
                        .filter(type -> type != null)
                        .map(type -> type.name())
                        .distinct()
                        .toList();
        String rid = QuestionAiGateway.normalizeRequestId(command.requestId());
        JsonNode positionAnalysis = fetchPositionAnalysis(userId, command.positionId());
        JsonNode resumeProfile = fetchResumeProfile(userId, command.resumeId());

        // 解析与校验放进 Supplier：空题组/解析失败抛 BusinessException → 网关视为 AI 失败统一退款
        QuestionAiGateway.AiCallResult result = aiGateway.call(userId, QuotaKeys.AI_QUESTION_GEN,
                "ai-generate", rid, "AI 生题",
                () -> parseQuestionSet(aiQuestionsClient.generateQuestionSet(new QuestionGenCommand(
                        userId, rid, positionAnalysis, resumeProfile, count, types.isEmpty() ? null : types))));
        if (!result.generated()) {
            return new AiGenerateView(false, null, List.of(), result.error());
        }
        List<String> questionJsons = new ArrayList<>();
        for (JsonNode question : result.payload().path("questions")) {
            if (question.isObject() && !question.path("content").asText("").isBlank()) {
                questionJsons.add(question.toString());
            }
        }
        if (questionJsons.isEmpty()) {
            return new AiGenerateView(false, null, List.of(), "AI 未产出有效题目，可稍后重试");
        }
        ObjectNode context = mapper.createObjectNode();
        if (command.positionId() != null && !command.positionId().isBlank()) {
            context.put("positionId", command.positionId());
        }
        if (command.resumeId() != null && !command.resumeId().isBlank()) {
            context.put("resumeId", command.resumeId());
        }
        context.put("requestId", rid);
        context.put("count", count);
        if (!types.isEmpty()) {
            context.set("types", mapper.valueToTree(types));
        }
        PracticeSession session = PracticeSession.create(UUID.randomUUID().toString(), userId,
                PracticeSource.AI_GENERATED, context.toString(), List.of());
        sessionRepository.save(session);
        List<PracticeRecord> records = new ArrayList<>();
        List<PracticeRecordView> views = new ArrayList<>();
        for (String questionJson : questionJsons) {
            PracticeRecord record = PracticeRecord.forGeneratedQuestion(UUID.randomUUID().toString(),
                    session.getId(), questionJson);
            records.add(record);
            views.add(PracticeRecordView.of(record, null, mapper));
        }
        recordRepository.saveAll(records);
        return new AiGenerateView(true, session.getId(), views, null);
    }

    @Transactional
    public QuestionView adopt(String userId, String recordId) {
        PracticeRecord record = recordRepository.findById(recordId)
                .orElseThrow(() -> BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在"));
        PracticeSession session = sessionRepository.findById(record.getSessionId())
                .orElseThrow(() -> BusinessException.notFound("SESSION_NOT_FOUND", "刷题会话不存在"));
        if (!session.getUserId().equals(userId)) {
            throw BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在");
        }
        if (record.getGeneratedQuestionJson() == null) {
            throw BusinessException.badRequest("NOT_AI_QUESTION", "仅 AI 生成的题目可采纳入库");
        }
        // 幂等：已采纳（含题库题仍存在）直接返回，不重复建题；题目被后台删除时重建并重新回写
        if (record.isAdopted()) {
            Question existing = questionRepository.findById(record.getQuestionId()).orElse(null);
            if (existing != null) {
                return QuestionView.from(existing, true);
            }
        }
        JsonNode generated = parseGeneratedQuestion(record.getGeneratedQuestionJson());
        Question question = Question.adopt(UUID.randomUUID().toString(), userId,
                titleOf(generated), generated.path("content").asText(""),
                QuestionType.parseOrDefault(generated.path("type").asText(null), QuestionType.CONCEPT),
                PracticeRecordView.stringList(generated.path("tags")),
                generated.path("referenceAnswer").asText(""));
        questionRepository.save(question);
        record.markAdopted(question.getId());
        recordRepository.save(record);
        return QuestionView.from(question, true);
    }

    /** 职位分析预取：career-service 不可用宽容降级为 null（生题不因上下文缺失阻塞）。 */
    private JsonNode fetchPositionAnalysis(String userId, String positionId) {
        if (positionId == null || positionId.isBlank()) {
            return null;
        }
        try {
            CareerPositionPayload position = careerInternalClient.position(positionId, userId).data();
            return position == null ? null : position.analysis();
        } catch (Exception e) {
            log.warn("生题预取职位分析失败 positionId={}: {}", positionId, e.getMessage());
            return null;
        }
    }

    private JsonNode fetchResumeProfile(String userId, String resumeId) {
        if (resumeId == null || resumeId.isBlank()) {
            return null;
        }
        try {
            CareerResumeProfilePayload resume = careerInternalClient.resumeProfile(resumeId, userId).data();
            return resume == null ? null : resume.profile();
        } catch (Exception e) {
            log.warn("生题预取简历档案失败 resumeId={}: {}", resumeId, e.getMessage());
            return null;
        }
    }

    private JsonNode parseQuestionSet(ApiResponse<JsonNode> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            throw BusinessException.badRequest(error == null ? "AI_UNAVAILABLE" : error.code(),
                    error == null ? "AI 服务返回失败" : error.message());
        }
        JsonNode data = response.data();
        if (data == null || !data.path("generated").asBoolean(false)
                || !data.path("questions").isArray() || data.path("questions").isEmpty()) {
            throw BusinessException.badRequest("AI_EMPTY_RESULT", "AI 未产出有效题目");
        }
        return data;
    }

    private JsonNode parseGeneratedQuestion(String json) {
        try {
            JsonNode node = mapper.readTree(json);
            if (node.isObject()) {
                return node;
            }
        } catch (Exception e) {
            log.warn("AI 题原始 JSON 解析失败: {}", e.getMessage());
        }
        throw BusinessException.badRequest("INVALID_AI_QUESTION", "AI 题数据已损坏，无法采纳");
    }

    private String titleOf(JsonNode generated) {
        String title = generated.path("title").asText("");
        if (!title.isBlank()) {
            return title.trim();
        }
        String content = generated.path("content").asText("");
        return content.length() > TITLE_FALLBACK_LENGTH ? content.substring(0, TITLE_FALLBACK_LENGTH) : content;
    }
}
```

- [ ] **Step 5: 实现 QuestionAiGenerateController**

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/QuestionAiGenerateController.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.question.dto.AiGenerateCommand;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.service.AiGenerateService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 生题与采纳端点（requireUserId）。生题扣 aiQuestionGen 配额、失败返回 generated=false 不抛 5xx；
 * 采纳把 AI 题入库为 AI_ADOPTED 并回写作答记录，重复调用幂等。
 */
@RestController
@RequestMapping(ApiPaths.QUESTIONS)
public class QuestionAiGenerateController {

    private final AiGenerateService aiGenerateService;

    public QuestionAiGenerateController(AiGenerateService aiGenerateService) {
        this.aiGenerateService = aiGenerateService;
    }

    @PostMapping("/ai-generate")
    public ApiResponse<AiGenerateView> aiGenerate(@RequestBody AiGenerateCommand command) {
        return ApiResponse.ok(aiGenerateService.generate(UserContext.requireUserId(), command));
    }

    @PostMapping("/practice-records/{recordId}/adopt")
    public ApiResponse<QuestionView> adopt(@PathVariable String recordId) {
        return ApiResponse.ok(aiGenerateService.adopt(UserContext.requireUserId(), recordId));
    }
}
```

- [ ] **Step 6: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: 全部测试通过（新增 `AiGenerateServiceTest` 6 用例 + `QuestionAiGenerateEndpointTest` 2 用例）。

- [ ] **Step 7: 提交**

```powershell
git add springcloud-v2/services/question-service; git commit -m "feat(question): AI 生题与采纳入库（题组不入库溯源/采纳幂等）"
```

---

### Task 9: 复盘统计（错题本 + category 正确率 + source 溯源 + 薄弱标签）

**Files:**
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/ReviewView.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/ReviewService.java`
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/PracticeReviewController.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/ReviewServiceTest.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/PracticeReviewEndpointTest.java`

**Interfaces:**
- Consumes: Task 3 `PracticeSessionRepository.findByUserIdOrderByCreatedAtDesc` / `PracticeRecordRepository.findBySessionIdInOrderByAnsweredAtDesc` / `QuestionRepository.findByIdIn`；Task 7 `PracticeRecordView.of`/`stringList`。
- Produces（跨计划合同）:
  - `GET /questions/practice/review?source?&limit=` → `ApiResponse<ReviewView>`（Produces 第 4 节 ReviewView 形状；limit 1~200 缺省 50）。
  - 统计口径：`categoryAccuracy` 仅统计题库题且已自评的 record；`sourceBreakdown` 按会话来源聚合已自评 record；`weakTags` 为错题（FUZZY/FAILED）标签频次 top5（题库题取 tagList、AI 题取 generatedQuestionJson.tags，规则式聚合非 AI 调用）。
  - `ReviewView`（含内嵌 `CategoryAccuracy/SourceBreakdown/WeakTag` record）供计划⑤复盘页与计划④ AI 薄弱点建议消费。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/service/ReviewServiceTest.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.question.dto.ReviewView;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.entity.SelfRating;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReviewServiceTest {

    private static final String USER_ID = "u-1";

    private PracticeSessionRepository sessionRepository;
    private PracticeRecordRepository recordRepository;
    private QuestionRepository questionRepository;
    private ReviewService service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        sessionRepository = mock(PracticeSessionRepository.class);
        recordRepository = mock(PracticeRecordRepository.class);
        questionRepository = mock(QuestionRepository.class);
        service = new ReviewService(sessionRepository, recordRepository, questionRepository, mapper);
    }

    private Question bankQuestion(String id, String category, List<String> tags) {
        return Question.create(id, "admin-1", "题目 " + id, "内容", QuestionType.CODING, category,
                Difficulty.MEDIUM, tags, "", QuestionStatus.PUBLISHED);
    }

    @Test
    void 聚合错题本分类正确率来源分布与薄弱标签() {
        PracticeSession bankSession = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND, null, List.of());
        PracticeSession aiSession = PracticeSession.create("s-2", USER_ID, PracticeSource.AI_GENERATED,
                "{\"requestId\":\"rid\"}", List.of());
        when(sessionRepository.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of(bankSession, aiSession));
        when(recordRepository.findBySessionIdInOrderByAnsweredAtDesc(List.of("s-1", "s-2")))
                .thenReturn(List.of(
                        wrongRecord("r-1", "s-1", "q-1", SelfRating.FUZZY),
                        wrongRecord("r-2", "s-1", "q-2", SelfRating.FAILED),
                        selfRated("r-3", "s-1", "q-1", SelfRating.MASTERED),
                        selfRated("r-4", "s-2", null, SelfRating.FAILED),   // AI 题，不进 category 统计
                        PracticeRecord.forBankQuestion("r-5", "s-1", "q-3"), // 未自评，不进任何统计
                        wrongRecord("r-6", "s-1", "q-1", SelfRating.FAILED)));
        when(questionRepository.findByIdIn(any()))
                .thenAnswer(invocation -> List.of(
                        bankQuestion("q-1", "后端开发", List.of("Java", "Redis")),
                        bankQuestion("q-2", "数据库", List.of("MySQL"))));

        ReviewView view = service.review(USER_ID, null, 50);

        assertThat(view.wrongRecords()).hasSize(3);
        assertThat(view.categoryAccuracy()).hasSize(2);
        ReviewView.CategoryAccuracy backend = view.categoryAccuracy().stream()
                .filter(c -> c.category().equals("后端开发")).findFirst().orElseThrow();
        assertThat(backend.total()).isEqualTo(3);   // q-1 的 r-1/r-3/r-6（已自评）
        assertThat(backend.mastered()).isEqualTo(1);
        assertThat(backend.accuracy()).isEqualTo(0.33);
        ReviewView.SourceBreakdown aiBreakdown = view.sourceBreakdown().stream()
                .filter(s -> s.source().equals("AI_GENERATED")).findFirst().orElseThrow();
        assertThat(aiBreakdown.total()).isEqualTo(1);
        assertThat(aiBreakdown.failed()).isEqualTo(1);
        assertThat(view.weakTags().get(0).tag()).isEqualTo("Java");
        assertThat(view.weakTags().get(0).count()).isEqualTo(2);
    }

    @Test
    void source过滤只聚合对应会话() {
        PracticeSession aiSession = PracticeSession.create("s-2", USER_ID, PracticeSource.AI_GENERATED, null, List.of());
        when(sessionRepository.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of(aiSession));
        when(recordRepository.findBySessionIdInOrderByAnsweredAtDesc(List.of("s-2")))
                .thenReturn(List.of(wrongRecord("r-4", "s-2", null, SelfRating.FAILED)));

        ReviewView view = service.review(USER_ID, "ai_generated", 50);

        assertThat(view.wrongRecords()).hasSize(1);
        assertThat(view.categoryAccuracy()).isEmpty(); // AI 题不进 category 统计
        assertThat(view.sourceBreakdown()).hasSize(1);
        assertThat(view.sourceBreakdown().get(0).source()).isEqualTo("AI_GENERATED");
    }

    @Test
    void 无会话时返回空聚合() {
        when(sessionRepository.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of());
        ReviewView view = service.review(USER_ID, null, 0);
        assertThat(view.wrongRecords()).isEmpty();
        assertThat(view.categoryAccuracy()).isEmpty();
        assertThat(view.sourceBreakdown()).isEmpty();
        assertThat(view.weakTags()).isEmpty();
    }

    private PracticeRecord wrongRecord(String id, String sessionId, String questionId, SelfRating rating) {
        PracticeRecord record = questionId == null
                ? PracticeRecord.forGeneratedQuestion(id, sessionId,
                        "{\"title\":\"AI 题\",\"tags\":[\"Redis\"]}")
                : PracticeRecord.forBankQuestion(id, sessionId, questionId);
        record.answer("作答 " + id);
        record.applySelfRating(rating);
        return record;
    }

    private PracticeRecord selfRated(String id, String sessionId, String questionId, SelfRating rating) {
        PracticeRecord record = PracticeRecord.forBankQuestion(id, sessionId, questionId);
        record.answer("作答 " + id);
        record.applySelfRating(rating);
        return record;
    }
}
```

> `when(questionRepository.findByIdIn(any()))` 的参数类型为 `Collection<String>`，Mockito 匹配任意集合。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl question-service test -Dtest=ReviewServiceTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 ReviewService / ReviewView / PracticeReviewController`。

- [ ] **Step 3: 实现 ReviewView 与 ReviewService**

创建 `ReviewView.java`：

```java
package com.aiinterview.v2.question.dto;

import java.util.List;

/**
 * 复盘统计视图。categoryAccuracy 仅题库题；weakTags 为错题标签频次 top5（规则式聚合）；
 * wrongRecords 携带完整题面（已作答故 referenceAnswer 已下发），前端可直接拿题面重练。
 */
public record ReviewView(List<PracticeRecordView> wrongRecords, List<CategoryAccuracy> categoryAccuracy,
                         List<SourceBreakdown> sourceBreakdown, List<WeakTag> weakTags) {

    /** 正确率口径：total=已自评 record 数，mastered=MASTERED 数，accuracy 两位小数。 */
    public record CategoryAccuracy(String category, long total, long mastered, double accuracy) {
    }

    /** 按 record 所属会话来源聚合的已自评分布。 */
    public record SourceBreakdown(String source, long total, long mastered, long fuzzy, long failed) {
    }

    public record WeakTag(String tag, long count) {
    }
}
```

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/service/ReviewService.java`：

```java
package com.aiinterview.v2.question.service;

import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.ReviewView;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.SelfRating;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 复盘统计：错题本（FUZZY/FAILED，可重练——前端拿题面开新会话）、各 category 正确率（题库题）、
 * 按 source 溯源（会话来源聚合）、薄弱标签（错题 tags 频次 top5，规则式聚合，非 AI 调用）。
 */
@Service
public class ReviewService {

    static final int DEFAULT_WRONG_LIMIT = 50;
    static final int MAX_WRONG_LIMIT = 200;
    private static final int MAX_WEAK_TAGS = 5;

    private final PracticeSessionRepository sessionRepository;
    private final PracticeRecordRepository recordRepository;
    private final QuestionRepository questionRepository;
    private final ObjectMapper mapper;

    public ReviewService(PracticeSessionRepository sessionRepository,
                         PracticeRecordRepository recordRepository,
                         QuestionRepository questionRepository,
                         ObjectMapper mapper) {
        this.sessionRepository = sessionRepository;
        this.recordRepository = recordRepository;
        this.questionRepository = questionRepository;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public ReviewView review(String userId, String source, int limit) {
        PracticeSource sourceFilter = PracticeSource.parseOrDefault(source, null);
        List<PracticeSession> sessions = sessionRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .filter(session -> sourceFilter == null || session.getSource() == sourceFilter)
                .toList();
        if (sessions.isEmpty()) {
            return new ReviewView(List.of(), List.of(), List.of(), List.of());
        }
        List<String> sessionIds = sessions.stream().map(PracticeSession::getId).toList();
        Map<String, PracticeSource> sessionSource = sessions.stream()
                .collect(Collectors.toMap(PracticeSession::getId, PracticeSession::getSource, (a, b) -> a));
        List<PracticeRecord> records = recordRepository.findBySessionIdInOrderByAnsweredAtDesc(sessionIds);
        Map<String, Question> questions = loadQuestions(records);

        int wrongLimit = Math.min(Math.max(limit <= 0 ? DEFAULT_WRONG_LIMIT : limit, 1), MAX_WRONG_LIMIT);
        List<PracticeRecordView> wrongRecords = records.stream()
                .filter(record -> record.getSelfRating() == SelfRating.FUZZY
                        || record.getSelfRating() == SelfRating.FAILED)
                .limit(wrongLimit)
                .map(record -> PracticeRecordView.of(record, questions.get(record.getQuestionId()), mapper))
                .toList();

        return new ReviewView(wrongRecords,
                buildCategoryAccuracy(records, questions),
                buildSourceBreakdown(records, sessionSource),
                buildWeakTags(records, questions));
    }

    /** 正确率口径：仅题库题 + 已自评 record（total=已自评数，mastered=MASTERED 数，accuracy 两位小数）。 */
    private List<ReviewView.CategoryAccuracy> buildCategoryAccuracy(List<PracticeRecord> records,
                                                                     Map<String, Question> questions) {
        Map<String, List<PracticeRecord>> grouped = new LinkedHashMap<>();
        for (PracticeRecord record : records) {
            if (record.getSelfRating() == null || record.getQuestionId() == null) {
                continue;
            }
            Question question = questions.get(record.getQuestionId());
            if (question == null) {
                continue;
            }
            grouped.computeIfAbsent(question.getCategory(), key -> new ArrayList<>()).add(record);
        }
        return grouped.entrySet().stream().map(entry -> {
            long total = entry.getValue().size();
            long mastered = entry.getValue().stream()
                    .filter(record -> record.getSelfRating() == SelfRating.MASTERED).count();
            double accuracy = total == 0 ? 0 : Math.round(mastered * 100.0 / total) / 100.0;
            return new ReviewView.CategoryAccuracy(
                    entry.getKey() == null || entry.getKey().isBlank() ? "未分类" : entry.getKey(),
                    total, mastered, accuracy);
        }).toList();
    }

    private List<ReviewView.SourceBreakdown> buildSourceBreakdown(List<PracticeRecord> records,
                                                                  Map<String, PracticeSource> sessionSource) {
        Map<PracticeSource, List<PracticeRecord>> grouped = new EnumMap<>(PracticeSource.class);
        for (PracticeRecord record : records) {
            if (record.getSelfRating() == null) {
                continue;
            }
            PracticeSource source = sessionSource.get(record.getSessionId());
            if (source == null) {
                continue;
            }
            grouped.computeIfAbsent(source, key -> new ArrayList<>()).add(record);
        }
        return grouped.entrySet().stream().map(entry -> new ReviewView.SourceBreakdown(
                entry.getKey().name(),
                entry.getValue().size(),
                entry.getValue().stream().filter(record -> record.getSelfRating() == SelfRating.MASTERED).count(),
                entry.getValue().stream().filter(record -> record.getSelfRating() == SelfRating.FUZZY).count(),
                entry.getValue().stream().filter(record -> record.getSelfRating() == SelfRating.FAILED).count())).toList();
    }

    /** 薄弱标签：错题（FUZZY/FAILED）的 tags 频次 top5；AI 题取 generatedQuestionJson.tags。 */
    private List<ReviewView.WeakTag> buildWeakTags(List<PracticeRecord> records, Map<String, Question> questions) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (PracticeRecord record : records) {
            if (record.getSelfRating() != SelfRating.FUZZY && record.getSelfRating() != SelfRating.FAILED) {
                continue;
            }
            for (String tag : tagsOf(record, questions)) {
                counts.merge(tag, 1L, Long::sum);
            }
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(MAX_WEAK_TAGS)
                .map(entry -> new ReviewView.WeakTag(entry.getKey(), entry.getValue()))
                .toList();
    }

    private List<String> tagsOf(PracticeRecord record, Map<String, Question> questions) {
        if (record.getQuestionId() != null) {
            Question question = questions.get(record.getQuestionId());
            return question == null ? List.of() : question.tagList();
        }
        if (record.getGeneratedQuestionJson() != null) {
            try {
                JsonNode generated = mapper.readTree(record.getGeneratedQuestionJson());
                return PracticeRecordView.stringList(generated.path("tags"));
            } catch (Exception e) {
                return List.of();
            }
        }
        return List.of();
    }

    private Map<String, Question> loadQuestions(List<PracticeRecord> records) {
        Set<String> ids = records.stream()
                .map(PracticeRecord::getQuestionId)
                .filter(id -> id != null && !id.isBlank())
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        return questionRepository.findByIdIn(ids).stream()
                .collect(Collectors.toMap(Question::getId, question -> question, (a, b) -> a));
    }
}
```

- [ ] **Step 4: 实现 PracticeReviewController**

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/PracticeReviewController.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.question.dto.ReviewView;
import com.aiinterview.v2.question.service.ReviewService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 复盘统计端点（requireUserId）：错题本 + 各 category 正确率 + source 溯源 + 薄弱标签。 */
@RestController
@RequestMapping(ApiPaths.QUESTIONS)
public class PracticeReviewController {

    private final ReviewService reviewService;

    public PracticeReviewController(ReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @GetMapping("/practice/review")
    public ApiResponse<ReviewView> review(@RequestParam(required = false) String source,
                                          @RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(reviewService.review(UserContext.requireUserId(), source, limit));
    }
}
```

- [ ] **Step 5: 编写并通过 Endpoint 测试**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/PracticeReviewEndpointTest.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.question.dto.ReviewView;
import com.aiinterview.v2.question.service.ReviewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PracticeReviewEndpointTest {

    private ReviewService reviewService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        reviewService = mock(ReviewService.class);
        PracticeReviewController controller = new PracticeReviewController(reviewService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 复盘统计返回聚合视图() throws Exception {
        when(reviewService.review(eq("u-1"), eq("ai_generated"), eq(50)))
                .thenReturn(new ReviewView(List.of(),
                        List.of(new ReviewView.CategoryAccuracy("后端开发", 2, 1, 0.5)),
                        List.of(new ReviewView.SourceBreakdown("AI_GENERATED", 1, 0, 0, 1)),
                        List.of(new ReviewView.WeakTag("Redis", 2))));

        mockMvc.perform(get("/api/v2/questions/practice/review").param("source", "ai_generated"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.categoryAccuracy[0].accuracy").value(0.5))
                .andExpect(jsonPath("$.data.sourceBreakdown[0].source").value("AI_GENERATED"))
                .andExpect(jsonPath("$.data.weakTags[0].tag").value("Redis"));
    }
}
```

- [ ] **Step 6: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: 全部测试通过（新增 `ReviewServiceTest` 3 用例 + `PracticeReviewEndpointTest` 1 用例）。

- [ ] **Step 7: 提交**

```powershell
git add springcloud-v2/services/question-service; git commit -m "feat(question): 复盘统计（错题本/分类正确率/来源溯源/薄弱标签）"
```

---

### Task 10: ai-service question 包（AiQuestionGenAgent / AnswerFeedbackAgent / 内部端点 / skills 提示词）

**Files:**
- Modify: `springcloud-v2/services/ai-service/pom.xml`（dependencies 追加 common-feign）
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/question/AiQuestionGenAgent.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/question/AnswerFeedbackAgent.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/question/InternalAiQuestionController.java`
- Create: `springcloud-v2/services/ai-service/src/main/resources/skills/question-generation.md`
- Create: `springcloud-v2/services/ai-service/src/main/resources/skills/answer-feedback.md`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/question/AiQuestionGenAgentTest.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/question/AnswerFeedbackAgentTest.java`

**Interfaces:**
- Consumes: 现有 `AiGateway.chat(system, user, jsonMode, maxTokens, temperature, model)`（无 key 抛 `AiUnavailableException`）、`JsonExtract.extract`、Task 2 `AiQuestionsClient` 命令 record。
- Produces（跨计划合同）:
  - `/internal/ai/questions/generate` 与 `/internal/ai/questions/feedback`（AiQuestionsClient 的服务端实现；响应形状 = Produces 第 6 节，失败/降级返回 `ApiResponse.failure` 不抛 5xx）。
  - `AiQuestionGenAgent.generate(userId, requestId, positionAnalysis, resumeProfile, count, types) -> JsonNode`（`{generated:true, questions:[...]}` 或 `{generated:false, code, error}`）；`AnswerFeedbackAgent.feedback(...) -> JsonNode`（`{generated:true, feedback:{...}}` 或失败节点）——计划④智能体可复用 Agent 类或走 REST 端点。
  - 归一化规则（Produces 第 6 节）：type/difficulty 非法宽容归一、title 缺失取 content 前 60 字、content 缺失丢题、题数截断（1~10 缺省 5）；score clamp 0~100、verdict 非法 → PARTIAL、数组缺失 → []。
  - ai-service 主类 Feign 扫描不在本计划修改（question 包只被调用不调外部；计划②需要调用侧客户端时再补 basePackages）。

- [ ] **Step 1: 修改 ai-service pom 并编写失败测试**

修改 `springcloud-v2/services/ai-service/pom.xml`：在 `<dependency><groupId>com.aiinterview.v2</groupId><artifactId>common-web</artifactId>...` 之后追加：

```xml
    <dependency><groupId>com.aiinterview.v2</groupId><artifactId>common-feign</artifactId><version>${project.version}</version></dependency>
```

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/question/AiQuestionGenAgentTest.java`：

```java
package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiQuestionGenAgentTest {

    private AiGateway gateway;
    private AiQuestionGenAgent agent;

    @BeforeEach
    void setUp() {
        gateway = mock(AiGateway.class);
        agent = new AiQuestionGenAgent(gateway);
    }

    @Test
    void 成功生成并归一化题组() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenReturn("""
                        ```json
                        {"questions":[
                          {"title":"讲讲 HashMap","content":"描述底层结构","type":"concept","difficulty":"HARD","tags":["Java"],"referenceAnswer":"要点"},
                          {"content":"无标题题","type":"WRONG_TYPE","difficulty":"WRONG"},
                          {"title":"缺内容题"},
                          {"title":"截断题","content":"x","type":"CODING"}
                        ]}
                        ```""");

        JsonNode result = agent.generate("u-1", "rid", null, null, 3, List.of("CODING"));

        assertThat(result.path("generated").asBoolean()).isTrue();
        JsonNode questions = result.path("questions");
        assertThat(questions.size()).isEqualTo(3); // 缺内容题被丢弃
        assertThat(questions.get(0).path("type").asText()).isEqualTo("CONCEPT");  // 小写宽容归一
        assertThat(questions.get(1).path("type").asText()).isEqualTo("CONCEPT");  // 非法值归一
        assertThat(questions.get(1).path("difficulty").asText()).isEqualTo("MEDIUM");
        assertThat(questions.get(1).path("title").asText()).isEqualTo("无标题题"); // title 缺失取 content
        assertThat(questions.get(1).path("tags").isArray()).isTrue();             // tags 缺失归一为 []
    }

    @Test
    void 数量截断到上限且count缺省为5() {
        StringBuilder many = new StringBuilder("{\"questions\":[");
        for (int i = 0; i < 8; i++) {
            many.append("{\"content\":\"题").append(i).append("\"},");
        }
        many.setLength(many.length() - 1);
        many.append("]}");
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenReturn(many.toString());

        JsonNode result = agent.generate("u-1", "rid", null, null, 3, null);
        assertThat(result.path("questions").size()).isEqualTo(3);  // count=3 截断

        JsonNode defaulted = agent.generate("u-1", "rid", null, null, null, null);
        assertThat(defaulted.path("questions").size()).isEqualTo(5); // 缺省 5
    }

    @Test
    void 题组为空时返回失败节点() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenReturn("{\"questions\":[]}");

        JsonNode result = agent.generate("u-1", "rid", null, null, 5, null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_EMPTY_RESULT");
    }

    @Test
    void 模型密钥缺失降级不抛异常() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenThrow(new AiGateway.AiUnavailableException("未配置模型密钥"));

        JsonNode result = agent.generate("u-1", "rid", null, null, 5, null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_UNAVAILABLE");
    }

    @Test
    void 输出非JSON时返回解析失败() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenReturn("抱歉我无法生成题目");

        JsonNode result = agent.generate("u-1", "rid", null, null, 5, null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_PARSE_FAILED");
    }
}
```

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/question/AnswerFeedbackAgentTest.java`：

```java
package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnswerFeedbackAgentTest {

    private AiGateway gateway;
    private AnswerFeedbackAgent agent;

    @BeforeEach
    void setUp() {
        gateway = mock(AiGateway.class);
        agent = new AnswerFeedbackAgent(gateway);
    }

    @Test
    void 批改成功并归一化字段() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.3), isNull()))
                .thenReturn("""
                        ```json
                        {"feedback":{"score":85,"verdict":"good","strengths":["结论先行"],"gaps":[],
                         "referenceComparison":"覆盖 3/4 要点","suggestions":["补充量化结果"],
                         "keyPoints":["要点1"]}}
                        ```""");

        JsonNode result = agent.feedback("u-1", "r-1", new ObjectMapper().createObjectNode()
                        .put("title", "题目"), "CODING", "我的作答", "参考答案");

        assertThat(result.path("generated").asBoolean()).isTrue();
        JsonNode feedback = result.path("feedback");
        assertThat(feedback.path("score").asInt()).isEqualTo(85);
        assertThat(feedback.path("verdict").asText()).isEqualTo("GOOD");       // 小写归一为大写
        assertThat(feedback.path("gaps").isArray()).isTrue();                  // 空数组保留
        assertThat(feedback.path("referenceComparison").asText()).isNotBlank();
    }

    @Test
    void 分数越界裁剪且verdict非法归一() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.3), isNull()))
                .thenReturn("{\"feedback\":{\"score\":150,\"verdict\":\"UNKNOWN\"}}");

        JsonNode result = agent.feedback("u-1", "r-1", null, "CODING", "我的作答", null);

        assertThat(result.path("feedback").path("score").asInt()).isEqualTo(100);
        assertThat(result.path("feedback").path("verdict").asText()).isEqualTo("PARTIAL");
        assertThat(result.path("feedback").path("strengths").size()).isZero();
    }

    @Test
    void 空作答直接失败不调模型() {
        JsonNode result = agent.feedback("u-1", "r-1", null, "CODING", "  ", null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("EMPTY_INPUT");
        org.mockito.Mockito.verifyNoInteractions(gateway);
    }

    @Test
    void 模型不可用降级不抛异常() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.3), isNull()))
                .thenThrow(new AiGateway.AiUnavailableException("未配置模型密钥"));

        JsonNode result = agent.feedback("u-1", "r-1", null, "CODING", "我的作答", null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_UNAVAILABLE");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service test`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 AiQuestionGenAgent / AnswerFeedbackAgent`。

- [ ] **Step 3: 实现两个 Agent**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/question/AiQuestionGenAgent.java`：

```java
package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.ai.service.JsonExtract;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

/**
 * AI 生题 Agent：JD 分析 + 简历 profile + 数量/类型 → 题组 JSON。
 * 输出形状见计划③ Produces 第 6 节；失败返回 {generated:false, code, error} 由 Controller 转
 * ApiResponse.failure（HTTP 200 不抛 5xx）；无模型密钥或调用失败一律降级。
 */
@Service
public class AiQuestionGenAgent {

    private static final Logger log = LoggerFactory.getLogger(AiQuestionGenAgent.class);
    private static final String SYSTEM_PROMPT = loadPrompt("/skills/question-generation.md");
    private static final Set<String> VALID_TYPES =
            Set.of("CONCEPT", "CODING", "SYSTEM_DESIGN", "PROJECT", "BEHAVIOR");
    private static final Set<String> VALID_DIFFICULTIES = Set.of("EASY", "MEDIUM", "HARD");
    static final int DEFAULT_COUNT = 5;
    static final int MAX_COUNT = 10;
    static final int TITLE_FALLBACK_LENGTH = 60;

    private final AiGateway gateway;
    private final ObjectMapper mapper = new ObjectMapper();

    public AiQuestionGenAgent(AiGateway gateway) {
        this.gateway = gateway;
    }

    public JsonNode generate(String userId, String requestId, JsonNode positionAnalysis,
                             JsonNode resumeProfile, Integer count, List<String> types) {
        int limit = count == null || count <= 0 ? DEFAULT_COUNT : Math.min(count, MAX_COUNT);
        try {
            String content = gateway.chat(SYSTEM_PROMPT,
                    buildUserMessage(positionAnalysis, resumeProfile, limit, types), true, 2400, 0.4, null);
            String json = JsonExtract.extract(content);
            if (json == null) {
                return failure("AI_PARSE_FAILED", "模型未返回有效 JSON");
            }
            JsonNode raw = mapper.readTree(json);
            ArrayNode questions = normalize(raw.path("questions"), limit);
            if (questions.isEmpty()) {
                return failure("AI_EMPTY_RESULT", "模型未产出有效题目");
            }
            ObjectNode ok = mapper.createObjectNode();
            ok.put("generated", true);
            ok.set("questions", questions);
            return ok;
        } catch (AiGateway.AiUnavailableException e) {
            log.warn("AI 生题不可用 userId={}: {}", userId, e.getMessage());
            return failure("AI_UNAVAILABLE", e.getMessage());
        } catch (Exception e) {
            log.warn("AI 生题失败 userId={} requestId={}: {}", userId, requestId, e.getMessage());
            return failure("AI_GENERATION_FAILED", "题目生成失败，可稍后重试");
        }
    }

    /** 归一化：type/difficulty 非法宽容归一、title 缺失取 content 前缀、content 缺失丢题、截断到 limit。 */
    ArrayNode normalize(JsonNode rawQuestions, int limit) {
        ArrayNode result = mapper.createArrayNode();
        if (!rawQuestions.isArray()) {
            return result;
        }
        for (JsonNode item : rawQuestions) {
            if (result.size() >= limit) {
                break;
            }
            if (item == null || !item.isObject()) {
                continue;
            }
            String content = item.path("content").asText("");
            if (content.isBlank()) {
                continue;
            }
            String title = item.path("title").asText("");
            if (title.isBlank()) {
                title = content.length() > TITLE_FALLBACK_LENGTH
                        ? content.substring(0, TITLE_FALLBACK_LENGTH) : content;
            }
            ObjectNode question = mapper.createObjectNode();
            question.put("title", title.trim());
            question.put("content", content);
            question.put("type", normalizeEnum(item.path("type").asText(""), VALID_TYPES, "CONCEPT"));
            question.put("difficulty", normalizeEnum(item.path("difficulty").asText(""), VALID_DIFFICULTIES, "MEDIUM"));
            ArrayNode tags = question.putArray("tags");
            if (item.path("tags").isArray()) {
                item.path("tags").forEach(tag -> {
                    if (tag.isTextual() && !tag.asText().isBlank()) {
                        tags.add(tag.asText().trim());
                    }
                });
            }
            question.put("referenceAnswer", item.path("referenceAnswer").asText(""));
            result.add(question);
        }
        return result;
    }

    private String normalizeEnum(String value, Set<String> valid, String fallback) {
        String upper = value == null ? "" : value.trim().toUpperCase();
        return valid.contains(upper) ? upper : fallback;
    }

    private String buildUserMessage(JsonNode positionAnalysis, JsonNode resumeProfile, int count, List<String> types) {
        StringBuilder user = new StringBuilder();
        user.append("请生成 ").append(count).append(" 道题目。");
        if (types != null && !types.isEmpty()) {
            user.append("期望题型：").append(String.join("/", types)).append("。");
        }
        if (positionAnalysis != null && !positionAnalysis.isNull() && positionAnalysis.isObject()) {
            user.append("\n目标职位 JD 分析：\n").append(positionAnalysis.toString());
        }
        if (resumeProfile != null && !resumeProfile.isNull() && resumeProfile.isObject()) {
            user.append("\n候选人简历档案：\n").append(resumeProfile.toString());
        }
        if ((positionAnalysis == null || positionAnalysis.isNull()) && (resumeProfile == null || resumeProfile.isNull())) {
            user.append("\n未提供职位与简历信息，请按常见求职方向出题。");
        }
        return user.toString();
    }

    static ObjectNode failure(String code, String message) {
        ObjectMapper nodeMapper = new ObjectMapper();
        ObjectNode node = nodeMapper.createObjectNode();
        node.put("generated", false);
        node.put("code", code);
        node.put("error", message);
        return node;
    }

    private static String loadPrompt(String location) {
        try (InputStream in = AiQuestionGenAgent.class.getResourceAsStream(location)) {
            if (in == null) {
                throw new IllegalStateException("缺少提示词文件：" + location);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("读取提示词失败：" + location, e);
        }
    }
}
```

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/question/AnswerFeedbackAgent.java`：

```java
package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.ai.service.JsonExtract;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 作答批改 Agent：题目 + 用户答案 + 参考答案 → aiFeedbackJson（评分/参考答案对照/改进建议）。
 * 输出形状见计划③ Produces 第 6 节；失败返回 {generated:false, code, error} 由 Controller 转
 * ApiResponse.failure（HTTP 200 不抛 5xx）；空作答直接 EMPTY_INPUT 不调模型。
 */
@Service
public class AnswerFeedbackAgent {

    private static final Logger log = LoggerFactory.getLogger(AnswerFeedbackAgent.class);
    private static final String SYSTEM_PROMPT = loadPrompt("/skills/answer-feedback.md");
    private static final Set<String> VALID_VERDICTS = Set.of("GOOD", "PARTIAL", "POOR");

    private final AiGateway gateway;
    private final ObjectMapper mapper = new ObjectMapper();

    public AnswerFeedbackAgent(AiGateway gateway) {
        this.gateway = gateway;
    }

    public JsonNode feedback(String userId, String recordId, JsonNode question,
                             String questionType, String userAnswer, String referenceAnswer) {
        if (userAnswer == null || userAnswer.isBlank()) {
            return failure("EMPTY_INPUT", "用户作答不能为空");
        }
        try {
            String content = gateway.chat(SYSTEM_PROMPT,
                    buildUserMessage(question, questionType, userAnswer, referenceAnswer), true, 1200, 0.3, null);
            String json = JsonExtract.extract(content);
            if (json == null) {
                return failure("AI_PARSE_FAILED", "模型未返回有效 JSON");
            }
            JsonNode raw = mapper.readTree(json);
            ObjectNode ok = mapper.createObjectNode();
            ok.put("generated", true);
            ok.set("feedback", normalizeFeedback(raw));
            return ok;
        } catch (AiGateway.AiUnavailableException e) {
            log.warn("AI 批改不可用 userId={}: {}", userId, e.getMessage());
            return failure("AI_UNAVAILABLE", e.getMessage());
        } catch (Exception e) {
            log.warn("AI 批改失败 userId={} recordId={}: {}", userId, recordId, e.getMessage());
            return failure("AI_GENERATION_FAILED", "作答批改失败，可稍后重试");
        }
    }

    /** 归一化：score clamp 0~100、verdict 非法 → PARTIAL、数组缺失 → []、文本缺失 → ""。 */
    ObjectNode normalizeFeedback(JsonNode raw) {
        ObjectNode feedback = mapper.createObjectNode();
        int score = raw.path("feedback").path("score").isNumber()
                ? raw.path("feedback").path("score").asInt()
                : raw.path("score").isNumber() ? raw.path("score").asInt() : 0;
        feedback.put("score", Math.max(0, Math.min(100, score)));
        String verdict = raw.path("feedback").path("verdict").asText(raw.path("verdict").asText(""));
        feedback.put("verdict", normalizeEnum(verdict, VALID_VERDICTS, "PARTIAL"));
        JsonNode source = raw.has("feedback") && raw.path("feedback").isObject() ? raw.path("feedback") : raw;
        feedback.set("strengths", stringArray(source.path("strengths")));
        feedback.set("gaps", stringArray(source.path("gaps")));
        feedback.put("referenceComparison", source.path("referenceComparison").asText(""));
        feedback.set("suggestions", stringArray(source.path("suggestions")));
        feedback.set("keyPoints", stringArray(source.path("keyPoints")));
        return feedback;
    }

    private String normalizeEnum(String value, Set<String> valid, String fallback) {
        String upper = value == null ? "" : value.trim().toUpperCase();
        return valid.contains(upper) ? upper : fallback;
    }

    private ArrayNode stringArray(JsonNode node) {
        ArrayNode array = mapper.createArrayNode();
        if (node.isArray()) {
            node.forEach(item -> {
                if (item.isTextual() && !item.asText().isBlank()) {
                    array.add(item.asText());
                }
            });
        }
        return array;
    }

    private String buildUserMessage(JsonNode question, String questionType, String userAnswer, String referenceAnswer) {
        StringBuilder user = new StringBuilder();
        user.append("题目类型：").append(questionType == null || questionType.isBlank() ? "未知" : questionType).append("\n");
        user.append("题目：\n").append(question == null || question.isNull() ? "（未提供题面）" : question.toString()).append("\n");
        user.append("候选人作答：\n").append(userAnswer).append("\n");
        if (referenceAnswer != null && !referenceAnswer.isBlank()) {
            user.append("参考答案：\n").append(referenceAnswer);
        } else {
            user.append("（未提供参考答案，请按题意自拟要点后对照）");
        }
        return user.toString();
    }

    static ObjectNode failure(String code, String message) {
        ObjectMapper nodeMapper = new ObjectMapper();
        ObjectNode node = nodeMapper.createObjectNode();
        node.put("generated", false);
        node.put("code", code);
        node.put("error", message);
        return node;
    }

    private static String loadPrompt(String location) {
        try (InputStream in = AnswerFeedbackAgent.class.getResourceAsStream(location)) {
            if (in == null) {
                throw new IllegalStateException("缺少提示词文件：" + location);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("读取提示词失败：" + location, e);
        }
    }
}
```

- [ ] **Step 4: 实现内部端点与 skills 提示词**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/question/InternalAiQuestionController.java`：

```java
package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * question-service → ai-service 的内部契约实现（AiQuestionsClient 的服务端，计划③ Produces 第 6 节）。
 * 由 common-web InternalAuthFilter 保护；失败/降级返回 success=false 的 ApiResponse（HTTP 200 不抛 5xx）。
 */
@RestController
@RequestMapping("/internal/ai/questions")
public class InternalAiQuestionController {

    private final AiQuestionGenAgent questionGenAgent;
    private final AnswerFeedbackAgent feedbackAgent;

    public InternalAiQuestionController(AiQuestionGenAgent questionGenAgent, AnswerFeedbackAgent feedbackAgent) {
        this.questionGenAgent = questionGenAgent;
        this.feedbackAgent = feedbackAgent;
    }

    @PostMapping("/generate")
    public ApiResponse<JsonNode> generate(@RequestBody AiQuestionsClient.QuestionGenCommand command) {
        JsonNode result = questionGenAgent.generate(command.userId(), command.requestId(),
                command.positionAnalysis(), command.resumeProfile(), command.count(), command.types());
        return toResponse(result);
    }

    @PostMapping("/feedback")
    public ApiResponse<JsonNode> feedback(@RequestBody AiQuestionsClient.FeedbackCommand command) {
        JsonNode result = feedbackAgent.feedback(command.userId(), command.recordId(), command.question(),
                command.questionType(), command.userAnswer(), command.referenceAnswer());
        return toResponse(result);
    }

    private ApiResponse<JsonNode> toResponse(JsonNode result) {
        if (result.path("generated").asBoolean(false)) {
            return ApiResponse.ok(result);
        }
        return ApiResponse.failure(new ApiError(
                result.path("code").asText("AI_GENERATION_FAILED"),
                result.path("error").asText("AI 生成失败")));
    }
}
```

创建 `springcloud-v2/services/ai-service/src/main/resources/skills/question-generation.md`：

```markdown
# 提示词：AI 题组生成（AiQuestionGenAgent）

你是资深技术面试官与题库出题专家。根据目标职位的 JD 分析与候选人简历档案，生成高质量面试练习题组。

## 输出要求

只输出一个 JSON 对象，不要解释、不要 Markdown 围栏，结构如下：

{
  "questions": [
    {
      "title": "题干标题，不超过 60 字",
      "content": "完整题目描述与作答要求，Markdown 格式，可包含背景、约束与追问点",
      "type": "CONCEPT 或 CODING 或 SYSTEM_DESIGN 或 PROJECT 或 BEHAVIOR 之一",
      "difficulty": "EASY 或 MEDIUM 或 HARD 之一",
      "tags": ["技能或知识点标签，2-5 个"],
      "referenceAnswer": "参考答案要点，Markdown 格式，给出可对照的评分要点"
    }
  ]
}

## 出题原则

1. 题目必须与 JD 分析中的职责、技术栈、考察点以及简历中的项目经历强相关；优先考察"简历项目 + JD 要求"的交叉点。
2. PROJECT 类型题目结合简历中的具体项目深挖；无简历信息时出通用题并降低针对性表述。
3. CODING 题给出明确的输入输出与约束；SYSTEM_DESIGN 题给出场景与规模假设；BEHAVIOR 题给出具体情境。
4. 每题 referenceAnswer 分点给要点（3-6 点），覆盖评分维度，便于批改对照。
5. 数量与期望题型按用户指令执行；题型可适当搭配难度梯度。
6. 不编造候选人简历中不存在的经历；不确定时选择通用能力考察。
```

创建 `springcloud-v2/services/ai-service/src/main/resources/skills/answer-feedback.md`：

```markdown
# 提示词：作答批改（AnswerFeedbackAgent）

你是严格而友善的技术面试评估专家。对候选人的作答给出量化评分与可执行的改进建议。

## 输出要求

只输出一个 JSON 对象，不要解释、不要 Markdown 围栏，结构如下：

{
  "feedback": {
    "score": "0 到 100 的整数",
    "verdict": "GOOD 或 PARTIAL 或 POOR 之一",
    "strengths": ["答得好的点，1-3 条"],
    "gaps": ["遗漏或错误的点，1-4 条"],
    "referenceComparison": "与参考答案逐点对照的结论，Markdown 格式",
    "suggestions": ["改进建议，1-3 条，具体可执行"],
    "keyPoints": ["参考答案要点，3-6 条；未提供参考答案时按题意自拟"]
  }
}

## 批改原则

1. score 以参考答案要点覆盖度为主（60%）、表达结构（20%）、深度与细节（20%）综合；verdict：≥80 GOOD，50-79 PARTIAL，<50 POOR。
2. gaps 指出缺失的关键要点与事实性错误，不空泛；有事实错误必须在 gaps 中明确指出。
3. suggestions 给出可直接练习的动作（如"用 STAR 结构重述项目量化结果"），不说套话。
4. 参考答案缺失时先自拟合理要点写入 keyPoints，再按要点批改，并在 referenceComparison 说明"参考要点为 AI 自拟"。
5. 评分客观克制，不因表述风格差异扣分；候选人答出参考答案之外的有效点应在 strengths 中体现。
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service test`（cwd: `springcloud-v2`）
Expected: 全部测试通过（新增 `AiQuestionGenAgentTest` 5 用例 + `AnswerFeedbackAgentTest` 4 用例，原有 ai-service 测试不受影响）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): AI 生题与作答批改 Agent 及内部端点（skills 提示词降级完备）"
```

---

### Task 11: api-gateway 路由 + deploy compose

**Files:**
- Modify: `springcloud-v2/services/api-gateway/src/main/resources/application.yml`
- Modify: `springcloud-v2/deploy/docker-compose.yml`

**Interfaces:**
- Consumes: Task 3 服务名/端口（`question-service:8090`）；计划① Task 15 已插入的 career-service 路由块与 compose 服务定义。
- Produces（跨计划合同）:
  - 网关路由 `question-service`：`Path=/api/v2/questions/**` → `lb://question-service`（插在 career-service 路由块之后、interview-websocket 之前）。
  - compose 服务 `question-service`（`SERVER_PORT: 8090`，无 MinIO/对象存储环境变量），gateway `depends_on` 追加 question-service。
  - 本 Task 无单元测试（纯配置），以"gateway 模块测试通过 + 全量回归"作为验证步骤。

- [ ] **Step 1: 网关路由**

修改 `springcloud-v2/services/api-gateway/src/main/resources/application.yml`：在 `career-service` 路由块（`Path=/api/v2/career/**`）之后、`interview-websocket` 路由块之前插入：

```yaml
        - id: question-service
          uri: lb://question-service
          predicates:
            - Path=/api/v2/questions/**
```

- [ ] **Step 2: compose 定义**

修改 `springcloud-v2/deploy/docker-compose.yml`：

1. `api-gateway.depends_on` 列表末尾追加（与既有条目格式一致）：

```yaml
      question-service:
        condition: service_started
```

2. 在计划①插入的 `career-service` 服务定义之后、`web` 之前插入：

```yaml
  question-service:
    restart: unless-stopped
    image: ${V2_IMAGE_PREFIX:-ai-interview-v2}/question-service:${V2_IMAGE_TAG:-local}
    build:
      <<: *java-build
      args:
        SERVICE_DIR: question-service
    environment:
      <<: *service-env
      SERVER_PORT: 8090
```

- [ ] **Step 3: 验证**

Run: `mvn -q -f services/pom.xml -pl api-gateway test`（cwd: `springcloud-v2`）
Expected: api-gateway 模块测试通过（配置变更不影响既有用例）。

Run: `npm run java:test`（cwd: `springcloud-v2`）
Expected: 全部模块通过（含 question-service 全量用例；确认 services/pom.xml 聚合无编译破坏）。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/services/api-gateway springcloud-v2/deploy/docker-compose.yml; git commit -m "feat(deploy): 网关接入 question-service 并加入 compose 编排"
```

---

### Task 12: admin-service 题库管理接口（CRUD + 发布/下架 + 统计，经内部接口透传）

**Files:**
- Create: `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/client/QuestionAdminClient.java`
- Modify: `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/AdminController.java`（构造器追加第 8 参 QuestionAdminClient，追加 8 个题库端点）
- Modify: `springcloud-v2/services/admin-service/src/test/java/com/aiinterview/v2/admin/CareerStatsEndpointTest.java`（构造器调用追加第 8 个 mock 参数——该文件由计划① Task 15 创建）
- Create: `springcloud-v2/services/admin-service/src/test/java/com/aiinterview/v2/admin/AdminQuestionsEndpointTest.java`

**Interfaces:**
- Consumes: Task 4 `InternalQuestionController`（`/internal/questions/**`）；计划① Task 15 的 `CareerAdminClient`/`AdminController` 7 参构造与 `CareerStatsEndpointTest`。
- Produces（跨计划合同）:
  - admin REST：`GET/POST /api/v2/admin/questions`、`GET/PATCH/DELETE /api/v2/admin/questions/{id}`、`POST /api/v2/admin/questions/{id}/publish|disable`、`GET /api/v2/admin/questions/stats`（全部 `UserContext.requireAdmin()`），返回 `ApiResponse<JsonNode>` 原样透传 question-service（QuestionPageView/QuestionView/QuestionStatsView 形状见 Produces 第 4 节）。
  - admin-service 主类为 `@EnableFeignClients` 默认扫描（`com.aiinterview.v2.admin` 包），`QuestionAdminClient` 在该包内，无需改扫描配置。
  - `GET /questions/{id}` 与 `GET /questions/stats` 共存：字面量路径优先于模板匹配（Spring MVC 标准行为）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/admin-service/src/test/java/com/aiinterview/v2/admin/AdminQuestionsEndpointTest.java`：

```java
package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.client.InterviewAdminClient;
import com.aiinterview.v2.admin.client.PaymentAdminClient;
import com.aiinterview.v2.admin.client.QuestionAdminClient;
import com.aiinterview.v2.admin.client.ReportAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.admin.service.AdminOverviewService;
import com.aiinterview.v2.admin.service.SystemConfigService;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminQuestionsEndpointTest {

    private QuestionAdminClient questionAdminClient;
    private MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        questionAdminClient = mock(QuestionAdminClient.class);
        AdminController controller = new AdminController(
                mock(UserAdminClient.class),
                mock(InterviewAdminClient.class),
                mock(ReportAdminClient.class),
                mock(PaymentAdminClient.class),
                mock(AdminOverviewService.class),
                mock(SystemConfigService.class),
                mock(CareerAdminClient.class),
                questionAdminClient);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("admin-1", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 管理员可读题库列表() throws Exception {
        String page = mapper.writeValueAsString(java.util.Map.of(
                "items", java.util.List.of(java.util.Map.of("id", "q-1", "title", "什么是 HashMap", "status", "PUBLISHED")),
                "total", 1, "page", 0, "size", 20));
        when(questionAdminClient.list(null, null, null, null, 0, 20)).thenReturn(ApiResponse.ok(mapper.readTree(page)));

        mockMvc.perform(get("/api/v2/admin/questions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].title").value("什么是 HashMap"));
    }

    @Test
    void 管理员可发布与读统计() throws Exception {
        when(questionAdminClient.publish("q-1"))
                .thenReturn(ApiResponse.ok(mapper.readTree("{\"id\":\"q-1\",\"status\":\"PUBLISHED\"}")));
        when(questionAdminClient.stats())
                .thenReturn(ApiResponse.ok(mapper.readTree("{\"total\":10,\"published\":8}")));

        mockMvc.perform(post("/api/v2/admin/questions/q-1/publish"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));

        mockMvc.perform(get("/api/v2/admin/questions/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.published").value(8));
    }

    @Test
    void 非管理员返回403() throws Exception {
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));

        mockMvc.perform(get("/api/v2/admin/questions"))
                .andExpect(status().isForbidden());
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl admin-service test -Dtest=AdminQuestionsEndpointTest`（cwd: `springcloud-v2`）
Expected: 编译错误——`AdminController` 构造器无 8 参、`QuestionAdminClient` 不存在。

- [ ] **Step 3: 实现 QuestionAdminClient 与 AdminController 端点**

创建 `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/client/QuestionAdminClient.java`：

```java
package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Map;

/**
 * question-service 内部题库契约（计划③ Task 4 InternalQuestionController 的服务端）。
 * 返回 JsonNode 原样透传（QuestionPageView/QuestionView/QuestionStatsView 形状见计划③ Produces 第 4/5 节）。
 */
@FeignClient(name = "question-service", path = "/internal/questions")
public interface QuestionAdminClient {

    @GetMapping
    ApiResponse<JsonNode> list(@RequestParam("status") String status,
                               @RequestParam("type") String type,
                               @RequestParam("category") String category,
                               @RequestParam("keyword") String keyword,
                               @RequestParam("page") int page,
                               @RequestParam("size") int size);

    @PostMapping
    ApiResponse<JsonNode> create(@RequestBody JsonNode body);

    @GetMapping("/{id}")
    ApiResponse<JsonNode> get(@PathVariable("id") String id);

    @PatchMapping("/{id}")
    ApiResponse<JsonNode> update(@PathVariable("id") String id, @RequestBody JsonNode body);

    @DeleteMapping("/{id}")
    ApiResponse<Map<String, Object>> delete(@PathVariable("id") String id);

    @PostMapping("/{id}/publish")
    ApiResponse<JsonNode> publish(@PathVariable("id") String id);

    @PostMapping("/{id}/disable")
    ApiResponse<JsonNode> disable(@PathVariable("id") String id);

    @GetMapping("/stats")
    ApiResponse<JsonNode> stats();
}
```

修改 `AdminController.java`：

1. 字段与构造器追加第 8 参（`careerAdminClient` 之后）：

```java
    private final CareerAdminClient careerAdminClient;
    private final QuestionAdminClient questionAdminClient;

    public AdminController(UserAdminClient userAdminClient, InterviewAdminClient interviewAdminClient,
                           ReportAdminClient reportAdminClient,
                           PaymentAdminClient paymentAdminClient,
                           AdminOverviewService overviewService, SystemConfigService configService,
                           CareerAdminClient careerAdminClient, QuestionAdminClient questionAdminClient) {
        ...
        this.careerAdminClient = careerAdminClient;
        this.questionAdminClient = questionAdminClient;
    }
```

（省略号处保留既有赋值不动；imports 追加 `com.aiinterview.v2.admin.client.QuestionAdminClient`。）

2. 在 `careerStats()` 端点之后追加（JsonNode import 已在现有文件中）：

```java
    @GetMapping("/questions")
    public ApiResponse<JsonNode> questions(@RequestParam(required = false) String status,
                                           @RequestParam(required = false) String type,
                                           @RequestParam(required = false) String category,
                                           @RequestParam(required = false) String keyword,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        UserContext.requireAdmin();
        return questionAdminClient.list(status, type, category, keyword, page, size);
    }

    @PostMapping("/questions")
    public ApiResponse<JsonNode> createQuestion(@RequestBody JsonNode body) {
        UserContext.requireAdmin();
        return questionAdminClient.create(body);
    }

    @GetMapping("/questions/{id}")
    public ApiResponse<JsonNode> question(@PathVariable String id) {
        UserContext.requireAdmin();
        return questionAdminClient.get(id);
    }

    @PatchMapping("/questions/{id}")
    public ApiResponse<JsonNode> updateQuestion(@PathVariable String id, @RequestBody JsonNode body) {
        UserContext.requireAdmin();
        return questionAdminClient.update(id, body);
    }

    @DeleteMapping("/questions/{id}")
    public ApiResponse<Map<String, Object>> deleteQuestion(@PathVariable String id) {
        UserContext.requireAdmin();
        return questionAdminClient.delete(id);
    }

    @PostMapping("/questions/{id}/publish")
    public ApiResponse<JsonNode> publishQuestion(@PathVariable String id) {
        UserContext.requireAdmin();
        return questionAdminClient.publish(id);
    }

    @PostMapping("/questions/{id}/disable")
    public ApiResponse<JsonNode> disableQuestion(@PathVariable String id) {
        UserContext.requireAdmin();
        return questionAdminClient.disable(id);
    }

    @GetMapping("/questions/stats")
    public ApiResponse<JsonNode> questionStats() {
        UserContext.requireAdmin();
        return questionAdminClient.stats();
    }
```

- [ ] **Step 4: 修补计划①的 CareerStatsEndpointTest**

修改 `springcloud-v2/services/admin-service/src/test/java/com/aiinterview/v2/admin/CareerStatsEndpointTest.java`：`new AdminController(...)` 的构造调用追加第 8 个参数 `mock(QuestionAdminClient.class)`，并追加 import `com.aiinterview.v2.admin.client.QuestionAdminClient`（该测试由计划① Task 15 创建，构造器由 7 参变 8 参后必须同步，否则 admin-service 全模块编译失败）。

- [ ] **Step 5: 运行测试确认通过并全量回归**

Run: `mvn -q -f services/pom.xml -pl admin-service test`（cwd: `springcloud-v2`）
Expected: `AdminQuestionsEndpointTest` 3 用例 + `CareerStatsEndpointTest` 3 用例通过。

Run: `npm run java:test`（cwd: `springcloud-v2`）
Expected: 全部模块通过。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/admin-service; git commit -m "feat(admin): 题库管理透传端点（CRUD/发布下架/统计）"
```

---

## 最终验证（全部 Task 完成后）

- [ ] `npm run java:test`（cwd: `springcloud-v2`）全量回归通过。
- [ ] `npm run java:build`（cwd: `springcloud-v2`）可产出 question-service 可执行 jar（`spring-boot-maven-plugin` repackage）。
- [ ] 本地联调冒烟（可选，需本地 PG + Nacos）：
  1. 启动 question-service（`SERVER_PORT=8090`），确认 Flyway 在 `questions` schema 建表成功、Nacos 出现 `question-service` 实例。
  2. 管理员经 `POST /api/v2/questions` 建题 → `POST /api/v2/questions/{id}/publish` 发布 → `GET /api/v2/questions/recommend` 命中题目。
  3. `POST /questions/practice-sessions`（BANK_RECOMMEND）→ `GET /practice-sessions/{id}` 确认 records 预创建且 `referenceAnswer` 为 null → `POST /practice-sessions/{id}/answers`（未配 AI_API_KEY 时 `feedbackGenerated=false`、作答照常落库）→ 自评 → finish。
  4. `POST /questions/ai-generate`（未配 AI_API_KEY 时返回 `{"generated":false}`，配额已扣则自动退款）→ 有 AI key 时确认题组只落 `practice_records.generated_question_json` → `POST /practice-records/{id}/adopt` 入库为 `AI_ADOPTED/PUBLISHED`。
  5. `GET /questions/practice/review` 返回错题本、categoryAccuracy、sourceBreakdown、weakTags；`GET /api/v2/admin/questions/stats` 透传题库统计。

## 回执：对后续计划的接口约定确认（Implementer Notes）

- 计划④（全局智能体）：工具 `generate_question_set` 的执行后端为 `POST /api/v2/questions/ai-generate`（以用户身份透传 UserContext，经网关），`recommend_questions` 为 `GET /api/v2/questions/recommend`；"采纳入库"可用 `POST /api/v2/questions/practice-records/{recordId}/adopt`。AI 题组/批改 JSON schema 见 Produces 第 6 节（题组元素与 feedback 对象的字段名即合同）。生题扣 `aiQuestionGen` 配额属"涉配额动作"，工具层需先返回预览卡片（对齐设计第 6 节高危确认）。
- 计划⑤⑥（Web/Flutter）：刷题页渲染字段以 Produces 第 4 节 View record 为准；注意三处约定——`PracticeRecordView.referenceAnswer` 未作答时为 null（作答后才下发）、AI 题渲染优先用 `title/content/type/difficulty/tags` 宽容字段（`generatedQuestion` 仅溯源展示）、`AnswerResultView.error` 非空时 UI 显示"批改失败可重试"而非报错页。
- 管理端题库页走 `/api/v2/admin/questions`（admin-service 透传）；题库直接维护也可走 `ApiPaths.QUESTIONS` 管理端点（requireAdmin），两者行为一致。
- ai-service 若在计划②中为 career 包加入了 `common-feign` Feign 扫描（basePackages 追加 `com.aiinterview.v2.common.feign`），与本计划的 question 包无冲突——question 包只实现 `/internal/ai/questions/*` 被动端点，不持有调用侧客户端。
- `QuotaKeys.ALL` 现为 4 项；后续新增配额 key 只需在 `QuotaKeys` 追加常量并加入 `ALL`（user-service 校验自动放行）。

