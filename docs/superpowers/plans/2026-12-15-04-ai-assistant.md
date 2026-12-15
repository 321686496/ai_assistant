# 计划④：全局 AI 智能体（assistant 会话持久化 + 工具循环 + 高危动作确认）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 ai-service 新增 `com.aiinterview.v2.ai.assistant` 包：会话与消息持久化到 PostgreSQL（`ai.assistant_sessions` / `ai.assistant_messages`，区别于 prepare 包内存态会话）、`AssistantController` 对外网关接口（创建/发消息/拉历史/确认动作，鉴权 UserContext）、`AiGateway` 扩展 tool calling（原生工具调用 + 不支持工具调用的模型降级为提示词内 JSON 指令协议 + 无密钥规则式应答）、`AssistantAgent` 五轮上限工具循环驱动 8 个工具（search_knowledge / get_position / get_resume_profile / get_application_status / generate_question_set / recommend_questions / create_mock_interview / generate_briefing，以用户身份经内部接口跨服务执行）、高危动作 `create_mock_interview` 先建确认卡片（pendingAction 落库）用户确认后才执行；每条助手消息落库 `toolCallsJson` 溯源。同时在 career-service / question-service / interview-service 补齐工具所需的内部端点与 common-feign 契约，为计划⑤ Web 智能体界面提供稳定 JSON 合同。

**Architecture:** 完全复用 ai-service 既有收口：会话模式对齐 `prepare` 包（`PreparationSessions` 的 requestId 幂等 + 历史预算 + `PreparationAgent` 的 LangChain4j 工具循环），但持久化从 JdbcTemplate 裸 SQL 升级为 JPA 实体 + Repository（对齐 AiConfigGroup 实体模式，`ddl-auto: validate` + Flyway V5 迁移）。原生工具调用走 `AiGateway.preparationModel()` 同款缓存模型路径（新增 `chatWithTools(messages, tools)` 网关方法，与 preparationModel 共用 chat role 配置与模型缓存）；工具协议降级链：NATIVE（LangChain4j ToolSpecification）→ 网关报工具不支持时按会话降级 PROMPT（系统提示词注入 JSON 指令协议，`JsonExtract` 解析 `{"tool_call":{...}}`）→ 无 API key 时规则式应答（仅"打开 XX 页面"类指令提示，不发起模型调用）。工具执行统一经 common-feign 内部客户端（`CareerInternalClient` / `QuestionInternalClient` / `InterviewInternalClient`）+ knowledge 搜索沿用 prepare 的 RestClient+内部令牌模式；`create_mock_interview` 属高危（涉面试额度），首轮工具调用只建 `AssistantPendingAction`（PENDING）返回预览卡片，`POST .../actions/{actionId}/confirm` 确认后才真正创建面试并做额度预检。工具异常永不中断会话：以"工具执行失败：…"文本回填模型继续对话，助手消息全部正常落库。

**Tech Stack:** Java 21 / Spring Boot 3.5.11 / Spring Cloud 2025.0.1 / Nacos / PostgreSQL + Flyway / JPA / LangChain4j OpenAI（经 AiGateway）/ OpenFeign / JUnit 5 + Mockito + AssertJ + MockMvc standalone / Docker Compose

**Spec:** `docs/superpowers/specs/2026-12-15-career-pipeline-design.md` 第 4 节（AssistantAgent 行）、第 6 节（全局 AI 智能体：会话持久化、工具清单、权限边界、高危确认、溯源）
**接口合同来源:** `docs/superpowers/plans/2026-12-15-01-infra-career-service.md`（CareerInternalClient / UserAiQuotaClient / career 内部端点）、`docs/superpowers/plans/2026-12-15-02-ai-career-agents.md`（career 内部端点失败语义：HTTP 422 + ApiResponse.failure；CareerAgentSupport 可复用）、`docs/superpowers/plans/2026-12-15-03-question-service.md`（AiQuestionsClient；question AI 失败语义：HTTP 200 + ApiResponse.failure；RecommendService / AiGenerateService）
**前置依赖:** 计划①②③必须已完成。本计划消费的计划①②③产物：`ApiPaths`（`/api/v2/ai/**` 网关路由已存在）、`QuotaKeys.AI_QUESTION_GEN`、`CareerInternalClient`（三方法）、`AiQuestionsClient`、`CareerAgentSupport`（ai-service career 包）、`RoundBriefingAgent.roundBriefing(BriefingCommand)`（ai-service career 包）、`Interview.start(id,userId,title,scenarioId,applicationId,roundId)` 重载与 InterviewCommand 新增 `applicationId/roundId` 字段（计划① Task 5）、question-service `RecommendService.recommend(...)` 与 `AiGenerateService.generate(...)`。提前实施会在 Task 1 编译期失败，属于预期守护。

## Global Constraints

- **Java 21 必须**：所有构建/测试命令在 `springcloud-v2` 目录下执行；单模块 `mvn -q -f services/pom.xml -pl <module> test`（ai-service 需要连带构建依赖时用 `-pl ai-service -am`）；全量回归 `npm run java:test`（即 `mvn -B -f pom.xml test`）。Java 17 环境会因 `release version 21 not supported` 编译失败。
- **AiGateway 统一收口**：assistant 的模型调用只允许经 `AiGateway.chatWithTools(...)`（原生工具协议）与 `AiGateway.chat(...)`（提示词协议）；禁止在 assistant 包内直连 `OpenAiChatModel`/RestClient 调模型。
- **UserContext 鉴权**：`AssistantController` 全部端点 `UserContext.requireUserId()` 取用户；会话/动作归属校验失败（访问他人资源）一律 404（`SESSION_NOT_FOUND` / `ACTION_NOT_FOUND`），不暴露资源存在性。工具以当前用户身份显式传 `userId` 调内部接口（`/internal/**` 由 common-web `InternalAuthFilter` 保护，内部端点 userId 为必传参数——数据归属在服务端强制校验，越权 404）。
- **工具权限边界（硬约束）**：只提供查询/生成类工具；**禁止**删除、支付、账号、配额充值类工具；工具实现不得调用任何 `DELETE` 端点。`create_mock_interview` 是唯一改写类动作，必须走确认流。
- **高危动作确认**：`create_mock_interview` 首轮工具调用**不执行**——创建 `AssistantPendingAction`（PENDING，参数与预览卡片落库），工具结果告知模型"等待用户确认"；仅 `POST /api/v2/ai/assistant/sessions/{sessionId}/actions/{actionId}/confirm` 确认后才经 interview-service 创建面试。创建时执行 `quotaGateway.assertCanStart` 额度预检（余额不足 402，确认结果 FAILED）；**分钟级扣费仍发生在面试结束时**（interview-service 既有语义，创建不预扣，避免双重计费）——预览卡片 `quotaNote` 明确告知用户。
- **工具循环上限**：最多 5 轮（`MAX_TOOL_ROUNDS=5`）；达到上限不再执行新工具，以固定文案要求模型基于已获取信息作答，防止死循环与预算失控。
- **工具异常不中断会话**：单工具抛出任何异常（Feign 失败/业务错误/AI 降级）都转为"工具执行失败：{原因}"文本回填模型继续对话；发消息端点对 `AiUnavailableException` 兜底为固定错误文案的助手消息（HTTP 200），会话保持可用可重试。
- **requestId 幂等**：发消息必填 `requestId`，复用 user 消息行 `(session_id, request_id)` 唯一索引去重；重复请求返回该 requestId 对应的既有 user+assistant 消息（`reply_to_id` 关联），不重复调用模型。
- **溯源**：每条助手消息 `toolCallsJson` 记录每轮工具调用（名称/参数/是否成功/结果摘要/耗时/pendingActionId/preview），前端"AI 做了什么"与确认卡片渲染引用此合同（见 Produces 第 3 节）。
- **无 AI_API_KEY 降级**：`AssistantAgent.reply` 先查 `AiConfigGroupService.modelConfig(chat).apiKey()`，为空走规则式应答（仅"打开 XX 页面"类指令提示，不发起模型调用、不执行工具），消息正常落库（对齐计划② career 的确定性降级语义）。
- **模型协议降级**：NATIVE 协议调用抛 `AiUnavailableException` 且错误文案命中工具不支持特征时，当前会话永久降级 PROMPT 协议（`assistant_sessions.tool_protocol` 列持久化），后续轮次零重复开销；其余异常按"AI 暂不可用"兜底。
- **向后兼容**：本计划不改任何既有对外 API 行为；interview-service ws `start` 命令不传 `interviewId` 时行为完全不变（新增复用逻辑仅在其非空时生效，必须覆盖回归用例）；career/question/interview 仅追加内部端点，不改既有端点签名；`CareerInternalClient` 仅**追加**方法与 record，不改既有方法签名（计划①"三方法"合同仍成立）。
- **网关路由**：api-gateway 已有 `Path=/api/v2/ai/**` → `lb://ai-service` 路由，`/api/v2/ai/assistant/**` 自动覆盖，**本计划不改动 api-gateway**。
- 所有代码注释使用中文；JPA `ddl-auto: validate`，schema 变更必须走 Flyway 迁移文件（ai-service 的 `ai` schema，V5 迁移）；提示词模板放 `services/ai-service/src/main/resources/skills/assistant-system.md`。
- 每个 Task 结束执行 git commit（中文提交信息），commit 命令的工作目录为仓库根 `D:\projects\ai_interview_assistant`（PowerShell 5 下多条命令用分号分隔，不使用 `&&`）。

## 跨计划接口合同

### Consumes（来自计划①②③，本计划不得改动既有签名）

- `com.aiinterview.v2.common.feign.client.CareerInternalClient`：`position(positionId, userId)` / `resumeProfile(resumeId, userId)` / `applicationStatus(applicationId, userId)` / `stats()`，payload record `CareerPositionPayload/CareerResumeProfilePayload/CareerApplicationStatusPayload/CareerRoundPayload/CareerOfferPayload`（计划① Task 2）。本计划**追加** `applicationSummaries(userId)`（见 Produces 第 6 节）。
- `com.aiinterview.v2.common.feign.client.AiQuestionsClient`：本计划不直接消费（生题走 question-service 内部端点，由其内部消费），仅作为依赖存在。
- ai-service career 包（计划②）：`RoundBriefingAgent.roundBriefing(AiCareerClient.BriefingCommand)` 返回 `JsonNode`、失败抛 `CareerAgentException`（422）；`CareerAgentSupport.truncate(String, int)` 可复用；`BriefingCommand(userId, roundId, positionAnalysis, resumeProfile, previousSummaries, companyInfo)`（resumeProfile/previousSummaries/companyInfo 可空）。
- ai-service 基础设施：`AiGateway.chat(String system, String user, boolean jsonMode, int maxTokens, double temperature, String model)`（未配置密钥/调用失败抛 `AiGateway.AiUnavailableException`）、`AiGateway.preparationModel()` 的缓存模型路径、`AiConfigGroupService.modelConfig(ModelRole.chat)`、`JsonExtract.extract(String raw) -> String`（失败返回 null）、`ApiResponse.ok/failure` + `ApiError(code, message)` + `BusinessException(status, code, message)` + common-web `GlobalExceptionHandler`（BusinessException → HTTP status + failure 信封）、`UserContext.requireUserId()`、`SecurityHeaders.INTERNAL_TOKEN`。
- question-service（计划③）：`RecommendService.recommend(String userId, String positionId, String resumeId, Integer size)` 返回 `List<Question>`；`AiGenerateService.generate(String userId, AiGenerateCommand(positionId, resumeId, count, types, requestId))` 返回 `AiGenerateView(generated, sessionId, records, error)`；`QuestionView.from(Question, boolean withReferenceAnswer)`；`InternalQuestionController`（`/internal/questions`，计划③ Task 4 创建）。
- career-service（计划①）：`CareerQueryService`（Task 14）、`InternalCareerController`（`/internal/career`）、`ApplicationRepository`、`Application.getUpdatedAt()/getUserId()/getCompanyId()/getPositionId()/getStatus()`、`InterviewRoundRepository.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc`。
- interview-service（计划① Task 5 后）：`Interview.start(String id, String userId, String title, String scenarioId, String applicationId, String roundId)` 六参重载（空白归一化为 null）、`Interview.getApplicationId()/getRoundId()/getStatus()`；`InterviewCommand` 已含 `applicationId/roundId` 字段；`QuotaGateway.assertCanStart(String userId)`（402 `INSUFFICIENT_QUOTA`）；`ScenarioService.activeQuestions(scenarioId)`；ws handler `start(socket, userId, command)` 与 `sendError`。

### Produces（本计划输出 = 计划⑤ Web 智能体界面与运维的引用基准）

#### 1. 对外 API（前缀 `/api/v2/ai/assistant/sessions`，全部 ApiResponse 信封 + UserContext 鉴权）

```
POST /api/v2/ai/assistant/sessions                                        → ApiResponse<SessionView>
GET  /api/v2/ai/assistant/sessions                                        → ApiResponse<List<SessionView>>
GET  /api/v2/ai/assistant/sessions/{sessionId}/messages                   → ApiResponse<List<MessageView>>
POST /api/v2/ai/assistant/sessions/{sessionId}/messages                   → ApiResponse<SendMessageView>
POST /api/v2/ai/assistant/sessions/{sessionId}/actions/{actionId}/confirm → ApiResponse<ActionConfirmView>
```

逐字段 JSON 形状（camelCase，计划⑤按此渲染）：

- 请求：
  - `POST /sessions` body 可选 `{"title": "string，缺省「新的对话」"}`（≤160 字）。
  - `POST .../messages` body 必填 `{"requestId": "string ≤36 幂等键", "content": "string 1~12000 字"}`；`requestId` 缺失/非法 → 400 `VALIDATION_ERROR`。
- `SessionView`：
  ```json
  {"id": "…", "title": "新的对话", "createdAt": "ISO-8601", "updatedAt": "ISO-8601"}
  ```
- `MessageView`：
  ```json
  {
    "id": "…",
    "role": "user | assistant",
    "content": "string",
    "toolCalls": {…第 3 节 toolCallsJson…} 或 null（user 消息恒为 null；assistant 消息至少为 {"rounds":0,"calls":[]}）,
    "createdAt": "ISO-8601"
  }
  ```
- `SendMessageView`：`{"session": SessionView, "userMessage": MessageView, "assistantMessage": MessageView 或 null}`。`assistantMessage=null` 仅出现在 requestId 幂等重放且助手消息尚未写入的极端中断场景。
- `ActionConfirmView`：
  ```json
  {"actionId": "…", "status": "EXECUTED | FAILED", "toolName": "create_mock_interview", "result": {…} 或 null, "error": {"code": "…", "message": "…"} 或 null}
  ```
- 错误码：`SESSION_NOT_FOUND`（会话不存在或非本人，404）、`ACTION_NOT_FOUND`（404）、`ACTION_NOT_PENDING`（重复确认/已处理，409）、`VALIDATION_ERROR`（400）、`UNAUTHORIZED`（未登录，401）。
- 幂等语义：同 `requestId` 重复发消息返回首次的 user+assistant 消息对（不重复调用模型、不重复扣额度）；确认动作以 `actionId` 天然幂等（非 PENDING 状态确认返回 409）。

#### 2. 工具清单 JSON schema（LLM function 定义，`AssistantTools.specifications()` 精确合同）

| 工具名 | 参数（JSON schema） | 必填 | 底层调用 | 风险级别 |
|---|---|---|---|---|
| `search_knowledge` | `query: string`；`topK: integer 1~10 缺省 5` | `query` | knowledge-service `POST /internal/knowledge/search`（`{userId, query, topK}` → `data.hits[]`） | 只读 |
| `get_position` | `positionId: string` | `positionId` | `CareerInternalClient.position(positionId, userId)` | 只读 |
| `get_resume_profile` | `resumeId: string` | `resumeId` | `CareerInternalClient.resumeProfile(resumeId, userId)` | 只读 |
| `get_application_status` | `applicationId: string（可选；缺省=返回全部申请摘要列表）` | 无 | 传 id → `CareerInternalClient.applicationStatus(...)`；不传 → `applicationSummaries(userId)`（本计划新增） | 只读 |
| `generate_question_set` | `positionId?`、`resumeId?`、`count: integer 1~10 缺省 5`、`types: ["CONCEPT","CODING","SYSTEM_DESIGN","PROJECT","BEHAVIOR"] 可选` | 无 | question-service `POST /internal/questions/ai-generate`（本计划新增；内部完成 `aiQuestionGen` 配额扣减与退款） | 生成类（扣 AI 配额，直执行） |
| `recommend_questions` | `positionId?`、`resumeId?`、`size: integer 1~20 缺省 10` | 无 | question-service `GET /internal/questions/recommend`（本计划新增） | 只读 |
| `create_mock_interview` | `applicationId?`、`roundId?`、`scenarioId?`、`title?` | 无 | **首轮不执行**：创建 pendingAction 预览卡片；确认后 → interview-service `POST /internal/interviews/mock-create`（本计划新增） | **高危（需确认）** |
| `generate_briefing` | `applicationId: string`、`roundId: string` | 双必填 | `CareerInternalClient.applicationStatus(...)` 取 `position.analysis` → 进程内 `RoundBriefingAgent.roundBriefing(BriefingCommand)`（resumeProfile=null、previousSummaries=`List.of()`、companyInfo=null） | 生成类 |

工具描述词与参数描述的逐字定义在 Task 7 的 Java 代码中锁定（LangChain4j `ToolSpecification` + `JsonObjectSchema`）；计划⑤如需在前端展示工具清单，按本表渲染即可。

#### 3. `toolCallsJson` 结构（assistant 消息 `tool_calls_json` 列的存储内容 = `MessageView.toolCalls`）

```json
{
  "rounds": 2,
  "calls": [
    {
      "seq": 1,
      "name": "get_application_status",
      "arguments": {"applicationId": "app-1"},
      "ok": true,
      "summary": "共 2 个申请：字节跳动-Java 后端（INTERVIEWING，下一轮 TECH1）；美团-后端（WISHLIST）",
      "durationMs": 187,
      "pendingActionId": null,
      "preview": null
    },
    {
      "seq": 2,
      "name": "create_mock_interview",
      "arguments": {"applicationId": "app-1", "roundId": "round-1"},
      "ok": true,
      "summary": "已生成创建模拟面试确认卡片，等待用户确认",
      "durationMs": 45,
      "pendingActionId": "pa-1",
      "preview": {…第 4 节预览卡片…}
    }
  ]
}
```

字段规则（计划⑤渲染合同，键恒存在）：
- `rounds`：实际执行工具的轮数（每轮可含多个并行工具调用）；0 = 直接回答（含规则式降级与 AI 失败兜底）。
- `calls[].seq`：从 1 递增的调用序号（跨轮累计）。
- `calls[].arguments`：模型入参原样 JSON 对象（解析失败时为 `{}`）。
- `calls[].ok`：工具是否成功；`false` 时 `summary` 以「工具执行失败：」开头。
- `calls[].summary`：≤300 字的结果摘要（与回填模型的 modelResult 同源压缩），前端直接展示。
- `calls[].durationMs`：工具执行耗时（整数毫秒）。
- `calls[].pendingActionId` / `calls[].preview`：仅 `create_mock_interview` 生成确认卡片时非 null；其余调用恒为 null。
- user 消息落库 `tool_calls_json = '{}'`，视图层 `role=user` 时 `toolCalls` 输出 null。

#### 4. pendingAction 确认流（`ai.assistant_pending_actions` 表 = 确认卡片合同）

- 状态机：`PENDING → EXECUTED | FAILED`（确认端点执行成功/失败各落一态；非 PENDING 再确认 → 409 `ACTION_NOT_PENDING`）。
- `preview_json`（`create_mock_interview` 首轮生成，`calls[].preview` 与卡片渲染同源；申请/轮次解析失败时对应节点为 null，不影响卡片创建）：
  ```json
  {
    "type": "create_mock_interview",
    "interviewTitle": "字节跳动 Java 后端一面 模拟面试",
    "scenarioId": "s-backend-1",
    "application": {"id": "app-1", "companyName": "字节跳动", "positionTitle": "Java 后端", "status": "INTERVIEWING"},
    "round": {"id": "round-1", "roundType": "TECH1", "scheduledAt": "2026-12-20T14:00:00Z", "status": "PLANNED"},
    "quotaNote": "确认后将创建模拟面试并预检面试额度；开始后按实际时长扣费"
  }
  ```
- 确认执行 `POST .../actions/{actionId}/confirm`（body 无）：以**落库的原始 arguments_json**（非模型转述）执行 interview-service `mock-create`：
  - 成功：`status=EXECUTED`，`result` =
    ```json
    {"ok": true, "interviewId": "…", "title": "…", "scenarioId": "…", "applicationId": "…或null", "roundId": "…或null", "status": "LIVE", "nextStep": "请在实时面试页使用该 interviewId 发送 start 指令接入面试（/live?interviewId=…）"}
    ```
  - 失败（额度不足 402 / 场景无效 / 远程错误）：HTTP 200 + `status=FAILED`，`result = {"ok": false, "error": {"code": "…", "message": "…"}}`，`error` 同步携带（卡片内联渲染失败原因）；落库 `status=FAILED` + `result_json`，可重新发消息让助手再生成一次确认卡片。
  - 创建的面试为 LIVE 状态且携带 `applicationId/roundId`；用户从实时面试页以 ws `start` 携带 `interviewId` 接入（本计划 Task 4 为 ws start 新增复用逻辑，不传 interviewId 时行为不变）。
