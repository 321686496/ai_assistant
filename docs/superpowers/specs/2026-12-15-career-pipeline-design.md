# AI 面试助手：全流程求职管道 + 刷题系统 + 全局 AI 智能体 设计文档

日期：2026-12-15
状态：已与用户逐节确认，待评审
基线：`springcloud-v2/` monorepo（Java 21 + Spring Boot 3.5 微服务，Nacos 注册，Next.js Web，Flutter Mobile）

## 1. 背景与目标

现有系统覆盖"准备（AI 聊天会话 + 知识库 RAG）→ 模拟面试（WebSocket 实时问答）→ 报告（评估报告）"，以及配额、支付、后台管理。

本次新增目标（全量同步推进，不分阶段优先级）：

1. **求职管道**：公司/职位/JD/简历/申请/轮次/Offer/入职计划，覆盖"准备 → 真实面试 → Offer → 入职"全生命周期。
2. **刷题系统**：后台题库 + 前台刷题 + AI 生题 + 作答批改 + 溯源复盘；模拟面试同样纳入溯源与复盘体系。
3. **全局 AI 智能体**：对话式入口，回答全流程与系统使用问题，可调用内部工具直接为用户生成题组、创建模拟面试、生成前情提要等。

### 已确认的范围决策

| 决策点 | 结论 |
|---|---|
| 真实面试环节定位 | 记录 + 复盘为主，加日程与进度跟踪；**不做**实时隐形辅助 |
| 简历/JD 角色 | AI 深度解析，作为全流程数据底座 |
| Offer/入职深度 | 多 Offer 对比 + 入职计划（30/60/90 天草案）；**不做**入职后长周期跟踪 |
| 实施节奏 | 全量同步推进 |
| 架构方案 | 方案 A：新增 `career-service` 作为求职管道中枢；AI 能力统一收口 `ai-service` |
| 本次追加 | 管道保留，新增 `question-service`（刷题）与全局 AI 智能体，重心放在准备体验 |

## 2. 总体架构

```
新增服务：career-service（求职管道中枢）、question-service（题库与刷题）
AI 收口：ai-service 新增 career / question / assistant 三组 Agent，统一走 AiGateway
跨服务：内部调用走 Feign（common-feign），用户身份经 UserContext 透传
前端：Web 新增 9 个页面（管道/职位/简历/轮次准备/Offer/入职/刷题/复盘/题库管理）+ 智能体悬浮入口；Flutter 新增 5 个精简页
基础设施：复用 PostgreSQL/Redis/MinIO/RabbitMQ/Nacos，无新增组件
```

## 3. career-service 领域模型

API 前缀 `/api/v2/career`，全部实体 user-scoped（`UserContext.requireUserId()` + common-web 鉴权）。

| 实体 | 关键字段 | 说明 |
|---|---|---|
| Company | `id, userId, name, industry, size, website, notes` | 用户自维护公司字典，不做企业数据集成 |
| Position | `id, userId, companyId?, title, jdText, analysisJson, sourceUrl?, status(OPEN/CLOSED)` | `analysisJson`：AI 解析（职责/要求/技术栈/考察点/薪资线索 + 与简历匹配度、差距清单）；职位可独立存在 |
| Resume | `id, userId, version, filename, fileType, filePath(MinIO), rawText, profileJson, status(PROCESSING/READY/FAILED)` | 多版本；上传后异步解析，状态机对齐 knowledge-service |
| Application | `id, userId, companyId, positionId, resumeId, status, expectedSalary?, notes, appliedAt` | 管道核心 |
| InterviewRound | `id, applicationId, roundType(WRITTEN/TECH1/TECH2/CROSS/HR/FINAL…可扩展), scheduledAt, locationOrLink, status(PLANNED/COMPLETED/CANCELLED), briefingJson, notes` | 日程提醒；完成后可关联真实面试记录 |
| Offer | `id, applicationId, baseSalary, bonus, equity, benefits, location, receivedAt, deadlineAt, status(RECEIVED/ACCEPTED/DECLINED/EXPIRED), analysisJson` | — |
| OnboardingPlan | `id, applicationId(一对一), checklistJson, goalsJson(30/60/90 天), generatedAt` | — |