- 配额语义明确：**创建（确认执行）时仅做 `assertCanStart` 额度预检**（`UserQuotaClient.check`，余额不足 402 `INSUFFICIENT_QUOTA` → FAILED）；分钟扣费沿用"面试结束按时长扣费"的既有语义，不在创建时预扣（避免与结束扣费双重计费）。

#### 5. 网关路由改动结论

api-gateway `application.yml` 已存在路由 `ai-service: Path=/api/v2/ai/** → lb://ai-service`，`/api/v2/ai/assistant/**` 自动命中，**本计划零网关改动**（计划⑤无需等待路由变更）。

#### 6. 新增内部端点与 common-feign 契约（本计划追加，不改既有签名）

| 契约 | 定义 | 实现端点 | 语义 |
|---|---|---|---|
| `QuestionInternalClient`（新文件，Task 1） | `@FeignClient(name="question-service", path="/internal/questions")`：`recommend(userId, positionId?, resumeId?, size?)` / `aiGenerate(QuestionAiGenerateCommand)` | question-service `GET /internal/questions/recommend`、`POST /internal/questions/ai-generate`（Task 3） | userId 必传显式归属；推荐与生题复用计划③ `RecommendService`/`AiGenerateService`（生题配额扣减在 service 内完成）；`aiGenerate` 响应形状与对外 `AiGenerateView` 一致（`generated=false` 时 `sessionId=null`、error 带说明，配额已退） |
| `InterviewInternalClient`（新文件，Task 1） | `@FeignClient(name="interview-service", path="/internal/interviews")`：`mockCreate(MockInterviewCommand)` | interview-service `POST /internal/interviews/mock-create`（Task 4） | body `{"userId"(必填),"applicationId"?,"roundId"?,"scenarioId"?,"title"?}`；成功 data `{"interviewId","title","scenarioId","applicationId","roundId","status":"LIVE"}`；额度预检失败 402 `INSUFFICIENT_QUOTA`；场景无效 400 `SCENARIO_NOT_ACTIVE` |
| `CareerInternalClient`（追加，Task 1） | 新方法 `applicationSummaries(@RequestParam("userId") String userId)` + 新 record `CareerApplicationSummaryPayload` | career-service `GET /internal/career/application-summaries?userId=…`（Task 2） | data 为申请摘要数组：`[{"id","status","companyName","positionTitle","updatedAt","roundCount","nextRoundType","nextRoundScheduledAt"}]`（companyName/positionTitle/nextRound* 可 null，roundCount 整数），按 updatedAt 倒序 |

（`aiGenerate` 请求 record：`QuestionAiGenerateCommand(String userId, String requestId, String positionId, String resumeId, Integer count, List<String> types)`；响应 record：`QuestionAiGenerateView(boolean generated, String sessionId, List<PracticeRecordInternalView> records, String error)`，`PracticeRecordInternalView(String id, String sessionId, String title, String content, String type, String difficulty, List<String> tags, String referenceAnswer, boolean adopted)`——`referenceAnswer` 未作答为 null。）

#### 7. 失败与降级语义（实现者必读）

| 场景 | 行为 | 用户可见 |
|---|---|---|
| 无 `AI_API_KEY` | 规则式应答（页面导航提示），不调模型不执行工具 | 正常 200 助手消息，内容含页面路径或降级说明 |
| NATIVE 工具调用被网关拒绝（错误文案含 tool/function/不支持/unknown） | 当前会话永久降级 PROMPT 协议并重试本轮 | 一次正常回答（协议切换无感） |
| 模型调用失败（网络/超时/其他） | 兜底助手消息「AI 服务暂时不可用，请稍后重试。」（HTTP 200，user+assistant 均落库，rounds=0） | 消息可见，可再次发送重试 |
| 单个工具执行失败（Feign 断连/业务错误/AI 降级 422） | 该次调用 `ok=false`、summary「工具执行失败：…」回填模型继续对话，会话不中断 | toolCalls 中可见失败项；助手回答如实说明 |
| `create_mock_interview` 首轮调用 | 不执行，建 PENDING pendingAction + 预览卡片 | 确认卡片；确认后才创建面试 |
| 确认执行失败（402 额度不足/场景无效/远程错误） | pendingAction 置 FAILED，HTTP 200 返回 FAILED + error | 卡片内联展示失败原因 |
| 生题工具（`generate_question_set`）AI 失败 | question-service 内部端点返回 `generated=false`（配额已在 question-service 网关内退款），工具 `ok=false` 告知模型 | 助手回答说明生题失败可重试 |

---

### Task 1: common-feign 契约扩展（QuestionInternalClient / InterviewInternalClient / CareerInternalClient 追加）

**Files:**
- Create: `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/QuestionInternalClient.java`
- Create: `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/InterviewInternalClient.java`
- Modify: `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/CareerInternalClient.java`
- Create: `springcloud-v2/services/common-feign/src/test/java/com/aiinterview/v2/common/feign/AssistantInternalClientsContractTest.java`

**Interfaces:**
- Consumes: common 模块 `ApiResponse`；计划① `CareerInternalClient`（追加不改既有三方法）。
- Produces（跨计划合同）:
  - `QuestionInternalClient.recommend(userId, positionId, resumeId, size)` / `aiGenerate(QuestionAiGenerateCommand)` → Task 3 的 question-service 内部端点实现；Task 7 `AssistantTools` 消费。
  - `InterviewInternalClient.mockCreate(MockInterviewCommand)` → Task 4 的 interview-service 内部端点实现；Task 6 `AssistantActionService` 消费。
  - `CareerInternalClient.applicationSummaries(userId)` + `CareerApplicationSummaryPayload` → Task 2 的 career-service 内部端点实现；Task 7 `get_application_status`（无 applicationId 分支）消费。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/common-feign/src/test/java/com/aiinterview/v2/common/feign/AssistantInternalClientsContractTest.java`：

```java
package com.aiinterview.v2.common.feign;

import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.aiinterview.v2.common.feign.client.QuestionInternalClient;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.FeignClient;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 全局智能体新增内部契约锁定：不改计划①既有方法，仅追加。 */
class AssistantInternalClientsContractTest {

    @Test
    void questionClient契约锁定() {
        FeignClient annotation = QuestionInternalClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("question-service");
        assertThat(annotation.path()).isEqualTo("/internal/questions");
        List<String> names = Arrays.stream(QuestionInternalClient.class.getMethods())
                .map(java.lang.reflect.Method::getName)
                .filter(name -> !name.equals("toString") && !name.equals("hashCode") && !name.equals("equals"))
                .toList();
        assertThat(names).containsExactlyInAnyOrder("recommend", "aiGenerate");
    }

    @Test
    void interviewClient契约锁定() {
        FeignClient annotation = InterviewInternalClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("interview-service");
        assertThat(annotation.path()).isEqualTo("/internal/interviews");
        List<String> names = Arrays.stream(InterviewInternalClient.class.getMethods())
                .map(java.lang.reflect.Method::getName)
                .filter(name -> !name.equals("toString") && !name.equals("hashCode") && !name.equals("equals"))
                .toList();
        assertThat(names).containsExactly("mockCreate");
    }

    @Test
    void careerClient保留计划①三方法并追加applicationSummaries() {
        List<String> names = Arrays.stream(CareerInternalClient.class.getMethods())
                .map(java.lang.reflect.Method::getName)
                .filter(name -> !name.equals("toString") && !name.equals("hashCode") && !name.equals("equals"))
                .toList();
        assertThat(names).contains("position", "resumeProfile", "applicationStatus", "stats", "applicationSummaries");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl common-feign test -Dtest=AssistantInternalClientsContractTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: QuestionInternalClient`。

- [ ] **Step 3: 实现 QuestionInternalClient**

创建 `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/QuestionInternalClient.java`：

```java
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
 */
@FeignClient(name = "question-service", path = "/internal/questions")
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

    /** count 期望题数（1~10，缺省 5）；types 期望题型（空/缺省 = 模型自由搭配）。 */
    record QuestionAiGenerateCommand(String userId, String requestId, String positionId, String resumeId,
                                     Integer count, List<String> types) {
    }

    /** records 为按题组预创建的作答记录（题面来自 AI，adopted=false）。 */
    record QuestionAiGenerateView(boolean generated, String sessionId,
                                  List<PracticeRecordInternalView> records, String error) {
    }

    record PracticeRecordInternalView(String id, String sessionId, String title, String content, String type,
                                      String difficulty, List<String> tags, String referenceAnswer, boolean adopted) {
    }
}
```

- [ ] **Step 4: 实现 InterviewInternalClient**

创建 `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/InterviewInternalClient.java`：

```java
package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * interview-service 对内契约（计划④新增，供全局智能体高危确认动作 create_mock_interview 消费）。
 * mockCreate 创建 LIVE 状态且携带 applicationId/roundId 的模拟面试；userId 必填显式归属。
 * 执行前 interview-service 侧做面试额度预检：余额不足返回 HTTP 402 INSUFFICIENT_QUOTA。
 */
@FeignClient(name = "interview-service", path = "/internal/interviews")
public interface InterviewInternalClient {

    @PostMapping("/mock-create")
    ApiResponse<MockInterviewPayload> mockCreate(@RequestBody MockInterviewCommand command);

    /** title 缺省由服务端按时间生成；applicationId/roundId/scenarioId 均可空。 */
    record MockInterviewCommand(String userId, String applicationId, String roundId,
                                String scenarioId, String title) {
    }

    /** interviewId 可用于实时面试页 ws start 复用接入（计划④ Task 4）。 */
    record MockInterviewPayload(String interviewId, String title, String scenarioId,
                                String applicationId, String roundId, String status) {
    }
}
```

- [ ] **Step 5: CareerInternalClient 追加 applicationSummaries**

在 `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/CareerInternalClient.java` 的接口体内（`stats()` 方法之后、既有 record 之前）追加以下代码块（其余内容不动）：

```java
    /**
     * 全部申请摘要列表（计划④ get_application_status 工具不传 applicationId 时消费），
     * 按 updatedAt 倒序；nextRound* 为最早的 PLANNED 轮次（无则 null）。
     */
    @GetMapping("/application-summaries")
    ApiResponse<List<CareerApplicationSummaryPayload>> applicationSummaries(@RequestParam("userId") String userId);
```

并在文件末尾（最后一个 record 之后）追加 record：

```java
    /** roundCount 为未删除轮次总数；companyName/positionTitle 在关联缺失时为 null。 */
    record CareerApplicationSummaryPayload(String id, String status, String companyName, String positionTitle,
                                           Instant updatedAt, int roundCount, String nextRoundType,
                                           Instant nextRoundScheduledAt) {
    }
```

- [ ] **Step 6: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl common-feign test`（cwd: `springcloud-v2`）
Expected: 全部通过（含计划①③既有契约用例与新 3 用例）。

- [ ] **Step 7: 提交**

```powershell
git add springcloud-v2/services/common-feign; git commit -m "feat(common-feign): 新增智能体工具契约 Question/Interview 内部客户端并追加 career 申请摘要方法"
```

---

### Task 2: career-service 申请摘要内部端点（智能体"我的申请"数据源）

**Files:**
- Modify: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/repository/ApplicationRepository.java`
- Modify: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/CareerQueryService.java`
- Modify: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/InternalCareerController.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/CareerQuerySummariesTest.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/web/InternalApplicationSummariesHttpTest.java`

**Interfaces:**
- Consumes: 计划① `CareerQueryService`（构造器与既有方法）、`InternalCareerController`、`ApplicationRepository`、`CompanyRepository`、`PositionRepository`、`InterviewRoundRepository.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc`、实体 getter（`Application.getUpdatedAt()/getStatus()/getCompanyId()/getPositionId()`、`InterviewRound.getStatus()/getRoundType()/getScheduledAt()`）。
- Produces（跨计划合同）: `GET /internal/career/application-summaries?userId=…` → `ApiResponse<List<Map<String,Object>>>`，元素字段与 Task 1 `CareerApplicationSummaryPayload` 逐字对齐：`{"id","status","companyName","positionTitle","updatedAt","roundCount","nextRoundType","nextRoundScheduledAt"}`；按 updatedAt 倒序；`nextRound*` 取最早 PLANNED 轮次（无则 null）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/CareerQuerySummariesTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.Company;
import com.aiinterview.v2.career.entity.InterviewRound;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 申请摘要映射：智能体"我的申请进展"工具的数据出口（计划① Task 14 模式的追加）。 */
class CareerQuerySummariesTest {

    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final PositionRepository positions = mock(PositionRepository.class);
    private final ResumeRepository resumes = mock(ResumeRepository.class);
    private final InterviewRoundRepository rounds = mock(InterviewRoundRepository.class);
    private final OfferRepository offers = mock(OfferRepository.class);
    private final CareerQueryService service = new CareerQueryService(
            mock(PositionService.class), mock(ResumeService.class), mock(ApplicationService.class),
            applications, companies, positions, resumes, rounds, offers, new ObjectMapper());

    private Application application(String id, String status, String companyId, Instant updatedAt) {
        Application application = Mockito.mock(Application.class);
        when(application.getId()).thenReturn(id);
        when(application.getStatus()).thenReturn(com.aiinterview.v2.career.entity.ApplicationStatus.valueOf(status));
        when(application.getCompanyId()).thenReturn(companyId);
        when(application.getPositionId()).thenReturn("pos-1");
        when(application.getUpdatedAt()).thenReturn(updatedAt);
        return application;
    }

    @Test
    void 摘要聚合公司职位与下一轮信息() {
        when(applications.findByUserIdAndDeletedFalseOrderByUpdatedAtDesc("u-1"))
                .thenReturn(List.of(application("app-1", "INTERVIEWING", "c-1", Instant.parse("2026-12-14T00:00:00Z"))));
        Company company = Mockito.mock(Company.class);
        when(company.getName()).thenReturn("字节跳动");
        when(companies.findById("c-1")).thenReturn(Optional.of(company));
        Position position = Mockito.mock(Position.class);
        when(position.getTitle()).thenReturn("Java 后端");
        when(positions.findById("pos-1")).thenReturn(Optional.of(position));
        InterviewRound planned = Mockito.mock(InterviewRound.class);
        when(planned.getStatus()).thenReturn(com.aiinterview.v2.career.entity.RoundStatus.PLANNED);
        when(planned.getRoundType()).thenReturn("TECH1");
        when(planned.getScheduledAt()).thenReturn(Instant.parse("2026-12-20T14:00:00Z"));
        InterviewRound done = Mockito.mock(InterviewRound.class);
        when(done.getStatus()).thenReturn(com.aiinterview.v2.career.entity.RoundStatus.COMPLETED);
        when(rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc("app-1"))
                .thenReturn(List.of(done, planned));

        List<Map<String, Object>> summaries = service.applicationSummaries("u-1");

        assertThat(summaries).hasSize(1);
        Map<String, Object> summary = summaries.get(0);
        assertThat(summary.get("id")).isEqualTo("app-1");
        assertThat(summary.get("status")).isEqualTo("INTERVIEWING");
        assertThat(summary.get("companyName")).isEqualTo("字节跳动");
        assertThat(summary.get("positionTitle")).isEqualTo("Java 后端");
        assertThat(summary.get("roundCount")).isEqualTo(2);
        assertThat(summary.get("nextRoundType")).isEqualTo("TECH1");
        assertThat(summary.get("nextRoundScheduledAt")).isEqualTo(Instant.parse("2026-12-20T14:00:00Z"));
    }

    @Test
    void 公司缺失与无待办轮次时字段为null() {
        lenient().when(applications.findByUserIdAndDeletedFalseOrderByUpdatedAtDesc("u-1"))
                .thenReturn(List.of(application("app-2", "WISHLIST", null, Instant.parse("2026-12-13T00:00:00Z"))));
        lenient().when(positions.findById("pos-1")).thenReturn(Optional.empty());
        when(rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc("app-2")).thenReturn(List.of());

        List<Map<String, Object>> summaries = service.applicationSummaries("u-1");

        Map<String, Object> summary = summaries.get(0);
        assertThat(summary.get("companyName")).isNull();
        assertThat(summary.get("positionTitle")).isNull();
        assertThat(summary.get("roundCount")).isEqualTo(0);
        assertThat(summary.get("nextRoundType")).isNull();
        assertThat(summary.get("nextRoundScheduledAt")).isNull();
    }
}
```

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/web/InternalApplicationSummariesHttpTest.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.service.CareerQueryService;
import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 申请摘要内部端点：内部令牌保护 + userId 显式归属。 */
@SpringBootTest(classes = InternalApplicationSummariesHttpTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalApplicationSummariesHttpTest {

    private static final String TOKEN = "summaries-test-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean CareerQueryService queryService;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void 无令牌拒绝且携带userId查询摘要() throws Exception {
        when(queryService.applicationSummaries("u-1")).thenReturn(List.of(
                Map.of("id", "app-1", "status", "INTERVIEWING", "companyName", "字节跳动",
                        "positionTitle", "Java 后端", "roundCount", 2)));

        HttpResponse<String> denied = get("/internal/career/application-summaries?userId=u-1", null);
        assertThat(denied.statusCode()).isEqualTo(401);

        HttpResponse<String> ok = get("/internal/career/application-summaries?userId=u-1", TOKEN);
        assertThat(ok.statusCode()).isEqualTo(200);
        JsonNode data = mapper.readTree(ok.body()).path("data");
        assertThat(data.isArray()).isTrue();
        assertThat(data.get(0).path("id").asText()).isEqualTo("app-1");
        verify(queryService).applicationSummaries("u-1");
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5)).GET();
        if (token != null) {
            builder.header(InternalAuthFilter.headerName(), token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class,
            JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class,
            ServletWebServerFactoryAutoConfiguration.class})
    @ComponentScan(basePackageClasses = InternalCareerController.class)
    static class TestApp {

        @Bean
        InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }

        @Bean
        CareerQueryService careerQueryService() {
            return mock(CareerQueryService.class);
        }
    }
}
```

> 注：`InternalAuthFilter` 的构造器与 `headerName()` 以计划①合并后的实际代码为准（计划① Task 3/14 已在同构 HTTP 测试中使用；若方法名不同，按实际 API 等价替换，语义保持"无内部令牌 401、带令牌放行"）。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest=CareerQuerySummariesTest,InternalApplicationSummariesHttpTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 方法 applicationSummaries`（CareerQueryService）。

- [ ] **Step 3: 实现**

`ApplicationRepository` 追加查询方法（追加到接口体内，不动既有方法）：

```java
    /** 申请摘要列表（智能体工具 get_application_status 无 id 分支），按最近活动倒序。 */
    List<Application> findByUserIdAndDeletedFalseOrderByUpdatedAtDesc(String userId);
```

`CareerQueryService` 追加方法（追加到 `stats()` 之后）：

```java
    /** 全部申请摘要（计划④智能体工具消费）：公司/职位名宽容取用，nextRound 取最早 PLANNED 轮次。 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> applicationSummaries(String userId) {
        return applications.findByUserIdAndDeletedFalseOrderByUpdatedAtDesc(userId).stream()
                .map(this::summaryPayload)
                .toList();
    }

    private Map<String, Object> summaryPayload(Application application) {
        Company company = application.getCompanyId() == null ? null
                : companies.findById(application.getCompanyId()).orElse(null);
        Position position = application.getPositionId() == null ? null
                : positions.findById(application.getPositionId()).orElse(null);
        List<InterviewRound> roundList = rounds
                .findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc(application.getId());
        InterviewRound nextRound = roundList.stream()
                .filter(round -> "PLANNED".equals(round.getStatus().name()))
                .findFirst()
                .orElse(null);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", application.getId());
        payload.put("status", application.getStatus().name());
        payload.put("companyName", company == null ? null : company.getName());
        payload.put("positionTitle", position == null ? null : position.getTitle());
        payload.put("updatedAt", application.getUpdatedAt());
        payload.put("roundCount", roundList.size());
        payload.put("nextRoundType", nextRound == null ? null : nextRound.getRoundType());
        payload.put("nextRoundScheduledAt", nextRound == null ? null : nextRound.getScheduledAt());
        return payload;
    }
```

（需要同步补 import：`java.util.List`。）

`InternalCareerController` 追加端点（追加到 `stats()` 之后）：

```java
    @GetMapping("/application-summaries")
    public ApiResponse<List<Map<String, Object>>> applicationSummaries(@RequestParam String userId) {
        return ApiResponse.ok(queryService.applicationSummaries(userId));
    }
```

（需要同步补 import：`java.util.List`。）

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl career-service test`（cwd: `springcloud-v2`）
Expected: 全部通过（含计划①既有用例与新 3 用例）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/career-service; git commit -m "feat(career): 新增申请摘要内部端点供智能体查询全部申请进度"
```

---

### Task 3: question-service 内部推荐与内部 AI 生题端点

**Files:**
- Create: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/InternalAiGenerateCommand.java`
- Modify: `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/web/InternalQuestionController.java`
- Create: `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/InternalQuestionAssistantHttpTest.java`

**Interfaces:**
- Consumes: 计划③ `InternalQuestionController`（`/internal/questions`）、`RecommendService.recommend(userId, positionId, resumeId, size)`、`AiGenerateService.generate(userId, AiGenerateCommand)`、`AiGenerateView`、`QuestionView.from(Question, boolean)`。
- Produces（跨计划合同）:
  - `GET /internal/questions/recommend?userId=…&positionId?&resumeId?&size?` → `ApiResponse<List<QuestionView>>`（形状同对外用户端推荐，`referenceAnswer=null`）。
  - `POST /internal/questions/ai-generate` body `{"userId"(必填),"requestId"?,"positionId"?,"resumeId"?,"count"?,"types"?}` → `ApiResponse<AiGenerateView>`（形状同对外 `POST /questions/ai-generate`；配额扣减与退款在 `AiGenerateService`→`QuestionAiGateway` 内完成）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/question-service/src/test/java/com/aiinterview/v2/question/web/InternalQuestionAssistantHttpTest.java`：

```java
package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.aiinterview.v2.question.dto.AiGenerateCommand;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.service.AiGenerateService;
import com.aiinterview.v2.question.service.QuestionAdminService;
import com.aiinterview.v2.question.service.RecommendService;
import com.aiinterview.v2.question.entity.Question;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 智能体工具后端：内部推荐与内部 AI 生题端点契约（userId 显式归属）。 */
@SpringBootTest(classes = InternalQuestionAssistantHttpTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalQuestionAssistantHttpTest {

    private static final String TOKEN = "assistant-q-test-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean RecommendService recommendService;
    @MockitoBean AiGenerateService aiGenerateService;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void 无令牌拒绝且推荐透传userId() throws Exception {
        Question question = Question.create("q-1", "什么是 HashMap",
                "HashMap 的底层结构与扩容机制", "CONCEPT", "后端开发", "MEDIUM", List.of("Java"));
        when(recommendService.recommend("u-1", "pos-1", "res-1", 5)).thenReturn(List.of(question));

        assertThat(get("/internal/questions/recommend?userId=u-1&positionId=pos-1&resumeId=res-1&size=5", null)
                .statusCode()).isEqualTo(401);

        HttpResponse<String> ok = get("/internal/questions/recommend?userId=u-1&positionId=pos-1&resumeId=res-1&size=5", TOKEN);
        assertThat(ok.statusCode()).isEqualTo(200);
        JsonNode data = mapper.readTree(ok.body()).path("data");
        assertThat(data.get(0).path("title").asText()).isEqualTo("什么是 HashMap");
        assertThat(data.get(0).path("referenceAnswer").isNull()).isTrue();
        verify(recommendService).recommend("u-1", "pos-1", "res-1", 5);
    }

    @Test
    void 内部生题映射命令并返回AiGenerateView() throws Exception {
        when(aiGenerateService.generate("u-1", new AiGenerateCommand("pos-1", "res-1", 3,
                List.of("CODING"), "req-1")))
                .thenReturn(new AiGenerateView(true, "sess-1", List.of(), null));

        HttpResponse<String> response = post(TOKEN, """
                {"userId":"u-1","requestId":"req-1","positionId":"pos-1","resumeId":"res-1",
                 "count":3,"types":["CODING"]}
                """);
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode data = mapper.readTree(response.body()).path("data");
        assertThat(data.path("generated").asBoolean()).isTrue();
        assertThat(data.path("sessionId").asText()).isEqualTo("sess-1");
        verify(aiGenerateService).generate("u-1", new AiGenerateCommand("pos-1", "res-1", 3,
                List.of("CODING"), "req-1"));
    }

    @Test
    void 缺少userId返回400() throws Exception {
        HttpResponse<String> response = post(TOKEN, """
                {"count":3}
                """);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(response.body()).path("error").path("code").asText()).isEqualTo("EMPTY_USER_ID");
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5)).GET();
        if (token != null) {
            builder.header(InternalAuthFilter.headerName(), token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String token, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/questions/ai-generate"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header(InternalAuthFilter.headerName(), token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class,
            JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class,
            ServletWebServerFactoryAutoConfiguration.class})
    @ComponentScan(basePackageClasses = InternalQuestionController.class)
    static class TestApp {

        @Bean
        InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }

        @Bean
        QuestionAdminService questionAdminService() {
            return mock(QuestionAdminService.class);
        }
    }
}
```

> 注：`InternalAuthFilter` 构造器/headerName 同 Task 2 注释；`Question.create(...)` 参数顺序以计划③ Task 3 实体工厂为准（`create(id, title, content, type, category, difficulty, tags)`）；`ArgumentCaptor` import 未使用可删除。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl question-service test -Dtest=InternalQuestionAssistantHttpTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: InternalAiGenerateCommand`。

- [ ] **Step 3: 实现**

创建 `springcloud-v2/services/question-service/src/main/java/com/aiinterview/v2/question/dto/InternalAiGenerateCommand.java`：

```java
package com.aiinterview.v2.question.dto;

import java.util.List;

/** 内部 AI 生题命令：userId 必填（数据归属显式传入），其余字段与对外 AiGenerateCommand 一致。 */
public record InternalAiGenerateCommand(String userId, String requestId, String positionId, String resumeId,
                                        Integer count, List<String> types) {
}
```

修改 `InternalQuestionController`：构造器追加注入 `RecommendService` 与 `AiGenerateService`，并在类内追加两个端点（既有 admin 端点不动）：

```java
    /** 智能体工具 recommend_questions 后端：userId 显式归属，形状与对外用户端推荐一致。 */
    @GetMapping("/recommend")
    public ApiResponse<List<QuestionView>> recommend(@RequestParam String userId,
                                                     @RequestParam(required = false) String positionId,
                                                     @RequestParam(required = false) String resumeId,
                                                     @RequestParam(required = false) Integer size) {
        List<QuestionView> views = recommendService.recommend(userId, positionId, resumeId, size)
                .stream()
                .map(question -> QuestionView.from(question, false))
                .toList();
        return ApiResponse.ok(views);
    }

    /** 智能体工具 generate_question_set 后端：配额扣减/退款在 AiGenerateService 内完成。 */
    @PostMapping("/ai-generate")
    public ApiResponse<AiGenerateView> aiGenerate(@RequestBody InternalAiGenerateCommand command) {
        if (command == null || command.userId() == null || command.userId().isBlank()) {
            throw BusinessException.badRequest("EMPTY_USER_ID", "userId 不能为空");
        }
        AiGenerateView view = aiGenerateService.generate(command.userId(),
                new AiGenerateCommand(command.positionId(), command.resumeId(), command.count(),
                        command.types(), command.requestId()));
        return ApiResponse.ok(view);
    }
```

（构造器改为三参：`InternalQuestionController(QuestionAdminService adminService, RecommendService recommendService, AiGenerateService aiGenerateService)`；同步补 import：`AiGenerateCommand`、`AiGenerateView`、`RecommendService`、`AiGenerateService`、`java.util.List`。）

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl question-service test`（cwd: `springcloud-v2`）
Expected: 全部通过（含计划③既有用例与新 3 用例）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/question-service; git commit -m "feat(question): 新增内部推荐与内部 AI 生题端点供智能体工具消费"
```

---

### Task 4: interview-service 模拟面试创建内部端点 + ws start 支持 interviewId 复用

**Files:**
- Create: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/dto/MockInterviewCommand.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/service/InterviewService.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/web/InternalInterviewController.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/ws/InterviewWebSocketHandler.java`
- Create: `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/service/InterviewStartReuseTest.java`
- Create: `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/web/InternalMockCreateHttpTest.java`

**Interfaces:**
- Consumes: `InterviewService`（quotaGateway/interviews 已注入）、`QuotaGateway.assertCanStart`（402 `INSUFFICIENT_QUOTA`）、`Interview.start(...)` 六参重载（计划① Task 5）、`InterviewCommand.interviewId()`（既有）与 `applicationId()/roundId()`（计划① Task 5 追加）、`ScenarioService.activeQuestions`、`InternalInterviewController` 已注入的 `scenarioService`。
- Produces（跨计划合同）:
  - `POST /internal/interviews/mock-create`（Task 1 `InterviewInternalClient.mockCreate` 的服务端实现）：成功 data `{"interviewId","title","scenarioId","applicationId","roundId","status":"LIVE"}`；402 `INSUFFICIENT_QUOTA`（额度预检失败）；400 `SCENARIO_NOT_ACTIVE`（场景不存在/未启用）。
  - `InterviewService.resolveStartReuse(userId, requestedInterviewId)`：null/空白 → null（新建路径）；命中本人 LIVE 面试 → 返回该行（ws start 复用，不新建）；不存在/非本人/已结束 → 404 `INTERVIEW_NOT_REUSABLE`。
  - ws `start` 命令带 `interview_id` 时：复用既有 LIVE 面试行（不创建新行、沿用其标题与场景）；不传时行为与旧版完全一致（向后兼容回归必须覆盖）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/service/InterviewStartReuseTest.java`：

```java
package com.aiinterview.v2.interview.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.repository.AnswerRepository;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.repository.UtteranceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** ws start 复用判定：interviewId 命中本人 LIVE 面试才复用，否则报错；不传走新建路径。 */
class InterviewStartReuseTest {

    private final InterviewRepository interviews = mock(InterviewRepository.class);
    private final InterviewService service = new InterviewService(interviews,
            mock(UtteranceRepository.class), mock(AnswerRepository.class),
            mock(QuotaGateway.class), mock(ReportGateway.class), new ObjectMapper(), "./data/audio");

    private Interview live(String id, String userId) {
        Interview interview = Interview.start(id, userId, "模拟面试", "s-1", "app-1", "round-1");
        return interview;
    }

    @Test
    void 未传interviewId返回null走新建路径() {
        assertThat(service.resolveStartReuse("u-1", null)).isNull();
        assertThat(service.resolveStartReuse("u-1", "   ")).isNull();
    }

    @Test
    void 命中本人LIVE面试返回该行() {
        Interview existing = live("i-1", "u-1");
        when(interviews.findById("i-1")).thenReturn(Optional.of(existing));
        assertThat(service.resolveStartReuse("u-1", " i-1 ")).isSameAs(existing);
    }

    @Test
    void 不存在或非本人或已结束抛404() {
        when(interviews.findById("missing")).thenReturn(Optional.empty());
        Interview others = live("i-2", "u-9");
        Interview finished = live("i-3", "u-1");
        finished.finish("FINISHED", java.time.Instant.now(), 120, 1024);
        when(interviews.findById("i-2")).thenReturn(Optional.of(others));
        when(interviews.findById("i-3")).thenReturn(Optional.of(finished));

        assertThatThrownBy(() -> service.resolveStartReuse("u-1", "missing"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("INTERVIEW_NOT_REUSABLE");
                });
        assertThatThrownBy(() -> service.resolveStartReuse("u-1", "i-2")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.resolveStartReuse("u-1", "i-3")).isInstanceOf(BusinessException.class);
    }
}
```

> 注：`Interview.start` 六参重载与 `finish(...)` 为计划①/既有实体 API；`Mockito` 未使用可删除 import。

创建 `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/web/InternalMockCreateHttpTest.java`：

```java
package com.aiinterview.v2.interview.web;

import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.aiinterview.v2.interview.service.InterviewService;
import com.aiinterview.v2.interview.service.ScenarioService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** mock-create 内部端点契约：内部令牌保护、场景校验、委托 InterviewService.mockCreate。 */
@SpringBootTest(classes = InternalMockCreateHttpTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalMockCreateHttpTest {

    private static final String TOKEN = "mock-create-test-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean InterviewService interviewService;
    @MockitoBean ScenarioService scenarioService;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void 无令牌拒绝且成功创建返回payload() throws Exception {
        Map<String, Object> payload = Map.of("interviewId", "i-1", "title", "模拟面试",
                "scenarioId", "s-1", "applicationId", "app-1", "roundId", "round-1", "status", "LIVE");
        when(interviewService.mockCreate(org.mockito.ArgumentMatchers.any()))
                .thenReturn(payload);
        when(scenarioService.activeQuestions("s-1")).thenReturn(List.of());

        assertThat(post(null, """
                {"userId":"u-1","scenarioId":"s-1","applicationId":"app-1","roundId":"round-1","title":"模拟面试"}
                """).statusCode()).isEqualTo(401);

        HttpResponse<String> ok = post(TOKEN, """
                {"userId":"u-1","scenarioId":"s-1","applicationId":"app-1","roundId":"round-1","title":"模拟面试"}
                """);
        assertThat(ok.statusCode()).isEqualTo(200);
        JsonNode data = mapper.readTree(ok.body()).path("data");
        assertThat(data.path("interviewId").asText()).isEqualTo("i-1");
        assertThat(data.path("status").asText()).isEqualTo("LIVE");
        verify(interviewService).mockCreate(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void 场景无效返回400() throws Exception {
        when(scenarioService.activeQuestions("bad"))
                .thenThrow(new com.aiinterview.v2.common.error.BusinessException(404, "SCENARIO_NOT_FOUND", "场景不存在"));
        HttpResponse<String> response = post(TOKEN, """
                {"userId":"u-1","scenarioId":"bad"}
                """);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(response.body()).path("error").path("code").asText()).isEqualTo("SCENARIO_NOT_ACTIVE");
    }

    private HttpResponse<String> post(String token, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/interviews/mock-create"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header(InternalAuthFilter.headerName(), token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class,
            JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class,
            ServletWebServerFactoryAutoConfiguration.class})
    @ComponentScan(basePackageClasses = InternalInterviewController.class)
    static class TestApp {

        @Bean
        InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }

        @Bean
        InterviewService interviewService() {
            return mock(InterviewService.class);
        }

        @Bean
        ScenarioService scenarioService() {
            return mock(ScenarioService.class);
        }
    }
}
```

> 注：`InternalAuthFilter` 构造器/headerName 以实际代码为准；`@MockitoBean` 会覆盖 TestApp 中同名 `@Bean` mock（若存在装配冲突，改为仅在 TestApp 提供 mock Bean、删除 `@MockitoBean` 并用 `@Autowired` 字段 + Mockito `reset`——按编译/运行结果二选一，语义不变）。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl interview-service test -Dtest=InterviewStartReuseTest,InternalMockCreateHttpTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: MockInterviewCommand`。

- [ ] **Step 3: 实现**

创建 `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/dto/MockInterviewCommand.java`：

```java
package com.aiinterview.v2.interview.dto;

/**
 * 智能体确认动作创建模拟面试命令（计划④ InterviewInternalClient.mockCreate 的服务端入参）。
 * userId 必填显式归属；applicationId/roundId/scenarioId/title 均可空。
 */
public record MockInterviewCommand(String userId, String applicationId, String roundId,
                                   String scenarioId, String title) {
}
```

`InterviewService` 追加两个方法（追加到类尾部，不改构造器）：

```java
    /**
     * 智能体确认动作创建模拟面试：仅做额度预检 + 创建 LIVE 面试行（可携带申请/轮次关联）。
     * 分钟扣费沿用"面试结束按时长扣费"的既有语义，创建时不预扣，避免双重计费。
     */
    @Transactional
    public Map<String, Object> mockCreate(MockInterviewCommand command) {
        String userId = command.userId();
        if (userId == null || userId.isBlank()) {
            throw BusinessException.badRequest("EMPTY_USER_ID", "userId 不能为空");
        }
        quotaGateway.assertCanStart(userId);
        String scenarioId = command.scenarioId() == null ? "" : command.scenarioId().trim();
        String interviewId = UUID.randomUUID().toString().replace("-", "");
        String title = command.title() == null || command.title().isBlank()
                ? "模拟面试 " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                : command.title().trim();
        Interview interview = Interview.start(interviewId, userId, title, scenarioId,
                command.applicationId(), command.roundId());
        interviews.save(interview);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("interviewId", interviewId);
        payload.put("title", title);
        payload.put("scenarioId", scenarioId);
        payload.put("applicationId", interview.getApplicationId());
        payload.put("roundId", interview.getRoundId());
        payload.put("status", interview.getStatus());
        return payload;
    }

    /**
     * ws start 复用判定：requestedInterviewId 非空时校验"存在 + 本人 + LIVE"，
     * 命中返回既有行（复用接入，不新建）；不传/空白返回 null（新建路径，行为与旧版一致）。
     */
    public Interview resolveStartReuse(String userId, String requestedInterviewId) {
        if (requestedInterviewId == null || requestedInterviewId.isBlank()) {
            return null;
        }
        Interview existing = interviews.findById(requestedInterviewId.trim()).orElse(null);
        if (existing == null || !existing.getUserId().equals(userId) || !"LIVE".equals(existing.getStatus())) {
            throw BusinessException.notFound("INTERVIEW_NOT_REUSABLE", "指定面试不存在、已结束或不属于当前用户");
        }
        return existing;
    }
```

（同步补 import：`com.aiinterview.v2.interview.dto.MockInterviewCommand`、`java.time.LocalDateTime`、`java.time.format.DateTimeFormatter`、`java.util.LinkedHashMap`、`java.util.UUID`、`org.springframework.transaction.annotation.Transactional`——按文件既有 import 去重。）

`InternalInterviewController` 追加端点（既有 `scenarioService` 已注入）：

```java
    /** 智能体确认动作创建模拟面试：场景校验在本层做，创建与额度预检委托 InterviewService。 */
    @PostMapping("/interviews/mock-create")
    public ApiResponse<Map<String, Object>> mockCreate(@RequestBody MockInterviewCommand command) {
        String scenarioId = command.scenarioId() == null ? "" : command.scenarioId().trim();
        if (!scenarioId.isBlank()) {
            try {
                scenarioService.activeQuestions(scenarioId);
            } catch (Exception e) {
                throw BusinessException.badRequest("SCENARIO_NOT_ACTIVE", "面试场景不存在或未启用");
            }
        }
        return ApiResponse.ok(interviewService.mockCreate(command));
    }
```

（同步补 import：`com.aiinterview.v2.common.error.BusinessException`、`com.aiinterview.v2.interview.dto.MockInterviewCommand`。）

`InterviewWebSocketHandler.start(...)` 修改（复用判定在额度预检之前；其余逻辑保持原样）：

```java
    private void start(WebSocketSession socket, String userId, InterviewCommand command) {
        // 智能体已创建的 LIVE 面试可凭 interview_id 复用接入；不传时走新建路径（行为不变）
        Interview reuse = null;
        try {
            reuse = interviewService.resolveStartReuse(userId, command.interviewId());
        } catch (BusinessException e) {
            sendError(socket, e.getCode().toLowerCase(), e.getMessage());
            return;
        }
        String requestedScenario = command.scenarioId() == null ? "" : command.scenarioId().trim();
        String scenarioId = reuse != null && requestedScenario.isEmpty() ? reuse.getScenarioId() : requestedScenario;
        List<Map<String, Object>> questions;
        try {
            questions = scenarioId.isEmpty() ? List.of() : scenarioService.activeQuestions(scenarioId);
            quotaGateway.assertCanStart(userId);
        } catch (BusinessException e) {
            sendError(socket, e.getCode().toLowerCase(), e.getMessage());
            return;
        }
        String interviewId = reuse != null ? reuse.getId() : UUID.randomUUID().toString().replace("-", "");
        String title = reuse != null ? reuse.getTitle()
                : (command.title() == null || command.title().isBlank()
                    ? "面试 " + LocalDateTime.now().format(TITLE_FORMAT) : command.title().trim());
        Interview interview = reuse != null ? reuse
                : Interview.start(interviewId, userId, title, scenarioId,
                        command.applicationId(), command.roundId());
        try {
            WavWriter wav = new WavWriter(audioDir.resolve(interviewId + ".wav"));
            if (reuse == null) {
                interviews.save(interview);
            }
            // ……（以下与既有实现逐字一致：InterviewSession 创建、sessions.put、session_started
            // 事件、questions 非空时 pushNextQuestion，均不改动）
```

> 注意：`Interview.start` 六参重载与 `command.applicationId()/roundId()` 来自计划① Task 5；若合并后签名有差异按实际为准。`handleTextMessage` 中 `case "start" -> start(socket, userId, command);` 不变。

- [ ] **Step 4: 运行测试确认通过（含向后兼容回归）**