### 状态机

```
Application: WISHLIST → APPLIED → INTERVIEWING → OFFER → ACCEPTED
             REJECTED / CLOSED（任意状态可进入）
InterviewRound: PLANNED → COMPLETED / CANCELLED
Offer: RECEIVED → ACCEPTED / DECLINED / EXPIRED
```

### 跨服务关联（唯一的数据结构改动）

- `Interview`（interview-service）新增可选字段 `applicationId`、`roundId`；模拟面试与真实面试记录均可挂到某申请的某轮次；不填则维持现有独立面试行为，完全向后兼容。
- `Report` 不动，仍按 `interviewId` 归属；复盘经 Interview 反查所属申请。

## 4. AI 能力设计（ai-service）

全部位于 `com.aiinterview.v2.ai.career` 与 `...question`、`...assistant` 包，统一走 `AiGateway`（复用 AI 配置组管理、占位降级），提示词模板放 `resources/skills/`。

| Agent | 触发 | 输入 | 输出 |
|---|---|---|---|
| ResumeParseAgent | Resume 上传后异步 | 简历文本（复用 knowledge-service 文本抽取内部接口） | `profileJson`（教育/经历/项目/技能/亮点/风险点） |
| JdAnalysisAgent | 创建/编辑 Position | JD 原文 + 可选简历 profile | `analysisJson`（含匹配度评分、差距清单） |
| RoundBriefingAgent | 轮次上点击"生成提纲" | JD 分析 + 简历 profile + 前几轮复盘摘要 + 公司信息 | `briefingJson`（公司速览/高频问题预测/自我介绍要点/弱化点/反问建议） |
| OfferCompareAgent | 用户选择 2~N 个 Offer | Offer 结构化数据 + 用户偏好 | `analysisJson`（量化对比、维度评分、风险提示、建议倾向） |
| OnboardingPlanAgent | Offer 状态改 ACCEPTED | Offer 数据 + 入职职位 JD 分析 | `checklistJson`（入职清单）+ `goalsJson`（30/60/90 天草案） |
| AiQuestionGenAgent | 刷题页发起 / 智能体工具调用 | JD 分析 + 简历 profile + 数量/类型 | 题组（写入 PracticeSession） |
| AnswerFeedbackAgent | 刷题提交作答 | 题目 + 用户答案 + 参考答案 | `aiFeedbackJson`（评分/对照/改进建议） |
| AssistantAgent | 全局智能体消息 | 用户消息 + 会话历史 + 工具清单 | 回答或工具调用（见第 6 节） |

**既有能力衔接**：

- 模拟面试出题增强：`InterviewWebSocketHandler` 出题时若面试关联 application，则注入 JD 分析 + 简历 profile；无关联时维持现有逻辑。
- 报告增强：有关联时 `reportJson` 增加可选"对 JD 要求点命中情况"段落。

**统一策略**：AI 产出为"JSON 字段 + 人工可编辑"，用户可覆盖修改，修改后不触发重解析。

## 5. question-service：题库与刷题

API 前缀 `/api/v2/questions`。

### 实体

| 实体 | 关键字段 | 说明 |
|---|---|---|
| Question | `id, title, content, type(CONCEPT/CODING/SYSTEM_DESIGN/PROJECT/BEHAVIOR), category(岗位方向), difficulty, tags[], referenceAnswer(Markdown), source(MANUAL/AI_ADOPTED), status(DRAFT/PUBLISHED/DISABLED)` | 后台维护，admin 页面 CRUD |
| PracticeSession | `id, userId, source(BANK_RECOMMEND/AI_GENERATED/MANUAL), contextJson(溯源：positionId?/resumeId?/生题参数), questionIds, status(ONGOING/FINISHED)` | 一次刷题 |
| PracticeRecord | `id, sessionId, questionId?(题库题), generatedQuestionJson?(AI 题不入库时存原始题), userAnswer, selfRating(MASTERED/FUZZY/FAILED), aiFeedbackJson, answeredAt` | 单题作答记录 |

**溯源设计**：AI 生成的题默认不进题库，仅存于 PracticeRecord 的 `generatedQuestionJson`，保证"这题因何 JD/简历而生成"可回溯；用户可"采纳入库"（→ `source=AI_ADOPTED`）。