Run: `mvn -q -f services/pom.xml -pl interview-service test`（cwd: `springcloud-v2`）
Expected: 全部通过——既有 ws/实体/配额用例（不传 interviewId 行为不变）与新 6 用例全绿。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/interview-service; git commit -m "feat(interview): 新增模拟面试创建内部端点并支持 ws start 复用既有 LIVE 面试"
```

---

### Task 5: assistant 实体 + Flyway V5 迁移 + Repository

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/resources/db/migration/V5__assistant_sessions.sql`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/entity/AssistantSession.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/entity/AssistantMessage.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/entity/AssistantPendingAction.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/repository/AssistantSessionRepository.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/repository/AssistantMessageRepository.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/repository/AssistantPendingActionRepository.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/entity/AssistantEntitiesTest.java`

**Interfaces:**
- Consumes: ai-service JPA 既有模式（`default_schema: ai`、`ddl-auto: validate`、字符串 `@Id`、`Instant` 时间列）；Flyway `classpath:db/migration`（V1~V4 已存在）。
- Produces（后续 Task 全部消费）:
  - 表 `ai.assistant_sessions`（`tool_protocol` 列持久化 NATIVE/PROMPT 降级）、`ai.assistant_messages`（`request_id` 唯一索引幂等、`reply_to_id` 唯一索引关联助手回复、`tool_calls_json` 溯源）、`ai.assistant_pending_actions`（PENDING/EXECUTED/FAILED 状态机）。
  - 实体工厂与方法：`AssistantSession.create(id, userId)`、`autoTitle(content)`、`applyToolProtocol(protocol)`、`touch()`；`AssistantMessage.user(id, sessionId, requestId, content)`、`assistant(id, sessionId, replyToId, content, toolCallsJson)`、`isAssistant()`；`AssistantPendingAction.create(id, sessionId, userId, toolName, argumentsJson, previewJson)`、`isPending()`、`markExecuted(resultJson)`、`markFailed(resultJson)`。
  - Repository：`AssistantSessionRepository.findByUserIdOrderByUpdatedAtDesc / findByIdForUpdate（PESSIMISTIC_WRITE）`；`AssistantMessageRepository.findBySessionIdOrderByCreatedAtAscIdAsc / findBySessionIdAndRequestId / findByReplyToId`；`AssistantPendingActionRepository.findByIdAndSessionIdAndUserId`。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/entity/AssistantEntitiesTest.java`：

```java
package com.aiinterview.v2.ai.assistant.entity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** assistant 领域对象默认值与状态机（会话协议降级、消息角色、确认动作状态）。 */
class AssistantEntitiesTest {

    @Test
    void 会话默认标题与协议() {
        AssistantSession session = AssistantSession.create("s-1", "u-1");
        assertThat(session.getUserId()).isEqualTo("u-1");
        assertThat(session.getTitle()).isEqualTo("新的对话");
        assertThat(session.getToolProtocol()).isEqualTo("NATIVE");
        assertThat(session.getCreatedAt()).isNotNull();
        assertThat(session.getUpdatedAt()).isNotNull();
    }

    @Test
    void 首条消息自动命名且后续不覆盖() {
        AssistantSession session = AssistantSession.create("s-1", "u-1");
        session.autoTitle("帮我准备字节的后端一面");
        assertThat(session.getTitle()).isEqualTo("帮我准备字节的后端一面");
        session.autoTitle("再来一次");
        assertThat(session.getTitle()).isEqualTo("帮我准备字节的后端一面");
    }

    @Test
    void 协议仅接受NATIVE与PROMPT() {
        AssistantSession session = AssistantSession.create("s-1", "u-1");
        session.applyToolProtocol("PROMPT");
        assertThat(session.getToolProtocol()).isEqualTo("PROMPT");
        session.applyToolProtocol("NATIVE");
        assertThat(session.getToolProtocol()).isEqualTo("NATIVE");
        session.applyToolProtocol(null);
        assertThat(session.getToolProtocol()).isEqualTo("NATIVE");
    }

    @Test
    void 消息角色与关联字段() {
        AssistantMessage user = AssistantMessage.user("m-1", "s-1", "req-1", "你好");
        assertThat(user.getRole()).isEqualTo("user");
        assertThat(user.getRequestId()).isEqualTo("req-1");
        assertThat(user.getReplyToId()).isNull();
        assertThat(user.getToolCallsJson()).isEqualTo("{}");
        assertThat(user.isAssistant()).isFalse();

        AssistantMessage assistant = AssistantMessage.assistant("m-2", "s-1", "m-1", "已为你查询",
                "{\"rounds\":1,\"calls\":[]}");
        assertThat(assistant.getRole()).isEqualTo("assistant");
        assertThat(assistant.getReplyToId()).isEqualTo("m-1");
        assertThat(assistant.getRequestId()).isNull();
        assertThat(assistant.isAssistant()).isTrue();
    }

    @Test
    void 确认动作状态机() {
        AssistantPendingAction action = AssistantPendingAction.create("pa-1", "s-1", "u-1",
                "create_mock_interview", "{\"applicationId\":\"app-1\"}", "{\"type\":\"create_mock_interview\"}");
        assertThat(action.getStatus()).isEqualTo("PENDING");
        assertThat(action.isPending()).isTrue();
        action.markExecuted("{\"ok\":true}");
        assertThat(action.getStatus()).isEqualTo("EXECUTED");
        assertThat(action.isPending()).isFalse();
        assertThat(action.getExecutedAt()).isNotNull();
        assertThat(action.getResultJson()).isEqualTo("{\"ok\":true}");

        AssistantPendingAction failed = AssistantPendingAction.create("pa-2", "s-1", "u-1",
                "create_mock_interview", "{}", "{}");
        failed.markFailed("{\"ok\":false}");
        assertThat(failed.getStatus()).isEqualTo("FAILED");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantEntitiesTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 AssistantSession`。

- [ ] **Step 3: 创建 Flyway 迁移**

创建 `springcloud-v2/services/ai-service/src/main/resources/db/migration/V5__assistant_sessions.sql`：

```sql
-- 全局 AI 智能体：持久化会话/消息/高危确认动作（区别于 prepare 包的 JdbcTemplate 内存态模式）
CREATE TABLE ai.assistant_sessions (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(36) NOT NULL,
    title VARCHAR(160) NOT NULL,
    tool_protocol VARCHAR(16) NOT NULL DEFAULT 'NATIVE' CHECK (tool_protocol IN ('NATIVE', 'PROMPT')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_assistant_sessions_user_updated
    ON ai.assistant_sessions (user_id, updated_at DESC);

CREATE TABLE ai.assistant_messages (
    id VARCHAR(36) PRIMARY KEY,
    session_id VARCHAR(36) NOT NULL REFERENCES ai.assistant_sessions(id) ON DELETE CASCADE,
    request_id VARCHAR(36),
    reply_to_id VARCHAR(36),
    role VARCHAR(16) NOT NULL CHECK (role IN ('user', 'assistant')),
    content TEXT NOT NULL,
    tool_calls_json TEXT NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_assistant_request_user_only CHECK (role = 'user' OR request_id IS NULL)
);
CREATE UNIQUE INDEX uk_assistant_messages_request
    ON ai.assistant_messages (session_id, request_id) WHERE request_id IS NOT NULL;
CREATE UNIQUE INDEX uk_assistant_messages_reply
    ON ai.assistant_messages (reply_to_id) WHERE reply_to_id IS NOT NULL;
CREATE INDEX ix_assistant_messages_session_created
    ON ai.assistant_messages (session_id, created_at, id);

CREATE TABLE ai.assistant_pending_actions (
    id VARCHAR(36) PRIMARY KEY,
    session_id VARCHAR(36) NOT NULL REFERENCES ai.assistant_sessions(id) ON DELETE CASCADE,
    user_id VARCHAR(36) NOT NULL,
    tool_name VARCHAR(64) NOT NULL,
    arguments_json TEXT NOT NULL,
    preview_json TEXT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'EXECUTED', 'FAILED')),
    result_json TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    executed_at TIMESTAMPTZ
);
CREATE INDEX ix_assistant_pending_actions_session
    ON ai.assistant_pending_actions (session_id, created_at);
```

- [ ] **Step 4: 实现实体与 Repository**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/entity/AssistantSession.java`：

```java
package com.aiinterview.v2.ai.assistant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 智能体会话（持久化，区别于 prepare 包内存态会话）。
 * tool_protocol 记录工具调用协议：NATIVE（LangChain4j 工具规范）/ PROMPT（提示词 JSON 指令降级），
 * 网关不支持原生工具调用时按会话永久降级，避免每轮重复付出失败调用成本。
 */
@Entity
@Table(name = "assistant_sessions")
public class AssistantSession {

    public static final String DEFAULT_TITLE = "新的对话";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false, length = 160)
    private String title = DEFAULT_TITLE;

    @Column(name = "tool_protocol", nullable = false, length = 16)
    private String toolProtocol = "NATIVE";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AssistantSession() {
    }

    public static AssistantSession create(String id, String userId) {
        AssistantSession session = new AssistantSession();
        Instant now = Instant.now();
        session.id = id;
        session.userId = userId;
        session.createdAt = now;
        session.updatedAt = now;
        return session;
    }

    /** 首条用户消息自动命名（对齐 prepare 会话模式），后续消息不覆盖。 */
    public void autoTitle(String content) {
        if (DEFAULT_TITLE.equals(this.title) && content != null && !content.isBlank()) {
            String trimmed = content.trim();
            this.title = trimmed.length() <= 160 ? trimmed : trimmed.substring(0, 160);
        }
    }

    /** 仅接受 NATIVE/PROMPT，其他值归一化为 NATIVE。 */
    public void applyToolProtocol(String protocol) {
        this.toolProtocol = "PROMPT".equals(protocol) ? "PROMPT" : "NATIVE";
    }

    public void touch() {
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getTitle() {
        return title;
    }

    public String getToolProtocol() {
        return toolProtocol;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
```

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/entity/AssistantMessage.java`：

```java
package com.aiinterview.v2.ai.assistant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 智能体消息。user 消息携带 requestId（幂等键）；assistant 消息通过 replyToId 关联其回答的
 * user 消息（幂等重放取回），toolCallsJson 落库每轮工具调用溯源（见 Produces 第 3 节）。
 */
@Entity
@Table(name = "assistant_messages")
public class AssistantMessage {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "session_id", nullable = false, length = 36)
    private String sessionId;

    @Column(name = "request_id", length = 36)
    private String requestId;

    @Column(name = "reply_to_id", length = 36)
    private String replyToId;

    @Column(nullable = false, length = 16)
    private String role;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "tool_calls_json", nullable = false, columnDefinition = "text")
    private String toolCallsJson = "{}";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AssistantMessage() {
    }

    public static AssistantMessage user(String id, String sessionId, String requestId, String content) {
        AssistantMessage message = new AssistantMessage();
        message.id = id;
        message.sessionId = sessionId;
        message.requestId = requestId;
        message.role = "user";
        message.content = content;
        message.createdAt = Instant.now();
        return message;
    }

    public static AssistantMessage assistant(String id, String sessionId, String replyToId,
                                             String content, String toolCallsJson) {
        AssistantMessage message = new AssistantMessage();
        message.id = id;
        message.sessionId = sessionId;
        message.replyToId = replyToId;
        message.role = "assistant";
        message.content = content;
        message.toolCallsJson = toolCallsJson == null || toolCallsJson.isBlank() ? "{}" : toolCallsJson;
        message.createdAt = Instant.now();
        return message;
    }

    public boolean isAssistant() {
        return "assistant".equals(role);
    }

    public String getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getRequestId() {
        return requestId;
    }

    public String getReplyToId() {
        return replyToId;
    }

    public String getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public String getToolCallsJson() {
        return toolCallsJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
```

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/entity/AssistantPendingAction.java`：

```java
package com.aiinterview.v2.ai.assistant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 高危动作确认记录：create_mock_interview 首轮工具调用只创建 PENDING 预览卡片，
 * 用户确认后执行并落终态（EXECUTED/FAILED）。状态机：PENDING → EXECUTED | FAILED，不可逆。
 */
@Entity
@Table(name = "assistant_pending_actions")
public class AssistantPendingAction {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "session_id", nullable = false, length = 36)
    private String sessionId;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "tool_name", nullable = false, length = 64)
    private String toolName;

    /** 模型入参原样 JSON（确认执行以此为准，不使用模型转述）。 */
    @Column(name = "arguments_json", nullable = false, columnDefinition = "text")
    private String argumentsJson;

    /** 预览卡片 JSON（Produces 第 4 节合同）。 */
    @Column(name = "preview_json", nullable = false, columnDefinition = "text")
    private String previewJson;

    @Column(nullable = false, length = 16)
    private String status = "PENDING";

    @Column(name = "result_json", columnDefinition = "text")
    private String resultJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "executed_at")
    private Instant executedAt;

    protected AssistantPendingAction() {
    }

    public static AssistantPendingAction create(String id, String sessionId, String userId,
                                                String toolName, String argumentsJson, String previewJson) {
        AssistantPendingAction action = new AssistantPendingAction();
        action.id = id;
        action.sessionId = sessionId;
        action.userId = userId;
        action.toolName = toolName;
        action.argumentsJson = argumentsJson;
        action.previewJson = previewJson;
        action.createdAt = Instant.now();
        return action;
    }

    public boolean isPending() {
        return "PENDING".equals(status);
    }

    public void markExecuted(String resultJson) {
        this.status = "EXECUTED";
        this.resultJson = resultJson;
        this.executedAt = Instant.now();
    }

    public void markFailed(String resultJson) {
        this.status = "FAILED";
        this.resultJson = resultJson;
        this.executedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getUserId() {
        return userId;
    }

    public String getToolName() {
        return toolName;
    }

    public String getArgumentsJson() {
        return argumentsJson;
    }

    public String getPreviewJson() {
        return previewJson;
    }

    public String getStatus() {
        return status;
    }

    public String getResultJson() {
        return resultJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExecutedAt() {
        return executedAt;
    }
}
```

创建三个 Repository：

`springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/repository/AssistantSessionRepository.java`：

```java
package com.aiinterview.v2.ai.assistant.repository;

import com.aiinterview.v2.ai.assistant.entity.AssistantSession;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AssistantSessionRepository extends JpaRepository<AssistantSession, String> {

    List<AssistantSession> findByUserIdOrderByUpdatedAtDesc(String userId);

    /** 发消息时行锁串行化同会话并发发送（对齐 prepare 会话 FOR UPDATE 语义）。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AssistantSession s where s.id = :id")
    Optional<AssistantSession> findByIdForUpdate(@Param("id") String id);
}
```

`springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/repository/AssistantMessageRepository.java`：

```java
package com.aiinterview.v2.ai.assistant.repository;

import com.aiinterview.v2.ai.assistant.entity.AssistantMessage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AssistantMessageRepository extends JpaRepository<AssistantMessage, String> {

    List<AssistantMessage> findBySessionIdOrderByCreatedAtAscIdAsc(String sessionId);

    /** requestId 幂等重放入口（user 消息行，(session_id, request_id) 唯一索引兜底）。 */
    Optional<AssistantMessage> findBySessionIdAndRequestId(String sessionId, String requestId);

    /** 助手回复与被回答的 user 消息一一关联（reply_to_id 唯一索引兜底）。 */
    Optional<AssistantMessage> findByReplyToId(String replyToId);
}
```

`springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/repository/AssistantPendingActionRepository.java`：

```java
package com.aiinterview.v2.ai.assistant.repository;

import com.aiinterview.v2.ai.assistant.entity.AssistantPendingAction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AssistantPendingActionRepository extends JpaRepository<AssistantPendingAction, String> {

    /** 确认动作三重归属校验（id + 会话 + 用户），越权/错会话一律不存在。 */
    Optional<AssistantPendingAction> findByIdAndSessionIdAndUserId(String id, String sessionId, String userId);
}
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantEntitiesTest`（cwd: `springcloud-v2`）
Expected: 5 用例全部通过。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): 智能体会话/消息/确认动作实体与 Flyway V5 迁移"
```

---

### Task 6: AssistantActionService（高危动作 pending 创建与确认执行）

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantActionService.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantActionServiceTest.java`

**Interfaces:**
- Consumes: Task 5 `AssistantPendingActionRepository`/`AssistantPendingAction`、`ObjectMapper`；Task 1 `InterviewInternalClient.mockCreate(MockInterviewCommand)`。
- Produces（后续 Task 全部消费）:
  - `AssistantPendingAction createPending(String userId, String sessionId, String toolName, JsonNode arguments, JsonNode preview)`——生成 UUID 主键落库（PENDING）。
  - `ConfirmResult confirm(String userId, String sessionId, String actionId)`——`record ConfirmResult(String actionId, String status, String toolName, JsonNode result, ApiError error)`；状态机 PENDING → EXECUTED/FAILED；不存在 404 `ACTION_NOT_FOUND`、非 PENDING 409 `ACTION_NOT_PENDING`；执行失败（含 402 额度不足）返回 `status=FAILED` + `result={"ok":false,"error":{...}}`（HTTP 200，卡片内联渲染）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantActionServiceTest.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantPendingAction;
import com.aiinterview.v2.ai.assistant.repository.AssistantPendingActionRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 高危确认流：pending 创建、状态机、确认执行与失败语义（额度不足 → FAILED 而非 5xx）。 */
class AssistantActionServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AssistantPendingActionRepository repository;
    private InterviewInternalClient interviewClient;
    private AssistantActionService service;
    private AssistantPendingAction action;

    @BeforeEach
    void setUp() {
        repository = mock(AssistantPendingActionRepository.class);
        interviewClient = mock(InterviewInternalClient.class);
        service = new AssistantActionService(repository, interviewClient, MAPPER);
        action = AssistantPendingAction.create("pa-1", "s-1", "u-1", "create_mock_interview",
                "{\"applicationId\":\"app-1\",\"roundId\":\"round-1\",\"title\":\"模拟面试\"}",
                "{\"type\":\"create_mock_interview\"}");
        when(repository.findByIdAndSessionIdAndUserId("pa-1", "s-1", "u-1")).thenReturn(Optional.of(action));
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createPending生成UUID并保留参数与预览() throws Exception {
        AssistantPendingAction created = service.createPending("u-1", "s-1", "create_mock_interview",
                MAPPER.readTree("{\"applicationId\":\"app-1\"}"), MAPPER.readTree("{\"type\":\"create_mock_interview\"}"));
        assertThat(created.getId()).isNotBlank();
        assertThat(created.getStatus()).isEqualTo("PENDING");
        assertThat(created.getArgumentsJson()).contains("app-1");
        assertThat(created.getPreviewJson()).contains("create_mock_interview");
    }

    @Test
    void 确认执行成功返回EXECUTED与面试payload() throws Exception {
        when(interviewClient.mockCreate(new InterviewInternalClient.MockInterviewCommand(
                "u-1", "app-1", "round-1", null, "模拟面试")))
                .thenReturn(ApiResponse.ok(new InterviewInternalClient.MockInterviewPayload(
                        "i-1", "模拟面试", "", "app-1", "round-1", "LIVE")));

        AssistantActionService.ConfirmResult result = service.confirm("u-1", "s-1", "pa-1");

        assertThat(result.status()).isEqualTo("EXECUTED");
        assertThat(result.error()).isNull();
        assertThat(result.result().path("ok").asBoolean()).isTrue();
        assertThat(result.result().path("interviewId").asText()).isEqualTo("i-1");
        assertThat(result.result().path("nextStep").asText()).contains("/live");
        assertThat(action.getStatus()).isEqualTo("EXECUTED");
    }

    @Test
    void 额度不足确认返回FAILED而非抛5xx() {
        when(interviewClient.mockCreate(any())).thenThrow(
                new BusinessException(402, "INSUFFICIENT_QUOTA", "可用额度不足"));

        AssistantActionService.ConfirmResult result = service.confirm("u-1", "s-1", "pa-1");

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.error().code()).isEqualTo("INSUFFICIENT_QUOTA");
        assertThat(result.result().path("ok").asBoolean()).isFalse();
        assertThat(action.getStatus()).isEqualTo("FAILED");
    }

    @Test
    void 远程失败信封映射为FAILED() {
        when(interviewClient.mockCreate(any())).thenReturn(
                ApiResponse.failure(new com.aiinterview.v2.common.api.ApiError("REMOTE_ERROR", "面试服务返回失败")));

        AssistantActionService.ConfirmResult result = service.confirm("u-1", "s-1", "pa-1");

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.error().code()).isEqualTo("REMOTE_ERROR");
    }

    @Test
    void 不存在或非PENDING拒绝确认() {
        assertThatThrownBy(() -> service.confirm("u-1", "s-1", "missing"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("ACTION_NOT_FOUND"));

        action.markExecuted("{}");
        assertThatThrownBy(() -> service.confirm("u-1", "s-1", "pa-1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("ACTION_NOT_PENDING"));
    }

    @Test
    void 越权会话视为不存在() {
        assertThatThrownBy(() -> service.confirm("u-1", "s-other", "pa-1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("ACTION_NOT_FOUND"));
        Mockito.verify(repository).findByIdAndSessionIdAndUserId(eq("pa-1"), eq("s-other"), eq("u-1"));
    }
}
```

> 注：若 `repository.findByIdAndSessionIdAndUserId("missing", "s-1", "u-1")` 未 stub，Mockito 默认返回 null → Optional 处理按实现 `Optional.ofNullable(...).orElseThrow`。`JsonNode` 未使用可删除 import。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantActionServiceTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 AssistantActionService`。

- [ ] **Step 3: 实现 AssistantActionService**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantActionService.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantPendingAction;
import com.aiinterview.v2.ai.assistant.repository.AssistantPendingActionRepository;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 高危动作确认服务：create_mock_interview 首轮工具调用经 createPending 落库预览卡片，
 * 用户在确认端点触发 confirm 才真正调用 interview-service 创建面试。
 * 确认执行失败（额度不足/远程错误）落 FAILED 并以 HTTP 200 返回错误详情，供前端卡片内联渲染。
 */
@Service
public class AssistantActionService {

    private static final Logger log = LoggerFactory.getLogger(AssistantActionService.class);

    private final AssistantPendingActionRepository repository;
    private final InterviewInternalClient interviewClient;
    private final ObjectMapper mapper;

    public AssistantActionService(AssistantPendingActionRepository repository,
                                  InterviewInternalClient interviewClient,
                                  ObjectMapper mapper) {
        this.repository = repository;
        this.interviewClient = interviewClient;
        this.mapper = mapper;
    }

    public record ConfirmResult(String actionId, String status, String toolName, JsonNode result, ApiError error) {
    }

    @Transactional
    public AssistantPendingAction createPending(String userId, String sessionId, String toolName,
                                                JsonNode arguments, JsonNode preview) {
        AssistantPendingAction action = AssistantPendingAction.create(UUID.randomUUID().toString(),
                sessionId, userId, toolName,
                arguments == null ? "{}" : arguments.toString(),
                preview == null ? "{}" : preview.toString());
        return repository.save(action);
    }

    @Transactional
    public ConfirmResult confirm(String userId, String sessionId, String actionId) {
        AssistantPendingAction action = repository.findByIdAndSessionIdAndUserId(actionId, sessionId, userId)
                .orElseThrow(() -> BusinessException.notFound("ACTION_NOT_FOUND", "确认动作不存在"));
        if (!action.isPending()) {
            throw BusinessException.conflict("ACTION_NOT_PENDING", "该动作已处理，不能重复确认");
        }
        JsonNode args = parse(action.getArgumentsJson());
        try {
            ApiResponse<InterviewInternalClient.MockInterviewPayload> response = interviewClient.mockCreate(
                    new InterviewInternalClient.MockInterviewCommand(userId,
                            textOrNull(args, "applicationId"), textOrNull(args, "roundId"),
                            textOrNull(args, "scenarioId"), textOrNull(args, "title")));
            if (response == null || !response.success()) {
                ApiError error = response == null
                        ? new ApiError("REMOTE_ERROR", "面试服务返回失败")
                        : response.error();
                return fail(action, error);
            }
            InterviewInternalClient.MockInterviewPayload payload = response.data();
            ObjectNode result = mapper.createObjectNode();
            result.put("ok", true);
            result.put("interviewId", payload == null ? null : payload.interviewId());
            result.put("title", payload == null ? null : payload.title());
            result.put("scenarioId", payload == null ? null : payload.scenarioId());
            result.put("applicationId", payload == null ? null : payload.applicationId());
            result.put("roundId", payload == null ? null : payload.roundId());
            result.put("status", payload == null ? null : payload.status());
            result.put("nextStep", "请在实时面试页使用该 interviewId 发送 start 指令接入面试（/live?interviewId=…）");
            action.markExecuted(result.toString());
            log.info("智能体确认动作执行成功 actionId={} interviewId={}", actionId,
                    payload == null ? null : payload.interviewId());
            return new ConfirmResult(actionId, "EXECUTED", action.getToolName(), result, null);
        } catch (BusinessException e) {
            return fail(action, new ApiError(e.getCode(), e.getMessage()));
        } catch (Exception e) {
            log.warn("智能体确认动作执行异常 actionId={}: {}", actionId, e.getMessage());
            return fail(action, new ApiError("TOOL_EXECUTION_FAILED", String.valueOf(e.getMessage())));
        }
    }

    private ConfirmResult fail(AssistantPendingAction action, ApiError error) {
        ObjectNode result = mapper.createObjectNode();
        result.put("ok", false);
        ObjectNode errorNode = result.putObject("error");
        errorNode.put("code", error.code());
        errorNode.put("message", error.message());
        action.markFailed(result.toString());
        return new ConfirmResult(action.getId(), "FAILED", action.getToolName(), result, error);
    }

    private JsonNode parse(String json) {
        try {
            return mapper.readTree(json == null ? "{}" : json);
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    private String textOrNull(JsonNode args, String field) {
        JsonNode node = args == null ? null : args.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        String text = node.asText("").trim();
        return text.isEmpty() ? null : text;
    }
}
```

> 注：`BusinessException` 的 code 需要用 `e.getCode()`；额度不足 402 等业务异常在此转为 FAILED 结果而非向上抛出（合同见 Produces 第 7 节）。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantActionServiceTest`（cwd: `springcloud-v2`）
Expected: 6 用例全部通过。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): 高危动作确认服务（预览卡片落库与确认执行状态机）"
```

---

### Task 7: AssistantTools 工具注册表（8 工具定义 + 执行 + 高危拦截）

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantTools.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantToolsTest.java`

**Interfaces:**
- Consumes: Task 1 `CareerInternalClient`（含追加的 `applicationSummaries`）/`QuestionInternalClient`/`InterviewInternalClient`；计划② `RoundBriefingAgent.roundBriefing(AiCareerClient.BriefingCommand)`、`AiCareerClient.BriefingCommand`；计划① `CareerAgentSupport.truncate(String, int)`；既有 knowledge 内部搜索 `POST /internal/knowledge/search`（prepare 包同款调用，`ai.knowledge.service-url` 配置）；Task 6 `AssistantActionService.createPending`；`SecurityHeaders.INTERNAL_TOKEN`。
- Produces（Task 9 消费；工具合同见 Produces 第 2/3 节）:
  - `List<ToolSpecification> specifications()`——8 个工具的 LangChain4j 定义（名称/描述/参数 schema 逐字锁定）。
  - `boolean isHighRisk(String name)`——仅 `create_mock_interview` 为 true。
  - `ToolOutcome execute(String userId, String sessionId, String name, JsonNode arguments)`——`record ToolOutcome(boolean ok, String modelResult, String summary, String pendingActionId, JsonNode preview)`；任何异常转 `ok=false` +「工具执行失败：…」；高危工具创建 pendingAction 并返回预览。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantToolsTest.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.career.RoundBriefingAgent;
import com.aiinterview.v2.assistant.AssistantToolsTestSupport;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 工具注册表契约：8 个工具定义、高危拦截、参数校验与异常转文本（会话不中断）。 */
class AssistantToolsTest {

    private final AssistantTools tools = AssistantToolsTestSupport.tools();

    @Test
    void 工具清单含8个且高危仅create_mock_interview() {
        assertThat(tools.specifications()).extracting("name").containsExactlyInAnyOrder(
                "search_knowledge", "get_position", "get_resume_profile", "get_application_status",
                "generate_question_set", "recommend_questions", "create_mock_interview", "generate_briefing");
        assertThat(tools.isHighRisk("create_mock_interview")).isTrue();
        assertThat(tools.isHighRisk("search_knowledge")).isFalse();
    }

    @Test
    void 未知工具返回失败不抛异常() {
        var outcome = tools.execute("u-1", "s-1", "delete_everything",
                AssistantToolsTestSupport.objectNode());
        assertThat(outcome.ok()).isFalse();
        assertThat(outcome.modelResult()).contains("未知工具");
    }

    @Test
    void get_application_status无id时查全部摘要() {
        AssistantToolsTestSupport.CareerStub career = AssistantToolsTestSupport.career();
        when(career.client().applicationSummaries("u-1")).thenReturn(
                com.aiinterview.v2.common.api.ApiResponse.ok(java.util.List.of(
                        new com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerApplicationSummaryPayload(
                                "app-1", "INTERVIEWING", "字节跳动", "Java 后端", null, 2, "TECH1", null))));

        var outcome = AssistantToolsTestSupport.tools(career.client(), null, null).execute(
                "u-1", "s-1", "get_application_status", AssistantToolsTestSupport.objectNode());

        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.summary()).contains("1 个申请").contains("INTERVIEWING");
    }

    @Test
    void create_mock_interview首轮只建确认卡片不调创建接口() {
        AssistantToolsTestSupport.CareerStub career = AssistantToolsTestSupport.career();
        AssistantToolsTestSupport.InterviewStub interviews = AssistantToolsTestSupport.interviews();
        var actions = AssistantToolsTestSupport.actions();
        var args = AssistantToolsTestSupport.objectNode();
        args.putObject("application").put("id", "app-1");
        args.put("applicationId", "app-1");
        args.put("roundId", "round-1");
        args.put("title", "模拟面试");

        var outcome = AssistantToolsTestSupport.tools(career.client(), interviews.client(), actions.service())
                .execute("u-1", "s-1", "create_mock_interview", args);

        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.pendingActionId()).isNotBlank();
        assertThat(outcome.preview().path("type").asText()).isEqualTo("create_mock_interview");
        assertThat(outcome.modelResult()).contains("actionId=").contains("等待用户确认");
        Mockito.verifyNoInteractions(interviews.client());
        Mockito.verify(actions.service()).createPending(Mockito.eq("u-1"), Mockito.eq("s-1"),
                Mockito.eq("create_mock_interview"), Mockito.any(), Mockito.any());
    }

    @Test
    void 工具异常转为失败文本不抛出() {
        AssistantToolsTestSupport.CareerStub career = AssistantToolsTestSupport.career();
        when(career.client().position("pos-1", "u-1")).thenThrow(new RuntimeException("connect timeout"));

        var outcome = AssistantToolsTestSupport.tools(career.client(), null, null).execute(
                "u-1", "s-1", "get_position", AssistantToolsTestSupport.nodeWith("positionId", "pos-1"));

        assertThat(outcome.ok()).isFalse();
        assertThat(outcome.modelResult()).startsWith("工具执行失败：");
    }
}
```

> 注：`AssistantToolsTestSupport` 是 Task 实现步骤中创建的测试辅助类（见 Step 3 末尾），集中构造被 mock 的 Feign 客户端/服务与被测 `AssistantTools`，避免每个用例重复十几行 mock 装配；`RestClient` import 未使用可删除。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantToolsTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 AssistantTools`。

- [ ] **Step 3: 实现 AssistantTools 与测试辅助类**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantTools.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.career.CareerAgentSupport;
import com.aiinterview.v2.ai.career.RoundBriefingAgent;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.aiinterview.v2.common.feign.client.QuestionInternalClient;
import com.aiinterview.v2.common.security.SecurityHeaders;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonIntegerSchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 智能体工具注册表：8 个工具的定义与执行（合同见计划④ Produces 第 2 节）。
 * 权限边界：只读/生成类，无删除与支付；以当前用户身份显式传 userId 调内部接口；
 * 任何工具异常都转为"工具执行失败：…"文本回填模型，会话永不中断。
 * create_mock_interview 属高危（涉面试额度），首轮只经 AssistantActionService 建确认卡片。
 */
@Component
public class AssistantTools {

    private static final Logger log = LoggerFactory.getLogger(AssistantTools.class);
    public static final String TOOL_CREATE_MOCK_INTERVIEW = "create_mock_interview";
    /** 回填模型的工具结果上限（超出截断，保护上下文预算）。 */
    static final int MAX_MODEL_RESULT_CHARS = 2000;
    static final int MAX_SUMMARY_CHARS = 300;

    private final CareerInternalClient career;
    private final QuestionInternalClient questions;
    private final InterviewInternalClient interviews;
    private final AssistantActionService actions;
    private final RoundBriefingAgent briefingAgent;
    private final ObjectMapper mapper;
    private final RestClient knowledgeClient;

    public AssistantTools(CareerInternalClient career, QuestionInternalClient questions,
                          InterviewInternalClient interviews, AssistantActionService actions,
                          RoundBriefingAgent briefingAgent, ObjectMapper mapper,
                          RestClient.Builder restClientBuilder,
                          @Value("${ai.knowledge.service-url:http://localhost:8085}") String knowledgeServiceUrl,
                          @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken) {
        this.career = career;
        this.questions = questions;
        this.interviews = interviews;
        this.actions = actions;
        this.briefingAgent = briefingAgent;
        this.mapper = mapper;
        this.knowledgeClient = restClientBuilder.clone().baseUrl(knowledgeServiceUrl)
                .defaultHeader(SecurityHeaders.INTERNAL_TOKEN, internalToken).build();
    }

    public record ToolOutcome(boolean ok, String modelResult, String summary,
                              String pendingActionId, JsonNode preview) {
    }

    public boolean isHighRisk(String name) {
        return TOOL_CREATE_MOCK_INTERVIEW.equals(name);
    }

    /** 8 个工具定义（名称/描述/参数 schema 为计划⑤展示合同）。 */
    public List<ToolSpecification> specifications() {
        JsonObjectSchema searchKnowledge = JsonObjectSchema.builder()
                .addStringProperty("query", "要搜索的主题、问题或关键词")
                .addIntegerProperty("topK", "返回条数，1~10，缺省 5")
                .required("query").build();
        JsonObjectSchema positionIdOnly = JsonObjectSchema.builder()
                .addStringProperty("positionId", "职位 id")
                .required("positionId").build();
        JsonObjectSchema resumeIdOnly = JsonObjectSchema.builder()
                .addStringProperty("resumeId", "简历 id")
                .required("resumeId").build();
        JsonObjectSchema applicationStatusParams = JsonObjectSchema.builder()
                .addStringProperty("applicationId", "申请 id；不传时返回全部申请摘要列表")
                .build();
        JsonObjectSchema genQuestionsParams = JsonObjectSchema.builder()
                .addStringProperty("positionId", "职位 id，可选")
                .addStringProperty("resumeId", "简历 id，可选")
                .addIntegerProperty("count", "期望题数，1~10，缺省 5")
                .addProperty("types", JsonArraySchema.builder()
                        .items(JsonStringSchema.builder().build())
                        .description("期望题型：CONCEPT/CODING/SYSTEM_DESIGN/PROJECT/BEHAVIOR，可省略").build())
                .build();
        JsonObjectSchema recommendParams = JsonObjectSchema.builder()
                .addStringProperty("positionId", "职位 id，可选")
                .addStringProperty("resumeId", "简历 id，可选")
                .addIntegerProperty("size", "推荐题数，1~20，缺省 10")
                .build();
        JsonObjectSchema createMockParams = JsonObjectSchema.builder()
                .addStringProperty("applicationId", "申请 id，可选（关联申请）")
                .addStringProperty("roundId", "轮次 id，可选（关联轮次）")
                .addStringProperty("scenarioId", "面试场景 id，可选")
                .addStringProperty("title", "面试标题，可选")
                .build();
        JsonObjectSchema briefingParams = JsonObjectSchema.builder()
                .addStringProperty("applicationId", "申请 id")
                .addStringProperty("roundId", "轮次 id")
                .required("applicationId", "roundId").build();
        return List.of(
                ToolSpecification.builder().name("search_knowledge")
                        .description("搜索当前用户的面试知识库资料，返回可引用的资料片段")
                        .parameters(searchKnowledge).build(),
                ToolSpecification.builder().name("get_position")
                        .description("查询职位详情与 AI 解析结果（职责/要求/技术栈/考察点/与简历匹配度）")
                        .parameters(positionIdOnly).build(),
                ToolSpecification.builder().name("get_resume_profile")
                        .description("查询简历结构化档案（教育/经历/项目/技能/亮点/风险点）")
                        .parameters(resumeIdOnly).build(),
                ToolSpecification.builder().name("get_application_status")
                        .description("查询求职申请进度；不传 applicationId 时返回全部申请摘要列表")
                        .parameters(applicationStatusParams).build(),
                ToolSpecification.builder().name("generate_question_set")
                        .description("按职位/简历上下文生成一组刷题题并创建刷题会话（会扣减 AI 生题配额）")
                        .parameters(genQuestionsParams).build(),
                ToolSpecification.builder().name("recommend_questions")
                        .description("按职位与简历标签从题库推荐已有题目")
                        .parameters(recommendParams).build(),
                ToolSpecification.builder().name(TOOL_CREATE_MOCK_INTERVIEW)
                        .description("为指定申请/轮次创建模拟面试；该操作需要用户在确认卡片上确认后才会执行")
                        .parameters(createMockParams).build(),
                ToolSpecification.builder().name("generate_briefing")
                        .description("为某个面试轮次生成前情提要（公司速览/高频问题预测/自我介绍要点）")
                        .parameters(briefingParams).build());
    }

    /** 统一入口：异常一律转失败文本，会话不中断。 */
    public ToolOutcome execute(String userId, String sessionId, String name, JsonNode arguments) {
        long start = System.currentTimeMillis();
        ToolOutcome outcome;
        try {
            outcome = dispatch(userId, sessionId, name, arguments == null ? mapper.createObjectNode() : arguments);
        } catch (Exception e) {
            log.warn("智能体工具执行失败 name={} userId={}: {}", name, userId, e.getMessage());
            outcome = failed("工具执行失败：" + e.getMessage());
        }
        if (outcome.summary() != null && outcome.summary().length() > MAX_SUMMARY_CHARS) {
            String summary = CareerAgentSupport.truncate(outcome.summary(), MAX_SUMMARY_CHARS);
            outcome = new ToolOutcome(outcome.ok(), outcome.modelResult(), summary,
                    outcome.pendingActionId(), outcome.preview());
        }
        log.debug("智能体工具执行完成 name={} ok={} costMs={}", name, outcome.ok(),
                System.currentTimeMillis() - start);
        return outcome;
    }

    private ToolOutcome dispatch(String userId, String sessionId, String name, JsonNode args) {
        return switch (name) {
            case "search_knowledge" -> searchKnowledge(userId, args);
            case "get_position" -> getPosition(userId, args);
            case "get_resume_profile" -> getResumeProfile(userId, args);
            case "get_application_status" -> getApplicationStatus(userId, args);
            case "generate_question_set" -> generateQuestionSet(userId, args);
            case "recommend_questions" -> recommendQuestions(userId, args);
            case TOOL_CREATE_MOCK_INTERVIEW -> createMockInterview(userId, sessionId, args);
            case "generate_briefing" -> generateBriefing(userId, args);
            default -> failed("未知工具：" + name + "，请从提供的工具清单中选择。");
        };
    }

    private ToolOutcome searchKnowledge(String userId, JsonNode args) {
        String query = text(args, "query");
        if (query.isBlank()) {
            return failed("工具执行失败：请提供要搜索的主题或问题（query）。");
        }
        int topK = intArg(args, "topK", 1, 10, 5);
        SearchCommand command = new SearchCommand(userId, query, topK);
        JsonNode response = knowledgeClient.post().uri("/internal/knowledge/search")
                .contentType(MediaType.APPLICATION_JSON)
                .body(command)
                .retrieve()
                .body(JsonNode.class);
        JsonNode hits = response == null ? null : response.path("data").path("hits");
        if (hits == null || !hits.isArray() || hits.isEmpty()) {
            return simple(true, "没有找到相关知识库资料。", "知识库未命中（query=" + query + "）");
        }
        StringBuilder summary = new StringBuilder("知识库命中 ").append(hits.size()).append(" 条：");
        for (JsonNode hit : hits) {
            String title = hit.path("documentName").asText(hit.path("document_name").asText(""));
            if (!title.isBlank()) {
                summary.append("《").append(title).append("》；");
            }
        }
        return simple(true, CareerAgentSupport.truncate(hits.toString(), MAX_MODEL_RESULT_CHARS),
                summary.toString());
    }

    private ToolOutcome getPosition(String userId, JsonNode args) {
        String positionId = text(args, "positionId");
        if (positionId.isBlank()) {
            return failed("工具执行失败：缺少 positionId。");
        }
        CareerInternalClient.CareerPositionPayload payload = unwrap(career.position(positionId, userId));
        if (payload == null) {
            return failed("职位不存在或无权访问（positionId=" + positionId + "）。");
        }
        ObjectNode view = mapper.createObjectNode();
        view.put("id", payload.id());
        view.put("title", payload.title());
        view.put("companyName", payload.companyName());
        view.put("status", payload.status());
        view.set("analysis", payload.analysis());
        return simple(true, CareerAgentSupport.truncate(view.toString(), MAX_MODEL_RESULT_CHARS),
                "职位「" + payload.title() + "」（" + payload.status() + "）已获取" +
                        (payload.analysis() == null ? "，尚未进行 AI 解析" : "，含 AI 解析结果"));
    }

    private ToolOutcome getResumeProfile(String userId, JsonNode args) {
        String resumeId = text(args, "resumeId");
        if (resumeId.isBlank()) {
            return failed("工具执行失败：缺少 resumeId。");
        }
        CareerInternalClient.CareerResumeProfilePayload payload = unwrap(career.resumeProfile(resumeId, userId));
        if (payload == null) {
            return failed("简历不存在或无权访问（resumeId=" + resumeId + "）。");
        }
        ObjectNode view = mapper.createObjectNode();
        view.put("id", payload.id());
        view.put("version", payload.version());
        view.put("filename", payload.filename());
        view.put("status", payload.status());
        view.set("profile", payload.profile());
        return simple(true, CareerAgentSupport.truncate(view.toString(), MAX_MODEL_RESULT_CHARS),
                "简历 v" + payload.version() + "（" + payload.status() + "）档案已获取");
    }

    private ToolOutcome getApplicationStatus(String userId, JsonNode args) {
        String applicationId = text(args, "applicationId");
        if (applicationId.isBlank()) {
            List<CareerInternalClient.CareerApplicationSummaryPayload> summaries =
                    unwrapList(career.applicationSummaries(userId));
            if (summaries == null) {
                return failed("申请摘要查询失败。");
            }
            ArrayNode list = mapper.createArrayNode();
            StringBuilder summaryText = new StringBuilder("共 ").append(summaries.size()).append(" 个申请：");
            for (CareerInternalClient.CareerApplicationSummaryPayload summary : summaries) {
                ObjectNode item = list.addObject();
                item.put("id", summary.id());
                item.put("status", summary.status());
                item.put("companyName", summary.companyName());
                item.put("positionTitle", summary.positionTitle());
                item.put("roundCount", summary.roundCount());
                item.put("nextRoundType", summary.nextRoundType());
                item.put("nextRoundScheduledAt", summary.nextRoundScheduledAt() == null
                        ? null : summary.nextRoundScheduledAt().toString());
                summaryText.append(summary.companyName()).append("-").append(summary.positionTitle())
                        .append("（").append(summary.status()).append("）；");
            }
            return simple(true, CareerAgentSupport.truncate(list.toString(), MAX_MODEL_RESULT_CHARS),
                    summaries.isEmpty() ? "暂无申请记录" : summaryText.toString());
        }
        CareerInternalClient.CareerApplicationStatusPayload payload = unwrap(
                career.applicationStatus(applicationId, userId));
        if (payload == null) {
            return failed("申请不存在或无权访问（applicationId=" + applicationId + "）。");
        }
        return simple(true, CareerAgentSupport.truncate(mapper.valueToTree(payload).toString(), MAX_MODEL_RESULT_CHARS),
                "申请（" + payload.status() + "）进度已获取，含 " +
                        (payload.rounds() == null ? 0 : payload.rounds().size()) + " 个轮次与 " +
                        (payload.offers() == null ? 0 : payload.offers().size()) + " 个 Offer");
    }

    private ToolOutcome generateQuestionSet(String userId, JsonNode args) {
        QuestionInternalClient.QuestionAiGenerateCommand command =
                new QuestionInternalClient.QuestionAiGenerateCommand(userId,
                        UUID.randomUUID().toString(),
                        textOrNull(args, "positionId"), textOrNull(args, "resumeId"),
                        intArg(args, "count", 1, 10, 5), typesArg(args, "types"));
        ApiResponse<QuestionInternalClient.QuestionAiGenerateView> response = questions.aiGenerate(command);
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            return failed("AI 生题失败：" + (error == null ? "服务不可用" : error.message()) + "，可稍后重试。");
        }
        QuestionInternalClient.QuestionAiGenerateView view = response.data();
        if (view == null || !view.generated()) {
            return failed("AI 生题失败：" + (view == null ? "无返回" : view.error()) + "，可稍后重试。");
        }
        int questionCount = view.records() == null ? 0 : view.records().size();
        StringBuilder titles = new StringBuilder();
        ObjectNode result = mapper.createObjectNode();
        result.put("generated", true);
        result.put("sessionId", view.sessionId());
        result.put("count", questionCount);
        ArrayNode firstTitles = result.putArray("firstTitles");
        if (view.records() != null) {
            for (QuestionInternalClient.PracticeRecordInternalView record : view.records()) {
                firstTitles.add(record.title());
                if (titles.length() > 0) {
                    titles.append("；");
                }
                titles.append(record.title());
                if (firstTitles.size() >= 5) {
                    break;
                }
            }
        }
        return simple(true, CareerAgentSupport.truncate(result.toString(), MAX_MODEL_RESULT_CHARS),
                "已生成 " + questionCount + " 道题并创建刷题会话（sessionId=" + view.sessionId() + "）："
                        + CareerAgentSupport.truncate(titles.toString(), 120));
    }

    private ToolOutcome recommendQuestions(String userId, JsonNode args) {
        int size = intArg(args, "size", 1, 20, 10);
        ApiResponse<List<QuestionInternalClient.QuestionInternalView>> response =
                questions.recommend(userId, textOrNull(args, "positionId"),
                        textOrNull(args, "resumeId"), size);
        List<QuestionInternalClient.QuestionInternalView> items = unwrapList(response);
        if (items == null) {
            return failed("题目推荐查询失败。");
        }
        ArrayNode list = mapper.createArrayNode();
        StringBuilder summaryText = new StringBuilder("推荐 ").append(items.size()).append(" 题：");
        for (QuestionInternalClient.QuestionInternalView item : items) {
            ObjectNode node = list.addObject();
            node.put("title", item.title());
            node.put("type", item.type());
            node.put("difficulty", item.difficulty());
            node.set("tags", mapper.valueToTree(item.tags() == null ? List.of() : item.tags()));
            summaryText.append(item.title()).append("；");
        }
        return simple(true, CareerAgentSupport.truncate(list.toString(), MAX_MODEL_RESULT_CHARS),
                items.isEmpty() ? "题库暂无匹配题目" : CareerAgentSupport.truncate(summaryText.toString(), 200));
    }

    private ToolOutcome createMockInterview(String userId, String sessionId, JsonNode args) {
        // 高危：首轮不执行——预览卡片落库，等用户确认后经 AssistantActionService.confirm 执行
        JsonNode preview = buildMockPreview(userId, args);
        AssistantPendingAction action = actions.createPending(userId, sessionId,
                TOOL_CREATE_MOCK_INTERVIEW, args, preview);
        String modelResult = "【需用户确认】已生成确认卡片 actionId=" + action.getId()
                + "。请把卡片内容告知用户并等待其确认；确认前不得重复调用本工具。";
        return new ToolOutcome(true, modelResult, "已生成创建模拟面试确认卡片，等待用户确认",
                action.getId(), preview);
    }

    /** 预览卡片：只读查询丰富申请/轮次展示信息，失败降级为 null 字段，不影响卡片创建。 */
    private JsonNode buildMockPreview(String userId, JsonNode args) {
        ObjectNode preview = mapper.createObjectNode();
        preview.put("type", TOOL_CREATE_MOCK_INTERVIEW);
        String title = text(args, "title");
        preview.put("interviewTitle", title.isBlank() ? "模拟面试" : title);
        String scenarioId = textOrNull(args, "scenarioId");
        preview.put("scenarioId", scenarioId);
        preview.put("quotaNote", "确认后将创建模拟面试并预检面试额度；开始后按实际时长扣费");
        String applicationId = textOrNull(args, "applicationId");
        String roundId = textOrNull(args, "roundId");
        if (applicationId == null) {
            return preview;
        }
        try {
            CareerInternalClient.CareerApplicationStatusPayload status =
                    unwrap(career.applicationStatus(applicationId, userId));
            if (status == null) {
                return preview;
            }
            ObjectNode application = preview.putObject("application");
            application.put("id", status.id());
            application.put("companyName", status.position() == null ? null : status.position().companyName());
            application.put("positionTitle", status.position() == null ? null : status.position().title());
            application.put("status", status.status());
            if (status.rounds() != null) {
                CareerInternalClient.CareerRoundPayload target = null;
                for (CareerInternalClient.CareerRoundPayload round : status.rounds()) {
                    if (round.id() != null && round.id().equals(roundId)) {
                        target = round;
                        break;
                    }
                }
                if (target == null && roundId == null) {
                    target = status.rounds().stream()
                            .filter(round -> "PLANNED".equals(round.status()))
                            .findFirst()
                            .orElse(null);
                }
                if (target != null) {
                    ObjectNode roundNode = preview.putObject("round");
                    roundNode.put("id", target.id());
                    roundNode.put("roundType", target.roundType());
                    roundNode.put("scheduledAt", target.scheduledAt() == null
                            ? null : target.scheduledAt().toString());
                    roundNode.put("status", target.status());
                }
            }
        } catch (Exception e) {
            log.warn("确认卡片预览信息丰富失败 applicationId={}: {}", applicationId, e.getMessage());
        }
        return preview;
    }

    private ToolOutcome generateBriefing(String userId, JsonNode args) {
        String applicationId = text(args, "applicationId");
        String roundId = text(args, "roundId");
        if (applicationId.isBlank() || roundId.isBlank()) {
            return failed("工具执行失败：generate_briefing 需要 applicationId 与 roundId。");
        }
        CareerInternalClient.CareerApplicationStatusPayload status =
                unwrap(career.applicationStatus(applicationId, userId));
        if (status == null || status.position() == null) {
            return failed("申请或职位不存在或无权访问（applicationId=" + applicationId + "）。");
        }
        JsonNode briefing = briefingAgent.roundBriefing(new AiCareerClient.BriefingCommand(
                userId, roundId, status.position().analysis(), null, List.of(), null));
        int predicted = briefing == null || briefing.path("predictedQuestions").isArray()
                ? (briefing == null ? 0 : briefing.path("predictedQuestions").size()) : 0;
        return simple(true, CareerAgentSupport.truncate(briefing == null ? "" : briefing.toString(),
                        MAX_MODEL_RESULT_CHARS),
                "已生成轮次前情提要（含 " + predicted + " 条高频问题预测）");
    }

    // ---------- 工具函数 ----------

    private ToolOutcome simple(boolean ok, String modelResult, String summary) {
        return new ToolOutcome(ok, modelResult, summary, null, null);
    }

    private ToolOutcome failed(String message) {
        return new ToolOutcome(false, message, message, null, null);
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            throw new IllegalStateException(error == null
                    ? "内部服务返回失败" : error.code() + ": " + error.message());
        }
        return response.data();
    }

    private <T> List<T> unwrapList(ApiResponse<List<T>> response) {
        List<T> data = unwrap(response);
        return data == null ? List.of() : data;
    }

    private String text(JsonNode args, String field) {
        JsonNode node = args.get(field);
        return node == null || node.isNull() ? "" : node.asText("").trim();
    }

    private String textOrNull(JsonNode args, String field) {
        String text = text(args, field);
        return text.isEmpty() ? null : text;
    }

    private int intArg(JsonNode args, String field, int min, int max, int defaultValue) {
        JsonNode node = args.get(field);
        if (node == null || node.isNull() || !node.canConvertToInt()) {
            return defaultValue;
        }
        return Math.max(min, Math.min(max, node.asInt(defaultValue)));
    }

    private List<String> typesArg(JsonNode args, String field) {
        JsonNode node = args.get(field);
        if (node == null || !node.isArray() || node.isEmpty()) {
            return null;
        }
        List<String> types = new java.util.ArrayList<>();
        node.forEach(item -> {
            String value = item.asText("").trim();
            if (!value.isEmpty()) {
                types.add(value);
            }
        });
        return types.isEmpty() ? null : types;
    }

    private record SearchCommand(String userId, String query, int topK) {
    }

    /** 供测试读取（AssistantToolsTestSupport）；生产代码不使用。 */
    Map<String, Object> internals() {
        return new LinkedHashMap<>();
    }
}
```

创建测试辅助类 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantToolsTestSupport.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.career.RoundBriefingAgent;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.aiinterview.v2.common.feign.client.QuestionInternalClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.web.client.RestClient;

import static org.mockito.Mockito.mock;

/** 测试装配辅助：集中 mock 依赖并构造被测 AssistantTools。 */
final class AssistantToolsTestSupport {

    record CareerStub(CareerInternalClient client) {
    }

    record InterviewStub(InterviewInternalClient client) {
    }

    record ActionStub(AssistantActionService service) {
    }

    static CareerStub career() {
        return new CareerStub(mock(CareerInternalClient.class));
    }

    static InterviewStub interviews() {
        return new InterviewStub(mock(InterviewInternalClient.class));
    }

    static ActionStub actions() {
        return new ActionStub(mock(AssistantActionService.class));
    }

    static ObjectNode objectNode() {
        return new ObjectMapper().createObjectNode();
    }

    static ObjectNode nodeWith(String key, String value) {
        ObjectNode node = new ObjectMapper().createObjectNode();
        node.put(key, value);
        return node;
    }

    static AssistantTools tools() {
        return new AssistantTools(mock(CareerInternalClient.class), mock(QuestionInternalClient.class),
                mock(InterviewInternalClient.class), mock(AssistantActionService.class),
                mock(RoundBriefingAgent.class), new ObjectMapper(), RestClient.builder(),
                "http://localhost:8085", "test-token");
    }

    static AssistantTools tools(CareerInternalClient career, InterviewInternalClient interviews,
                                AssistantActionService actions) {
        return new AssistantTools(career, mock(QuestionInternalClient.class),
                interviews == null ? mock(InterviewInternalClient.class) : interviews,
                actions == null ? mock(AssistantActionService.class) : actions,
                mock(RoundBriefingAgent.class), new ObjectMapper(), RestClient.builder(),
                "http://localhost:8085", "test-token");
    }
}
```

> 注：`AssistantToolsTest` 中 `create_mock_interview` 用例的 `args` 构造删去无用的 `putObject("application")` 行（保留 `applicationId/roundId/title` 即可）；`RestClient` import 按需保留。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=AssistantToolsTest`（cwd: `springcloud-v2`）
Expected: 5 用例全部通过（`-am` 连带构建 common/common-web/common-feign 与 career 包）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): 智能体工具注册表（8 工具定义与以用户身份执行）"
```

---

### Task 8: AiGateway 扩展 chatWithTools（原生工具调用网关方法）

**Files:**
- Modify: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/service/AiGateway.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/service/AiGatewayChatWithToolsTest.java`