### 推荐与生题

- 题库推荐：按当前申请职位的 category/tags + 简历技能标签匹配排序；无申请时全局热门兜底。
- AI 生题：`AiQuestionGenAgent` 产出的题组直接创建 PracticeSession（source=AI_GENERATED）。

### 刷题闭环与复盘

```
选题（推荐/AI 生题） → 逐题作答 → AI 批改 → 自评标注 → 结束
复盘：错题本（FUZZY/FAILED 聚合、可重练）、各 category 正确率、
     按 source 溯源（JD/简历/推荐来源）、AI 薄弱点建议
```

### 模拟面试溯源对齐

- Interview 关联 application 后，出题上下文（JD/简历摘要）存入 Interview metadata；报告页展示"本次题目来源"。

### API 概览

```
GET  /questions/recommend          GET/POST /questions（管理侧）
GET  /practice-sessions            POST /practice-sessions
POST /practice-sessions/{id}/answers
POST /practice-sessions/{id}/records/{rid}/self-rating
POST /practice-records/{id}/adopt
GET  /practice/review              （错题本 + 统计）
POST /questions/ai-generate
```

## 6. 全局 AI 智能体（ai-service `assistant` 包）

- `AssistantController`（`/api/v2/ai/assistant/sessions`）：会话创建、发消息、拉历史；**持久化到数据库**（区别于 PreparationSessions 的内存态）。
- `AiGateway` 扩展 tool calling（工具清单注入 + 解析 tool_call）；无 key 时降级为规则式应答（仅"打开 XX 页面"类指令提示）。

### 工具清单（以用户身份执行）

| 工具 | 能力 | 底层调用 |
|---|---|---|
| `search_knowledge` | 查用户知识库/系统帮助 | knowledge-service `/search` |
| `get_position` | 查职位 JD 与解析结果 | career-service 内部接口 |
| `get_resume_profile` | 查简历结构化档案 | career-service 内部接口 |
| `get_application_status` | 查申请/轮次进度 | career-service 内部接口 |
| `generate_question_set` | 生成题组并开刷题会话 | AiQuestionGenAgent + question-service |
| `recommend_questions` | 按岗位推荐题库题 | question-service `/recommend` |
| `create_mock_interview` | 创建关联申请的模拟面试 | interview-service |
| `generate_briefing` | 为轮次生成前情提要 | RoundBriefingAgent |

**权限边界**：工具以当前用户身份透传 `UserContext`，只能访问自己的数据；只提供查询/生成类工具，**不提供删除、支付类工具**。

**高危动作确认**：涉及配额扣减的动作（如 `create_mock_interview`）先返回预览卡片，用户确认后执行。

**溯源**：每条助手消息存 `toolCallsJson`（工具名、参数、结果摘要），前端可展开"AI 做了什么"。

## 7. REST API 与各服务改动清单

### career-service API（`/api/v2/career`）

```
GET/POST        /companies          DELETE /companies/{id}
GET/POST        /positions          GET/PATCH/DELETE /positions/{id}
                POST /positions/{id}/analyze
GET/POST        /resumes            GET/DELETE /resumes/{id}
                GET  /resumes/{id}/file
GET/POST/PATCH  /applications       GET/DELETE /applications/{id}
                POST /applications/{id}/rounds
GET/PATCH/DELETE /applications/{id}/rounds/{roundId}
                POST /rounds/{roundId}/briefing
                POST /applications/{id}/offers
GET/PATCH       /offers/{id}
                POST /offers/compare
                POST /offers/{id}/accept
GET/PATCH       /onboarding-plans/{applicationId}
```

配额策略：简历解析、Offer 对比、入职计划生成、AI 生题等 AI 动作复用 user-service 幂等扣减，先按"每次 AI 动作扣 1 次"处理。

### 改动清单