**Interfaces:**
- Consumes: 既有 `AiGateway.chatModel(...)` 缓存、`AiConfigGroupService.modelConfig(ModelRole.chat)`、LangChain4j `ChatRequest`/`AiMessage`/`ToolSpecification`。
- Produces（Task 9 消费）:
  - `public dev.langchain4j.data.message.AiMessage chatWithTools(java.util.List<ChatMessage> messages, java.util.List<ToolSpecification> tools)`——chat role 配置（与 `preparationModel()` 同款：jsonMode=false、maxTokens=1800、temperature=0.3、模型实例共享缓存）；未配置密钥抛 `AiUnavailableException("未配置模型密钥")`。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/service/AiGatewayChatWithToolsTest.java`：

```java
package com.aiinterview.v2.ai.service;

import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 网关原生工具调用扩展：无密钥确定性失败（有密钥路径依赖真实端点，由集成/冒烟覆盖）。 */
class AiGatewayChatWithToolsTest {

    @Test
    void 未配置模型密钥时抛AiUnavailableException() {
        AiConfigGroupService configService = mock(AiConfigGroupService.class);
        when(configService.modelConfig(ModelRole.chat))
                .thenReturn(new ModelConfig("https://api.openai.com/v1", "", "gpt-4o-mini"));
        AiGateway gateway = new AiGateway(configService, new AiProperties(
                "https://api.openai.com/v1", "", "gpt-4o-mini", null, null, null, null, null));

        assertThatThrownBy(() -> gateway.chatWithTools(List.of(UserMessage.from("你好")), List.of()))
                .isInstanceOf(AiGateway.AiUnavailableException.class)
                .hasMessageContaining("未配置模型密钥");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AiGatewayChatWithToolsTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 方法 chatWithTools`。

- [ ] **Step 3: 实现**

在 `AiGateway` 的 `preparationModel()` 方法之后追加（既有代码不动）：

```java
    /**
     * 原生工具调用（全局智能体）：与 preparationModel 共用 chat role 配置与模型缓存，
     * 失败抛 AiUnavailableException 由调用方按协议降级/兜底处理。
     */
    public dev.langchain4j.data.message.AiMessage chatWithTools(List<ChatMessage> messages,
                                                                List<ToolSpecification> tools) {
        ModelConfig config = configService.modelConfig(ModelRole.chat);
        if (config.apiKey().isBlank()) {
            throw new AiUnavailableException("未配置模型密钥");
        }
        OpenAiChatModel model = chatModel(config.baseUrl(), config.apiKey(), config.model(), false,
                1800, 0.3);
        return model.chat(ChatRequest.builder()
                .messages(messages)
                .toolSpecifications(tools)
                .build())
                .aiMessage();
    }
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AiGatewayChatWithToolsTest`（cwd: `springcloud-v2`）
Expected: 1 用例通过。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): AiGateway 扩展原生工具调用方法 chatWithTools"
```

---

### Task 9: AssistantAgent（双协议工具循环 + 无密钥规则式降级）

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/resources/skills/assistant-system.md`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantAgent.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantAgentTest.java`

**Interfaces:**
- Consumes: Task 7 `AssistantTools`（specifications/execute/isHighRisk）、Task 8 `AiGateway.chatWithTools`、`AiGateway.chat(system, user, jsonMode, maxTokens, temperature, model)`、`AiGateway.AiUnavailableException`、`AiConfigGroupService.modelConfig(ModelRole.chat)`、`JsonExtract.extract`、`CareerAgentSupport.truncate`。
- Produces（Task 10 消费）:
  - `Reply reply(String userId, String sessionId, List<ChatMessage> history, String toolProtocol)`——`record Reply(String content, JsonNode toolCalls, String toolProtocol)`；history 已含本轮用户消息（prepare 包同款约定）；返回的 `toolProtocol` 可能为降级后的 `PROMPT`（调用方持久化）。
  - `toolCalls` 结构 = Produces 第 3 节合同；`MAX_TOOL_ROUNDS = 5`。
  - 无密钥规则式应答：页面导航提示 + 固定降级文案（见 Produces 第 7 节），不调模型、不执行工具（`rounds=0`）。
  - skills 模板 `assistant-system.md`（运行期 classpath 加载，缺失时用内置兜底文案——模板缺失不致命，区别于 career 组的 422 语义，因为会话必须始终可用）。

- [ ] **Step 1: 创建提示词模板**

创建 `springcloud-v2/services/ai-service/src/main/resources/skills/assistant-system.md`：

```markdown
你是 AI 求职与备考助手，服务于一个覆盖「求职管道（公司/职位/简历/申请/轮次/Offer/入职）→ 刷题 → 模拟面试 → 报告复盘」的面试准备系统。

职责：
1. 用中文回答求职全流程与系统使用问题；结合工具返回的真实数据回答，禁止编造用户不存在的申请、职位、简历或题目。
2. 用户询问"我的申请/职位/简历/轮次进展"时，先调用 get_application_status（不传 applicationId 可列出全部申请摘要），再用结果回答。
3. 用户想练习时：有明确职位/简历上下文用 generate_question_set（会扣减 AI 生题额度，需提前说明）；只想找题库题用 recommend_questions。
4. 用户要"来一场模拟面试"时调用 create_mock_interview 生成确认卡片，并明确告知用户"需要在卡片上确认后才会创建"；确认前绝不重复调用该工具。
5. 轮次临近或用户提到"下周要面试/一面"时，可主动建议并用 generate_briefing 生成前情提要。

回答风格：先给结论再给依据，引用工具结果时注明来源（申请/职位/资料标题）；信息不足时先调用工具获取，仍不足则向用户澄清。

安全边界：只能调用提供的只读/生成类工具；没有删除、支付、账号类工具；工具失败时如实告知并给出下一步建议，不假装成功。
```

- [ ] **Step 2: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantAgentTest.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 双协议工具循环 + 轮数上限 + 无密钥规则式降级（合同见计划④ Produces 第 3/7 节）。 */
class AssistantAgentTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AssistantAgent agentWithKey(AiConfigGroupService configService) {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = AssistantToolsTestSupport.tools();
        return new AssistantAgent(gateway, configService, tools, MAPPER, RestClient.builder());
    }

    private AiConfigGroupService configWithKey(String apiKey) {
        AiConfigGroupService configService = mock(AiConfigGroupService.class);
        when(configService.modelConfig(ModelRole.chat))
                .thenReturn(new ModelConfig("https://api.openai.com/v1", apiKey, "gpt-4o-mini"));
        return configService;
    }

    @Test
    void 无密钥走规则式应答且不调模型不执行工具() {
        AiConfigGroupService configService = configWithKey("");
        AssistantAgent agent = agentWithKey(configService);
        AiGateway gateway = Mockito.mock(AiGateway.class);
        AssistantTools tools = Mockito.mock(AssistantTools.class);
        AssistantAgent ruleAgent = new AssistantAgent(gateway, configService, tools, MAPPER, RestClient.builder());

        AssistantAgent.Reply reply = ruleAgent.reply("u-1", "s-1",
                List.of(UserMessage.from("打开刷题页面")), "NATIVE");

        assertThat(reply.toolProtocol()).isEqualTo("NATIVE");
        assertThat(reply.content()).contains("/practice").contains("未配置模型密钥");
        assertThat(reply.toolCalls().path("rounds").asInt()).isZero();
        assertThat(reply.toolCalls().path("calls").isEmpty()).isTrue();
        verify(gateway, Mockito.never()).chatWithTools(anyList(), anyList());
        verify(gateway, Mockito.never()).chat(anyString(), anyString(), anyBoolean(), anyInt(), anyDouble(), any());
        Mockito.verifyNoInteractions(tools);
    }

    @Test
    void 无密钥非导航类指令返回固定降级文案() {
        AssistantAgent agent = agentWithKey(configWithKey(""));
        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("帮我生成一套题")), "NATIVE");
        assertThat(reply.content()).contains("降级").contains("打开");
    }

    @Test
    void native模式执行工具并在下一轮回答() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AiConfigGroupService configService = configWithKey("sk-test");
        AssistantAgent agent = new AssistantAgent(gateway, configService, tools, MAPPER, RestClient.builder());
        ToolExecutionRequest request = ToolExecutionRequest.builder().id("call-1")
                .name("get_application_status").arguments("{\"applicationId\":\"app-1\"}").build();
        when(gateway.chatWithTools(anyList(), anyList()))
                .thenReturn(AiMessage.from(List.of(request)))
                .thenReturn(AiMessage.from("你的申请当前处于 INTERVIEWING 阶段。"));
        when(tools.execute(eq("u-1"), eq("s-1"), eq("get_application_status"), any()))
                .thenReturn(new AssistantTools.ToolOutcome(true, "申请状态 INTERVIEWING",
                        "申请 INTERVIEWING，含 2 个轮次", null, null));

        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("我的申请进展如何")), "NATIVE");

        assertThat(reply.content()).isEqualTo("你的申请当前处于 INTERVIEWING 阶段。");
        assertThat(reply.toolCalls().path("rounds").asInt()).isEqualTo(1);
        JsonNode call = reply.toolCalls().path("calls").get(0);
        assertThat(call.path("name").asText()).isEqualTo("get_application_status");
        assertThat(call.path("ok").asBoolean()).isTrue();
        assertThat(call.path("summary").asText()).contains("INTERVIEWING");
        assertThat(call.path("pendingActionId").isNull()).isTrue();
        assertThat(call.path("durationMs").isNumber()).isTrue();
    }

    @Test
    void 达到工具轮数上限后不再执行新工具() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        ToolExecutionRequest request = ToolExecutionRequest.builder().id("call-x")
                .name("search_knowledge").arguments("{\"query\":\"Java\"}").build();
        when(gateway.chatWithTools(anyList(), anyList()))
                .thenAnswer(invocation -> AiMessage.from(List.of(request)));
        when(tools.execute(anyString(), anyString(), anyString(), any()))
                .thenReturn(new AssistantTools.ToolOutcome(true, "命中资料", "知识库命中 1 条", null, null));

        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("继续搜")), "NATIVE");

        assertThat(reply.content()).contains("上限");
        verify(gateway, times(AssistantAgent.MAX_TOOL_ROUNDS + 1)).chatWithTools(anyList(), anyList());
        verify(tools, times(AssistantAgent.MAX_TOOL_ROUNDS)).execute(anyString(), anyString(), anyString(), any());
    }

    @Test
    void prompt协议解析tool_callJSON并执行() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        when(gateway.chat(anyString(), anyString(), eq(false), anyInt(), anyDouble(), any()))
                .thenReturn("{\"tool_call\":{\"name\":\"get_position\",\"arguments\":{\"positionId\":\"p-1\"}}}",
                        "这是 JD 的核心考察点……");
        when(tools.execute(eq("u-1"), eq("s-1"), eq("get_position"), any()))
                .thenReturn(new AssistantTools.ToolOutcome(true, "JD 内容", "职位已获取", null, null));

        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("这个职位考什么")), "PROMPT");

        assertThat(reply.content()).isEqualTo("这是 JD 的核心考察点……");
        assertThat(reply.toolProtocol()).isEqualTo("PROMPT");
        assertThat(reply.toolCalls().path("calls").get(0).path("name").asText()).isEqualTo("get_position");
    }

    @Test
    void native工具不支持异常时降级prompt协议() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        when(gateway.chatWithTools(anyList(), anyList()))
                .thenThrow(new AiGateway.AiUnavailableException("400 Bad Request: tools is not supported"));
        when(gateway.chat(anyString(), anyString(), eq(false), anyInt(), anyDouble(), any()))
                .thenReturn("直接回答，无需工具。");

        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("你好")), "NATIVE");

        assertThat(reply.toolProtocol()).isEqualTo("PROMPT");
        assertThat(reply.content()).isEqualTo("直接回答，无需工具。");
        assertThat(reply.toolCalls().path("rounds").asInt()).isZero();
    }
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantAgentTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 AssistantAgent`。

- [ ] **Step 4: 实现 AssistantAgent**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantAgent.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.career.CareerAgentSupport;
import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.ai.service.JsonExtract;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 全局智能体工具循环（对齐 prepare 包 PreparationAgent 模式，上限 5 轮）。
 * 协议：NATIVE（AiGateway.chatWithTools 原生工具规范）→ 网关不支持工具时按会话永久降级
 * PROMPT（系统提示词注入 JSON 指令协议 + JsonExtract 解析 tool_call）→ 无模型密钥时规则式
 * 应答（仅"打开 XX 页面"类指令提示，不发起模型调用）。工具异常一律转文本回填，会话不中断。
 */
@Service
public class AssistantAgent {

    private static final Logger log = LoggerFactory.getLogger(AssistantAgent.class);
    static final int MAX_TOOL_ROUNDS = 5;
    static final String AI_DOWN_REPLY = "AI 服务暂时不可用，请稍后重试。";
    static final String TOOL_ROUND_LIMIT_REPLY = "工具调用已达到 " + MAX_TOOL_ROUNDS
            + " 轮上限，请根据已获取的信息直接回答。";
    private static final String BUILTIN_SYSTEM_PROMPT = """
            你是 AI 求职与备考助手。用中文回答求职全流程与系统使用问题；结合工具返回的真实数据回答，
            禁止编造用户不存在的数据。工具失败时如实告知并给出下一步建议。
            """;
    private static final String PROMPT_PROTOCOL_INSTRUCTIONS = """

            —— 工具调用协议（必须遵守）——
            当需要调用工具时，只输出一个 JSON 对象，不要输出任何其他文字：
            {"tool_call": {"name": "工具名", "arguments": {…参数…}}}
            系统会执行工具并返回结果，之后你可以继续调用工具或直接回答。
            不需要工具时，直接用中文回答，不要输出 JSON。
            """;

    private final AiGateway gateway;
    private final AiConfigGroupService configService;
    private final AssistantTools tools;
    private final ObjectMapper mapper;
    private final String systemPrompt;

    public record Reply(String content, JsonNode toolCalls, String toolProtocol) {
    }

    public AssistantAgent(AiGateway gateway, AiConfigGroupService configService, AssistantTools tools,
                          ObjectMapper mapper, RestClient.Builder restClientBuilder,
                          @Value("${ai.security.internal-token:dev-only-secret-change-me-please}")
                          String internalToken) {
        this.gateway = gateway;
        this.configService = configService;
        this.tools = tools;
        this.mapper = mapper;
        this.systemPrompt = loadSystemPrompt(restClientBuilder, internalToken);
    }

    public Reply reply(String userId, String sessionId, List<ChatMessage> history, String toolProtocol) {
        if (modelKeyMissing()) {
            return ruleReply(history);
        }
        if ("PROMPT".equals(toolProtocol)) {
            return promptLoop(userId, sessionId, history);
        }
        try {
            return nativeLoop(userId, sessionId, history);
        } catch (AiGateway.AiUnavailableException e) {
            if (toolUnsupported(e)) {
                log.warn("网关不支持原生工具调用，会话 {} 永久降级 PROMPT 协议: {}", sessionId, e.getMessage());
                return promptLoop(userId, sessionId, history);
            }
            throw e;
        }
    }

    // ---------- 原生工具协议（LangChain4j ToolSpecification） ----------

    private Reply nativeLoop(String userId, String sessionId, List<ChatMessage> history) {
        ObjectNode trace = emptyTrace();
        ArrayNode calls = (ArrayNode) trace.path("calls");
        List<ChatMessage> messages = new java.util.ArrayList<>();
        messages.add(SystemMessage.from(systemPrompt));
        messages.addAll(history);
        int seq = 0;
        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            AiMessage answer = gateway.chatWithTools(messages, tools.specifications());
            if (!answer.hasToolExecutionRequests()) {
                return new Reply(answer.text() == null ? "" : answer.text(), trace, "NATIVE");
            }
            if (round == MAX_TOOL_ROUNDS) {
                return new Reply(TOOL_ROUND_LIMIT_REPLY, trace, "NATIVE");
            }
            trace.put("rounds", round + 1);
            messages.add(answer);
            for (ToolExecutionRequest request : answer.toolExecutionRequests()) {
                seq++;
                JsonNode arguments = parseArguments(request.arguments());
                AssistantTools.ToolOutcome outcome = executeTool(userId, sessionId, request);
                recordCall(calls, seq, request.name(), arguments, outcome);
                messages.add(ToolExecutionResultMessage.from(request, outcome.modelResult()));
            }
        }
        return new Reply(TOOL_ROUND_LIMIT_REPLY, trace, "NATIVE");
    }

    // ---------- 提示词 JSON 指令协议（兼容不支持工具调用的模型/网关） ----------

    private Reply promptLoop(String userId, String sessionId, List<ChatMessage> history) {
        ObjectNode trace = emptyTrace();
        ArrayNode calls = (ArrayNode) trace.path("calls");
        String system = systemPrompt + "\n\n可用工具：\n" + toolCatalog() + PROMPT_PROTOCOL_INSTRUCTIONS;
        int seq = 0;
        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            String content = gateway.chat(system, renderPlain(history), false, 1800, 0.3, null);
            JsonNode call = parseToolCall(content);
            if (call == null) {
                return new Reply(content == null ? "" : content.trim(), trace, "PROMPT");
            }
            if (round == MAX_TOOL_ROUNDS) {
                return new Reply(TOOL_ROUND_LIMIT_REPLY, trace, "PROMPT");
            }
            trace.put("rounds", round + 1);
            seq++;
            String name = call.path("name").asText("");
            JsonNode arguments = call.path("arguments");
            if (arguments.isMissingNode() || !arguments.isObject()) {
                arguments = mapper.createObjectNode();
            }
            AssistantTools.ToolOutcome outcome;
            try {
                outcome = tools.execute(userId, sessionId, name, arguments);
            } catch (Exception e) {
                outcome = new AssistantTools.ToolOutcome(false, "工具执行失败：" + e.getMessage(),
                        "工具执行失败", null, null);
            }
            recordCall(calls, seq, name, arguments, outcome);
            history = new java.util.ArrayList<>(history);
            history.add(AiMessage.from(content));
            history.add(UserMessage.from("工具 " + name + " 返回结果：\n" + outcome.modelResult()));
        }
        return new Reply(TOOL_ROUND_LIMIT_REPLY, trace, "PROMPT");
    }

    // ---------- 无密钥规则式降级 ----------

    private boolean modelKeyMissing() {
        ModelConfig config = configService.modelConfig(ModelRole.chat);
        return config == null || config.apiKey() == null || config.apiKey().isBlank();
    }

    private Reply ruleReply(List<ChatMessage> history) {
        String lastUser = lastUserText(history);
        ObjectNode trace = emptyTrace();
        return new Reply(RuleNavigator.navigate(lastUser), trace, "NATIVE");
    }

    /** 规则式导航：页面关键词命中即给路径（误命中成本低）；未命中给固定降级文案。 */
    static final class RuleNavigator {

        private static final Map<String, String> PAGES = new java.util.LinkedHashMap<>();

        static {
            PAGES.put("管道", "/pipeline");
            PAGES.put("职位", "/positions");
            PAGES.put("简历", "/resumes");
            PAGES.put("面试准备", "/interview-prep");
            PAGES.put("offer", "/offers");
            PAGES.put("入职", "/onboarding");
            PAGES.put("刷题", "/practice");
            PAGES.put("错题", "/review");
            PAGES.put("知识库", "/knowledge");
            PAGES.put("模拟面试", "/live");
        }

        static String navigate(String content) {
            String normalized = content == null ? "" : content.trim().toLowerCase();
            for (Map.Entry<String, String> entry : PAGES.entrySet()) {
                if (normalized.contains(entry.getKey().toLowerCase())) {
                    return "已为你定位「" + entry.getKey() + "」页面：" + entry.getValue()
                            + "（请在网页端打开）。当前未配置模型密钥，其他操作暂不可用。";
                }
            }
            return "当前未配置模型密钥，AI 助手处于降级模式：仅支持\"打开 XX 页面\"类指令，"
                    + "例如\"打开刷题页面\"或\"查看我的管道\"。";
        }
    }

    // ---------- 内部工具 ----------

    private AssistantTools.ToolOutcome executeTool(String userId, String sessionId, ToolExecutionRequest request) {
        try {
            return tools.execute(userId, sessionId, request.name(), parseArguments(request.arguments()));
        } catch (Exception e) {
            return new AssistantTools.ToolOutcome(false, "工具执行失败：" + e.getMessage(),
                    "工具执行失败", null, null);
        }
    }

    private JsonNode parseToolCall(String content) {
        String json = JsonExtract.extract(content);
        if (json == null) {
            return null;
        }
        try {
            JsonNode call = mapper.readTree(json).path("tool_call");
            if (!call.isObject() || call.path("name").asText("").isBlank()) {
                return null;
            }
            return call;
        } catch (Exception e) {
            return null;
        }
    }

    private JsonNode parseArguments(String arguments) {
        try {
            JsonNode node = mapper.readTree(arguments == null || arguments.isBlank() ? "{}" : arguments);
            return node.isObject() ? node : mapper.createObjectNode();
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    private void recordCall(ArrayNode calls, int seq, String name, JsonNode arguments,
                            AssistantTools.ToolOutcome outcome) {
        ObjectNode call = calls.addObject();
        call.put("seq", seq);
        call.put("name", name);
        call.set("arguments", arguments == null ? mapper.createObjectNode() : arguments);
        call.put("ok", outcome.ok());
        call.put("summary", outcome.summary());
        call.put("durationMs", 0);
        if (outcome.pendingActionId() != null) {
            call.put("pendingActionId", outcome.pendingActionId());
            call.set("preview", outcome.preview());
        } else {
            call.putNull("pendingActionId");
            call.putNull("preview");
        }
    }

    private ObjectNode emptyTrace() {
        ObjectNode trace = mapper.createObjectNode();
        trace.put("rounds", 0);
        trace.putArray("calls");
        return trace;
    }

    private String toolCatalog() {
        StringBuilder catalog = new StringBuilder();
        tools.specifications().forEach(specification ->
                catalog.append("- ").append(specification.name()).append("：")
                        .append(specification.description()).append("\n"));
        return catalog.toString();
    }

    private String renderPlain(List<ChatMessage> history) {
        StringBuilder text = new StringBuilder();
        for (ChatMessage message : history) {
            if (message instanceof UserMessage userMessage) {
                text.append("用户：").append(userMessage.singleText()).append("\n\n");
            } else if (message instanceof AiMessage aiMessage && aiMessage.text() != null
                    && !aiMessage.text().isBlank()) {
                text.append("助手：").append(aiMessage.text()).append("\n\n");
            }
        }
        return text.length() > 40_000
                ? CareerAgentSupport.truncate(text.toString(), 40_000) : text.toString();
    }

    private String lastUserText(List<ChatMessage> history) {
        String last = "";
        for (ChatMessage message : history) {
            if (message instanceof UserMessage userMessage) {
                last = userMessage.singleText();
            }
        }
        return last;
    }

    private boolean toolUnsupported(AiGateway.AiUnavailableException e) {
        String message = String.valueOf(e.getMessage()).toLowerCase();
        return message.contains("tool") || message.contains("function")
                || message.contains("不支持") || message.contains("unknown");
    }

    private String loadSystemPrompt(RestClient.Builder restClientBuilder, String internalToken) {
        try (var stream = new ClassPathResource("skills/assistant-system.md").getInputStream()) {
            String prompt = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return prompt.isBlank() ? BUILTIN_SYSTEM_PROMPT : prompt;
        } catch (Exception e) {
            log.warn("assistant-system.md 加载失败，使用内置兜底提示词: {}", e.getMessage());
            return BUILTIN_SYSTEM_PROMPT;
        }
    }
}
```

> 注：`restClientBuilder/internalToken` 参数保留以对齐构造签名可测性（测试中传入即可）；`loadSystemPrompt` 亦可直接 `AssistantAgent.class.getResourceAsStream("/skills/assistant-system.md")`——实现按编译结果取其一。`recordCall` 返回值与 `lastModelResult` 的组合是为了让原生协议回填文本与溯源 summary 同源（模型拿到的是摘要而非原始大 JSON，上下文更省且与前端展示一致）。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantAgentTest`（cwd: `springcloud-v2`）
Expected: 6 用例全部通过。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): 智能体双协议工具循环（5 轮上限、PROMPT 降级与规则式应答）"
```

---

### Task 10: AssistantSessionService（会话编排与消息持久化）

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantSessionService.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantSessionServiceTest.java`

**Interfaces:**
- Consumes: Task 5 实体与 Repository、Task 9 `AssistantAgent.reply(...)`、`AiGateway.AiUnavailableException`、`ObjectMapper`、`BusinessException.notFound`。
- Produces（Task 11 消费；JSON 形状 = Produces 第 1 节合同）:
  - `SessionView create(String userId, String title)` / `List<SessionView> list(String userId)` / `List<MessageView> messages(String userId, String sessionId)` / `SendMessageView send(String userId, String sessionId, String requestId, String content)`——`record SessionView(String id, String title, Instant createdAt, Instant updatedAt)`、`record MessageView(String id, String role, String content, JsonNode toolCalls, Instant createdAt)`（role=user 时 toolCalls=null）、`record SendMessageView(SessionView session, MessageView userMessage, MessageView assistantMessage)`（assistantMessage 幂等重放中断场景可为 null）。
  - 幂等：同 `(sessionId, requestId)` 重放返回既有 user+assistant 对；发消息持行锁串行化；历史预算 24_000 字符（工具清单 + 系统提示词占位，较 prepare 的 48k 收紧一半）。
  - AI 失败兜底：`AiUnavailableException` → 助手消息落库「AI 服务暂时不可用，请稍后重试。」（HTTP 200，rounds=0）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantSessionServiceTest.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantMessage;
import com.aiinterview.v2.ai.assistant.entity.AssistantSession;
import com.aiinterview.v2.ai.assistant.repository.AssistantMessageRepository;
import com.aiinterview.v2.ai.assistant.repository.AssistantSessionRepository;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 会话编排：创建/归属校验/requestId 幂等/协议降级持久化/AI 失败兜底落库。 */
class AssistantSessionServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AssistantSessionRepository sessionRepository;
    private AssistantMessageRepository messageRepository;
    private AssistantAgent agent;
    private AssistantSessionService service;
    private AssistantSession session;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(AssistantSessionRepository.class);
        messageRepository = mock(AssistantMessageRepository.class);
        agent = mock(AssistantAgent.class);
        service = new AssistantSessionService(sessionRepository, messageRepository, agent, MAPPER);
        session = AssistantSession.create("s-1", "u-1");
        when(sessionRepository.findByIdForUpdate("s-1")).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(messageRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc("s-1")).thenReturn(List.of());
    }

    @Test
    void 创建会话归属当前用户() {
        when(sessionRepository.findById("s-9")).thenReturn(Optional.empty());
        AssistantSessionService.SessionView view = service.create("u-1", null);
        assertThat(view.title()).isEqualTo("新的对话");
        assertThatThrownBy(() -> service.messages("u-1", "s-9"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SESSION_NOT_FOUND"));
    }

    @Test
    void 发消息落库用户与助手消息并回填协议降级() throws Exception {
        when(agent.reply(eq("u-1"), eq("s-1"), anyList(), eq("NATIVE")))
                .thenReturn(new AssistantAgent.Reply("已为你查询申请进度",
                        MAPPER.readTree("{\"rounds\":1,\"calls\":[]}"), "PROMPT"));

        AssistantSessionService.SendMessageView view = service.send("u-1", "s-1", "req-1", "我的申请进展如何");

        assertThat(view.userMessage().role()).isEqualTo("user");
        assertThat(view.assistantMessage().toolCalls().path("rounds").asInt()).isEqualTo(1);
        assertThat(session.getToolProtocol()).isEqualTo("PROMPT");
        ArgumentCaptor<AssistantMessage> captor = ArgumentCaptor.forClass(AssistantMessage.class);
        verify(messageRepository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertThat(captor.getAllValues().get(0).getRequestId()).isEqualTo("req-1");
        assertThat(captor.getAllValues().get(1).getReplyToId())
                .isEqualTo(captor.getAllValues().get(0).getId());
    }

    @Test
    void 同requestId重放返回既有消息不调模型() {
        AssistantMessage existingUser = AssistantMessage.user("m-1", "s-1", "req-1", "第一条");
        AssistantMessage existingAssistant = AssistantMessage.assistant("m-2", "s-1", "m-1", "首次回答",
                "{\"rounds\":0,\"calls\":[]}");
        when(messageRepository.findBySessionIdAndRequestId("s-1", "req-1"))
                .thenReturn(Optional.of(existingUser));
        when(messageRepository.findByReplyToId("m-1")).thenReturn(Optional.of(existingAssistant));

        AssistantSessionService.SendMessageView view = service.send("u-1", "s-1", "req-1", "第一条");

        assertThat(view.userMessage().id()).isEqualTo("m-1");
        assertThat(view.assistantMessage().content()).isEqualTo("首次回答");
        verify(agent, org.mockito.Mockito.never()).reply(anyString(), anyString(), anyList(), anyString());
    }

    @Test
    void 模型不可用时兜底助手消息落库() {
        when(agent.reply(eq("u-1"), eq("s-1"), anyList(), eq("NATIVE")))
                .thenThrow(new AiGateway.AiUnavailableException("connection refused"));

        AssistantSessionService.SendMessageView view = service.send("u-1", "s-1", "req-2", "你好");

        assertThat(view.assistantMessage().content())
                .isEqualTo(AssistantSessionService.AI_DOWN_REPLY);
        assertThat(view.assistantMessage().toolCalls().path("rounds").asInt()).isZero();
    }

    @Test
    void 历史预算内构建对话上下文含本轮消息() throws Exception {
        AssistantMessage priorUser = AssistantMessage.user("m-1", "s-1", "req-0", "上一问");
        AssistantMessage priorAssistant = AssistantMessage.assistant("m-2", "s-1", "m-1", "上一答",
                "{\"rounds\":0,\"calls\":[]}");
        when(messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc("s-1"))
                .thenReturn(List.of(priorUser, priorAssistant));
        when(sessionRepository.findByIdForUpdate("s-1")).thenReturn(Optional.of(session));
        ArgumentCaptor<List<dev.langchain4j.data.message.ChatMessage>> historyCaptor =
                ArgumentCaptor.forClass(List.class);
        when(agent.reply(eq("u-1"), eq("s-1"), historyCaptor.capture(), eq("NATIVE")))
                .thenReturn(new AssistantAgent.Reply("好的", MAPPER.readTree("{\"rounds\":0,\"calls\":[]}"),
                        "NATIVE"));

        service.send("u-1", "s-1", "req-3", "本轮问题");

        List<dev.langchain4j.data.message.ChatMessage> history = historyCaptor.getValue();
        assertThat(history).hasSize(3);
        assertThat(history.get(0)).isInstanceOf(UserMessage.class);
        assertThat(((UserMessage) history.get(0)).singleText()).isEqualTo("本轮问题");
        assertThat(((UserMessage) history.get(1)).singleText()).isEqualTo("上一问");
        assertThat(history.get(2).toString()).contains("上一答");
    }
}
```