| 服务 | 改动 |
|---|---|
| career-service（新建） | 全部实体/Repository/Controller/状态机校验；异步简历解析（`@Async` + 状态机，与 knowledge-service 同构）；MinIO 文件存储 |
| question-service（新建） | 题库/刷题实体与 API、推荐逻辑 |
| ai-service | `career` 5 个 Agent + `AiQuestionGenAgent` + `AnswerFeedbackAgent` + `assistant` 包；AiGateway 支持 tool calling |
| interview-service | Interview 加可选 `applicationId`/`roundId`；创建接口接受参数；出题上下文注入；按 applicationId 查询面试的内部接口 |
| knowledge-service | 暴露文本抽取内部接口（简历解析复用） |
| user-service | 注册新配额项（简历解析/Offer 对比/入职计划/AI 生题等 quota key） |
| report-service | 报告生成时若有 application 关联则取 JD 上下文；`reportJson` 增加可选命中分析段 |
| api-gateway | 路由表增加 `/api/v2/career/**`、`/api/v2/questions/**` |
| admin-service | 管理端：题库 CRUD/发布、管道只读统计（申请状态分布、AI 动作调用量） |
| deploy | compose 增加 career-service、question-service 定义；无新基础设施组件 |
| common | `ApiPaths` 增加 CAREER/QUESTIONS 前缀；Feign 增加内部接口客户端 |

### 前端

- Web：`pipeline`（看板）、`positions`、`resumes`、`interview-prep`（轮次日程 + 提纲）、`offers`（对比）、`onboarding`、`practice`（刷题）、`review`（错题本/统计）、题库管理页、智能体悬浮入口（全局）
- Web 现有 `prepare` 增加绑定申请入口；`live` 页开始面试时可选关联轮次
- Flutter：管道列表、轮次日程、Offer 列表、刷题页、问 AI 页（精简；完整编辑在 Web）

## 8. 核心数据流（一次完整求职）

```
1. 建公司/职位 → 贴 JD → JdAnalysisAgent 解析 → analysisJson + 匹配度
2. 上传简历 → 异步 ResumeParseAgent → profileJson
3. 创建申请（公司+职位+简历）→ WISHLIST → APPLIED
4. 轮次前：建轮次（PLANNED）→ 生成前情提要；可刷题/模拟面试针对性练习
   （模拟面试关联 applicationId → 出题注入 JD 考察点 + 简历风险点 → 报告含命中分析）
5. 真实面试后：轮次 COMPLETED，可选上传录音/笔记挂到轮次
6. 申请 → OFFER，录入多 Offer → OfferCompareAgent 对比
7. 接受 Offer → ACCEPTED → 生成 OnboardingPlan
8. 全程可在管道看板回溯：申请 → 轮次 → 模拟面试 → 报告 → Offer
```

跨服务调用全部走 Feign 内部接口（`common-feign`）。

## 9. 错误处理

- AI 失败：所有 `analysisJson`/`briefingJson` 类字段允许为空，页面显示"生成失败可重试"；状态机不因 AI 失败卡住（FAILED → 可重触发）。
- 降级模式：无 `AI_API_KEY` 时各 Agent 返回固定占位 JSON；智能体降级为规则式应答。
- 状态机非法流转：返回 409 并带当前状态说明。
- 删除级联：删 Company 前校验无关联申请；删申请级联软删其轮次/Offer（Interview 记录保留，仅解除关联）。
- 幂等：AI 生成类 POST 带 `requestId` 幂等（对齐 PreparationSessions 模式）。

## 10. 测试策略

- 单元测试：状态机流转（Application/Round/Offer 合法与非法路径）、Agent JSON 提取（复用 `JsonExtract`）、配额扣减与退款。
- 服务测试：career-service / question-service Controller 层 CRUD + 越权访问（访问他人资源返回 404）；`npm run java:test` 全量回归。
- 兼容性：interview-service 无关联字段时行为不变的回归用例必须覆盖。
- 前端：`npm run build` 通过；Flutter `npm run mobile:analyze` 通过。

## 11. 当前限制

- 支付仍为 dummy 占位通道，智能体不提供支付类工具。
- 无 `AI_API_KEY` 时全部 AI 功能为占位降级实现。
- 题库初始内容需后台人工录入；冷启动推荐依赖题库积累，前期以 AI 生题为主。
- 用户偏好（Offer 对比用）首版为简单表单输入，不做画像持久化。