> 注：`Agent.reply` 的 history 约定与 prepare 包一致（本轮用户消息在列表首位，其后按时间倒序回填成对历史）；`UserMessage.singleText()` 为 LangChain4j 既有 API（prepare 测试同款用法）。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantSessionServiceTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 AssistantSessionService`。

- [ ] **Step 3: 实现 AssistantSessionService**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantSessionService.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantMessage;
import com.aiinterview.v2.ai.assistant.entity.AssistantSession;
import com.aiinterview.v2.ai.assistant.repository.AssistantMessageRepository;
import com.aiinterview.v2.ai.assistant.repository.AssistantSessionRepository;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 智能体会话编排：创建/列表/历史/发消息（requestId 幂等 + 行锁串行化 + 历史预算），
 * 消息全部持久化到 ai.assistant_* 表（区别于 prepare 包的 JdbcTemplate 内存态模式）。
 */
@Service
public class AssistantSessionService {

    private static final Logger log = LoggerFactory.getLogger(AssistantSessionService.class);
    /** 历史字符预算：工具清单 + 系统提示词占位，较 prepare 的 48k 收紧一半。 */
    static final int HISTORY_CHARACTER_BUDGET = 24_000;
    static final String AI_DOWN_REPLY = AssistantAgent.AI_DOWN_REPLY;

    private final AssistantSessionRepository sessionRepository;
    private final AssistantMessageRepository messageRepository;
    private final AssistantAgent agent;
    private final ObjectMapper mapper;

    public AssistantSessionService(AssistantSessionRepository sessionRepository,
                                   AssistantMessageRepository messageRepository,
                                   AssistantAgent agent, ObjectMapper mapper) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.agent = agent;
        this.mapper = mapper;
    }

    public record SessionView(String id, String title, Instant createdAt, Instant updatedAt) {
    }

    public record MessageView(String id, String role, String content, JsonNode toolCalls, Instant createdAt) {
    }

    public record SendMessageView(SessionView session, MessageView userMessage, MessageView assistantMessage) {
    }

    @Transactional
    public SessionView create(String userId, String title) {
        AssistantSession session = AssistantSession.create(UUID.randomUUID().toString(), userId);
        if (title != null && !title.isBlank()) {
            String trimmed = title.trim();
            session.autoTitle(trimmed.length() <= 160 ? trimmed : trimmed.substring(0, 160));
            if (AssistantSession.DEFAULT_TITLE.equals(session.getTitle())) {
                session.autoTitle(trimmed);
            }
        }
        return SessionView.of(sessionRepository.save(session));
    }

    @Transactional(readOnly = true)
    public List<SessionView> list(String userId) {
        return sessionRepository.findByUserIdOrderByUpdatedAtDesc(userId).stream()
                .map(SessionView::of)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<MessageView> messages(String userId, String sessionId) {
        requireSession(userId, sessionId);
        return messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc(sessionId).stream()
                .map(this::toView)
                .toList();
    }

    @Transactional
    public SendMessageView send(String userId, String sessionId, String requestId, String content) {
        AssistantSession session = sessionRepository.findByIdForUpdate(sessionId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .orElseThrow(() -> BusinessException.notFound("SESSION_NOT_FOUND", "会话不存在"));
        Optional<AssistantMessage> existingUser = messageRepository.findBySessionIdAndRequestId(sessionId, requestId);
        if (existingUser.isPresent()) {
            MessageView userView = toView(existingUser.get());
            MessageView assistantView = messageRepository.findByReplyToId(existingUser.get().getId())
                    .map(this::toView)
                    .orElse(null);
            return new SendMessageView(SessionView.of(session), userView, assistantView);
        }

        List<ChatMessage> history = buildHistory(
                messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc(sessionId), content);
        AssistantAgent.Reply reply;
        try {
            reply = agent.reply(userId, sessionId, history, session.getToolProtocol());
        } catch (AiGateway.AiUnavailableException e) {
            log.warn("智能体模型调用失败，兜底降级 sessionId={}: {}", sessionId, e.getMessage());
            try {
                reply = new AssistantAgent.Reply(AI_DOWN_REPLY, mapper.readTree("{\"rounds\":0,\"calls\":[]}"),
                        session.getToolProtocol());
            } catch (Exception parseError) {
                reply = new AssistantAgent.Reply(AI_DOWN_REPLY, emptyTrace(), session.getToolProtocol());
            }
        }

        AssistantMessage userMessage = AssistantMessage.user(UUID.randomUUID().toString(),
                sessionId, requestId, content);
        AssistantMessage assistantMessage = AssistantMessage.assistant(UUID.randomUUID().toString(),
                sessionId, userMessage.getId(), reply.content(), reply.toolCalls().toString());
        messageRepository.save(userMessage);
        messageRepository.save(assistantMessage);
        if (!"PROMPT".equals(reply.toolProtocol()) || !"PROMPT".equals(session.getToolProtocol())) {
            session.applyToolProtocol(reply.toolProtocol());
        }
        session.autoTitle(content);
        session.touch();
        sessionRepository.save(session);
        return new SendMessageView(SessionView.of(session), toView(userMessage), toView(assistantMessage));
    }

    // ---------- 内部工具 ----------

    private AssistantSession requireSession(String userId, String sessionId) {
        AssistantSession session = sessionRepository.findById(sessionId).orElse(null);
        if (session == null || !session.getUserId().equals(userId)) {
            throw BusinessException.notFound("SESSION_NOT_FOUND", "会话不存在");
        }
        return session;
    }

    /** 对齐 prepare 包 buildHistory：本轮消息置首，成对回填历史并遵守字符预算（仅文本，不含 toolCalls）。 */
    private List<ChatMessage> buildHistory(List<AssistantMessage> prior, String current) {
        List<ChatMessage> history = new ArrayList<>();
        history.add(UserMessage.from(current));
        int characters = current.length();
        for (int i = prior.size() - 1; i >= 0; ) {
            AssistantMessage assistant = prior.get(i--);
            AssistantMessage user = i >= 0 ? prior.get(i--) : null;
            if (!assistant.isAssistant() || user == null || user.isAssistant()) {
                continue;
            }
            int size = user.getContent().length() + assistant.getContent().length();
            if (characters + size > HISTORY_CHARACTER_BUDGET) {
                break;
            }
            history.add(0, AiMessage.from(assistant.getContent()));
            history.add(0, UserMessage.from(user.getContent()));
            characters += size;
        }
        return history;
    }

    private MessageView toView(AssistantMessage message) {
        JsonNode toolCalls = null;
        if (message.isAssistant()) {
            try {
                toolCalls = mapper.readTree(message.getToolCallsJson());
            } catch (Exception e) {
                toolCalls = emptyTrace();
            }
        }
        return new MessageView(message.getId(), message.getRole(), message.getContent(),
                toolCalls, message.getCreatedAt());
    }

    private JsonNode emptyTrace() {
        try {
            return mapper.readTree("{\"rounds\":0,\"calls\":[]}");
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    record SessionViewOf() {
    }
}
```

> 注：`SessionView.of(...)` 是 record 的静态工厂——在 `SessionView` record 体内补充 `static SessionView of(AssistantSession session) { return new SessionView(session.getId(), session.getTitle(), session.getCreatedAt(), session.getUpdatedAt()); }`；文件尾部的占位 `record SessionViewOf()` 删除。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantSessionServiceTest`（cwd: `springcloud-v2`）
Expected: 5 用例全部通过。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): 智能体会话编排服务（requestId 幂等、协议降级持久化与 AI 失败兜底）"
```

---

### Task 11: AssistantController（对外网关接口 + HTTP 契约测试）

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantController.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantControllerHttpTest.java`

**Interfaces:**
- Consumes: Task 6 `AssistantActionService.confirm`、Task 10 `AssistantSessionService`、`UserContext.requireUserId()`、`GlobalExceptionHandler`。
- Produces（对外合同，Produces 第 1 节）:
  - `POST /api/v2/ai/assistant/sessions`（body 可选 `{"title"?}`）→ `ApiResponse<SessionView>`
  - `GET /api/v2/ai/assistant/sessions` → `ApiResponse<List<SessionView>>`
  - `GET /api/v2/ai/assistant/sessions/{sessionId}/messages` → `ApiResponse<List<MessageView>>`
  - `POST /api/v2/ai/assistant/sessions/{sessionId}/messages`（body `{"requestId","content"}`）→ `ApiResponse<SendMessageView>`
  - `POST /api/v2/ai/assistant/sessions/{sessionId}/actions/{actionId}/confirm` → `ApiResponse<ActionConfirmView>`（`record ActionConfirmView(String actionId, String status, String toolName, JsonNode result, ApiError error)`——`AssistantActionService.ConfirmResult` 的 HTTP 投影）

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/assistant/AssistantControllerHttpTest.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 对外 HTTP 契约：ApiResponse 信封、鉴权、404/409 错误码与确认动作投影。 */
class AssistantControllerHttpTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AssistantSessionService sessions;
    private AssistantActionService actions;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        sessions = mock(AssistantSessionService.class);
        actions = mock(AssistantActionService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AssistantController(sessions, actions))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 创建与会话列表返回ApiResponse信封() throws Exception {
        when(sessions.create("u-1", null)).thenReturn(
                new AssistantSessionService.SessionView("s-1", "新的对话", null, null));
        when(sessions.list("u-1")).thenReturn(List.of(
                new AssistantSessionService.SessionView("s-1", "新的对话", null, null)));

        mvc.perform(post("/api/v2/ai/assistant/sessions").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("s-1"))
                .andExpect(jsonPath("$.data.title").value("新的对话"));

        mvc.perform(get("/api/v2/ai/assistant/sessions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("s-1"));
    }

    @Test
    void 发消息请求校验与响应形状() throws Exception {
        AssistantSessionService.SessionView sessionView =
                new AssistantSessionService.SessionView("s-1", "我的申请进展如何", null, null);
        AssistantSessionService.MessageView userView =
                new AssistantSessionService.MessageView("m-1", "user", "我的申请进展如何", null, null);
        AssistantSessionService.MessageView assistantView;
        JsonNode toolCalls = MAPPER.readTree("{\"rounds\":1,\"calls\":[]}");
        assistantView = new AssistantSessionService.MessageView("m-2", "assistant", "当前 INTERVIEWING",
                toolCalls, null);
        when(sessions.send("u-1", "s-1", "req-1", "我的申请进展如何")).thenReturn(
                new AssistantSessionService.SendMessageView(sessionView, userView, assistantView));

        mvc.perform(post("/api/v2/ai/assistant/sessions/s-1/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"req-1\",\"content\":\"我的申请进展如何\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.session.id").value("s-1"))
                .andExpect(jsonPath("$.data.userMessage.toolCalls").doesNotExist())
                .andExpect(jsonPath("$.data.assistantMessage.toolCalls.rounds").value(1));

        mvc.perform(post("/api/v2/ai/assistant/sessions/s-1/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"缺少requestId\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 他人会话返回404错误码信封() throws Exception {
        when(sessions.messages("u-1", "s-other"))
                .thenThrow(BusinessException.notFound("SESSION_NOT_FOUND", "会话不存在"));

        mvc.perform(get("/api/v2/ai/assistant/sessions/s-other/messages"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("SESSION_NOT_FOUND"));
    }

    @Test
    void 确认端点投影ConfirmResult且重复确认返回409() throws Exception {
        JsonNode result = MAPPER.readTree("{\"ok\":true,\"interviewId\":\"i-1\"}");
        when(actions.confirm("u-1", "s-1", "pa-1")).thenReturn(
                new AssistantActionService.ConfirmResult("pa-1", "EXECUTED", "create_mock_interview",
                        result, null));

        mvc.perform(post("/api/v2/ai/assistant/sessions/s-1/actions/pa-1/confirm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("EXECUTED"))
                .andExpect(jsonPath("$.data.toolName").value("create_mock_interview"))
                .andExpect(jsonPath("$.data.result.interviewId").value("i-1"))
                .andExpect(jsonPath("$.data.error").doesNotExist());

        when(actions.confirm("u-1", "s-1", "pa-2"))
                .thenThrow(BusinessException.conflict("ACTION_NOT_PENDING", "该动作已处理，不能重复确认"));
        mvc.perform(post("/api/v2/ai/assistant/sessions/s-1/actions/pa-2/confirm"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ACTION_NOT_PENDING"));
    }
}
```

> 注：standalone MockMvc 不加载 IdentityFilter（网关侧已验签，此处直接注入 UserContext ThreadLocal）；`toolCalls` 为 null 时 `doesNotExist` 与 Jackson 输出策略有关——若序列化包含 `"toolCalls": null`，将该断言改为 `jsonPath("$.data.userMessage.toolCalls").value(org.hamcrest.Matchers.nullValue())`。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service test -Dtest=AssistantControllerHttpTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 AssistantController`。

- [ ] **Step 3: 实现 AssistantController**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/assistant/AssistantController.java`：

```java
package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.AssistantActionService.ConfirmResult;
import com.aiinterview.v2.ai.assistant.AssistantSessionService.MessageView;
import com.aiinterview.v2.ai.assistant.AssistantSessionService.SendMessageView;
import com.aiinterview.v2.ai.assistant.AssistantSessionService.SessionView;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 全局智能体对外网关接口（/api/v2/ai/** 路由已存在，UserContext 鉴权）。
 * 合同见计划④ Produces 第 1/4 节；requestId 幂等与确认动作状态机在 Service 层。
 */
@RestController
@RequestMapping("/api/v2/ai/assistant/sessions")
public class AssistantController {

    private final AssistantSessionService sessions;
    private final AssistantActionService actions;

    public AssistantController(AssistantSessionService sessions, AssistantActionService actions) {
        this.sessions = sessions;
        this.actions = actions;
    }

    public record CreateRequest(String title) {
    }

    public record SendRequest(@NotBlank @Size(max = 36) String requestId,
                              @NotBlank @Size(max = 12000) String content) {
    }

    public record ActionConfirmView(String actionId, String status, String toolName,
                                    JsonNode result, ApiError error) {

        static ActionConfirmView of(ConfirmResult result) {
            return new ActionConfirmView(result.actionId(), result.status(), result.toolName(),
                    result.result(), result.error());
        }
    }

    @PostMapping
    public ApiResponse<SessionView> create(@RequestBody(required = false) CreateRequest request) {
        return ApiResponse.ok(sessions.create(UserContext.requireUserId(),
                request == null ? null : request.title()));
    }

    @GetMapping
    public ApiResponse<List<SessionView>> list() {
        return ApiResponse.ok(sessions.list(UserContext.requireUserId()));
    }

    @GetMapping("/{sessionId}/messages")
    public ApiResponse<List<MessageView>> messages(@PathVariable String sessionId) {
        return ApiResponse.ok(sessions.messages(UserContext.requireUserId(), sessionId));
    }

    @PostMapping("/{sessionId}/messages")
    public ApiResponse<SendMessageView> send(@PathVariable String sessionId,
                                             @Valid @RequestBody SendRequest request) {
        return ApiResponse.ok(sessions.send(UserContext.requireUserId(), sessionId,
                request.requestId(), request.content()));
    }

    @PostMapping("/{sessionId}/actions/{actionId}/confirm")
    public ApiResponse<ActionConfirmView> confirm(@PathVariable String sessionId,
                                                  @PathVariable String actionId) {
        return ApiResponse.ok(ActionConfirmView.of(
                actions.confirm(UserContext.requireUserId(), sessionId, actionId)));
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service test`（cwd: `springcloud-v2`）
Expected: ai-service 全部测试通过（含既有 prepare/config 用例与本计划 5 个 Task 的用例）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): 智能体对外网关接口（会话/消息/确认动作）"
```

---

### Task 12: 全量回归与降级冒烟

**Files:**
- 无新增文件（回归 + 冒烟验证）

**Interfaces:**
- Consumes: 全部前序 Task 的产物。
- Produces: 全仓回归结论（无代码产出，仅验证与可能的修复提交）。

- [ ] **Step 1: 全仓回归**

Run: `npm run java:test`（cwd: `springcloud-v2`）
Expected: 全部模块测试通过。重点回归：
- ai-service（prepare/config/assistant 全部用例）
- career-service（计划①用例 + application-summaries 新用例）
- question-service（计划③用例 + 内部推荐/生题新用例）
- interview-service（计划①用例 + mock-create/start 复用新用例，向后兼容用例必须通过）
- common-feign（契约用例）

- [ ] **Step 2: 降级冒烟（无 AI_API_KEY 行为确认）**

在本地不设置 `AI_API_KEY`（或清空配置组的 chat api key）启动 ai-service 后执行（也可仅运行 `mvn -q -f services/pom.xml -pl ai-service test -Dtest='AssistantAgentTest,AssistantSessionServiceTest'` 作为等价验证）：

```
POST /api/v2/ai/assistant/sessions                       → 200 {"success":true,"data":{"id":"…","title":"新的对话"}}
POST /api/v2/ai/assistant/sessions/{id}/messages
  body {"requestId":"smoke-1","content":"打开刷题页面"}
  → 200 助手消息 content 含 "/practice" 与 "未配置模型密钥"，toolCalls.rounds=0
POST /api/v2/ai/assistant/sessions/{id}/messages
  body {"requestId":"smoke-2","content":"帮我生成一套题"}
  → 200 助手消息 content 含 "降级模式"
POST /api/v2/ai/assistant/sessions/{id}/messages
  body {"requestId":"smoke-1","content":"打开刷题页面"}
  → 200 返回 smoke-1 首次的 user+assistant 消息（幂等重放）
```

- [ ] **Step 3: 修复回归问题（如有）并提交**

若回归发现需修复项，修复后重跑 Step 1 全绿，然后：

```powershell
git add -A; git commit -m "fix(ai): 全局智能体回归问题修复"
```

无修复项则跳过本 Step。

---

## 回执：对计划⑤（Web 前端）与后续计划的接口约定确认

1. **对外 API**：计划⑤智能体悬浮入口只消费本计划 Produces 第 1 节的 5 个端点（信封 `ApiResponse`，字段 camelCase）；确认卡片渲染用 `MessageView.toolCalls.calls[]` 中 `pendingActionId != null` 的条目（`preview` 即卡片内容），确认调用 `POST .../actions/{actionId}/confirm`，按 `status=EXECUTED/FAILED` 渲染结果或失败原因。
2. **"AI 做了什么"展示**：`MessageView.toolCalls`（Produces 第 3 节）逐条渲染 `name/summary/ok`；`rounds=0` 时隐藏该区块。
3. **接入已创建的模拟面试**：确认成功响应 `result.interviewId` → 实时面试页 ws `start` 携带 `interview_id` 复用接入（Task 4）；计划⑤无需新增 interview-service 端点。
4. **无路由改动**：`/api/v2/ai/assistant/**` 由既有 `Path=/api/v2/ai/**` 网关路由覆盖（Produces 第 5 节），计划⑤无需等待部署变更。
5. **Flutter（计划⑥）**：仅会话创建/发消息/确认三个端点的精简接入；`toolCalls` 渲染可先折叠为摘要行。
6. **后续扩工具**：新增工具 = `AssistantTools.specifications()` 追加 ToolSpecification + `dispatch` 追加分支（只读/生成类）；高危工具必须走 `AssistantActionService.createPending/confirm` 模式并扩展 `previewJson` 合同。

