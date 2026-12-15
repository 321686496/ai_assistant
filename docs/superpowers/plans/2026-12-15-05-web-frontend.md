# 计划⑤：Web 前端——求职管道 + 刷题系统 + 全局智能体 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在现有 Next.js 14 App Router 前端（`springcloud-v2/web`）上新增 9 个页面（求职管道看板、职位、简历、面试准备、Offer 对比、入职计划、刷题、错题复盘、题库管理）与全局智能体悬浮入口，并对 `prepare`/`live`/`report` 三处现有页面做小改；全部复用现有 API 封装（`lib/api.ts`）、鉴权（`lib/auth.tsx`）、布局（`Shell`）与全局样式（`globals.css`），不引入任何新依赖。

**Architecture:** 页面全部为 `"use client"` 组件，默认导出包 `<Shell>`；数据获取直接用 `lib/api.ts` 的 `get/post/patch/del/authFetch`（自动携带 Bearer Token、解 `ApiResponse.data` 包、401 跳登录、FormData 原生支持）；错误经 `showToast` 提示。共享类型/宽容归一化/状态机映射集中在 `lib/career.ts`（消费计划①③合同）与 `lib/assistant.ts`（消费计划④草案合同）。AI 产出 JSON（计划② Produces §2.1–§2.5）以宽容解析渲染（字段缺失即隐藏区块，不报错）。看板流转用按钮而非拖拽（项目无拖拽库，按现有交互能力选最简单实现）；Markdown 字段（referenceAnswer/referenceComparison 等）以 `pre-wrap` 纯文本渲染（不引入 Markdown 库）。

**Tech Stack:** Next.js 14.2（App Router）/ React 18 / TypeScript strict / 原生 CSS（globals.css 设计令牌与既有类）/ 零新增依赖

**Spec:** `docs/superpowers/specs/2026-12-15-career-pipeline-design.md` 第 3、5、6、7 节（前端部分）

**依赖前置：** 计划①（career-service）、计划②（AI 产出 schema）、计划③（question-service）已完成；计划④（assistant 后端）未定稿时按本计划草案合同实现（见 Consumes 第 5 节标注）。前端构建不依赖后端可用性，`npm run build` 永远可独立验证。

## Global Constraints

- **环境与命令**：Windows PowerShell 5。`npm run build` 的工作目录为 `springcloud-v2/web`；git 命令的工作目录为仓库根 `D:\projects\ai_interview_assistant`；PowerShell 5 下多条命令用分号分隔，**不使用 `&&`**。
- **零新增依赖**：`package.json` 保持 `next/react/react-dom` 三依赖与 `@types`/`typescript` 四 devDependencies 不变；不引入 UI 库、拖拽库、Markdown 渲染库、表单库。
- **验证策略**：web 无测试设施（`package.json` 无 test script），**不虚构测试框架**；每 Task 用 `npm run build`（tsconfig `strict: true` 全量类型检查，Next 构建即验证）+ 明确的手工验证清单验证。手工验证需要后端服务时，先确认计划①③对应服务已按各自计划实现并启动（Nacos + 网关 + career-service:8089 + question-service:8090）；后端未就绪时该 Task 的手工验证降级为"页面可打开、空态/错误提示正常"。
- **API 合同唯一来源**：career 形状以计划① Produces 第 4 节 + 各 Task DTO record 为准；AI 产出 JSON schema 以计划② Produces 第 2 节（§2.1–§2.5）为准；question 形状以计划③ Produces 第 4/6 节为准；assistant 以计划④ Produces 为最终合同（未定稿前用本计划 Consumes 第 5 节草案合同，实现 Task 11 时逐字段对齐）。
- **兼容性**：不修改 `lib/api.ts`/`lib/auth.tsx`/`lib/store.ts`/`lib/interview-ws.ts`/`lib/session.ts`/`lib/format.ts`/`lib/audio.ts` 的既有导出语义；`Shell.tsx` 仅追加导航组与智能体入口，既有导航项与 `focused`（live 全屏）逻辑不变；现有页面（prepare/live/report）改动保持向后兼容——新增字段缺失时行为与旧版完全一致。
- **错误与状态机**：后端错误码经 `ApiError.message` 直接 toast 展示（GlobalExceptionHandler 已带中文 message）；重点处理 `409 ILLEGAL_TRANSITION`（非法流转，只展示合法目标按钮规避）、`402 INSUFFICIENT_QUOTA`（AI 配额不足）、`404 *_NOT_FOUND`。AI 字段（`analysis/profile/briefing/checklist/goals/aiFeedback`）为 null 时显示空态与"生成失败可重试"，状态流转永不因 AI 失败阻塞。
- **代码风格**：每页面为完整可编译文件交付，禁止 TODO/占位代码；命名与现有页面一致（`normalizeXxx`/`XxxContent`/默认导出包 `<Shell>`）；中文注释只写在与既有代码同等粒度处；CSS 只追加新类（`.k5-` 无前缀要求，沿用既有命名风格如 `.kanban-*`/`.assistant-*`），不修改既有类。
- **requestId 幂等**：AI 生成类 POST（analyze/briefing/compare/ai-generate/accept/assistant 发消息）一律携带 `requestId`（`newRequestId()`，crypto.randomUUID + 兜底），重试不重复扣配额。
- 每个 Task 结束执行 git commit（中文提交信息）。

## 消费的接口合同（Consumes 汇总）

> 本节是全部 Task 的字段渲染基准。`ApiResponse` 解包已由 `lib/api.ts` 完成（data 直接返回，success=false 抛 `ApiError`，message 取 `error.message`）。

### 1. career-service 对外 API（来源：计划① Produces 第 4 节 + Task 7/9/10/11/12/13 DTO）

前缀 `/career`（网关后完整路径 `/api/v2/career/**`）：

```
GET/POST   /companies                DELETE /companies/{id}（有关联申请 409）
GET/POST   /positions                GET/PATCH/DELETE /positions/{id}
           POST /positions/{id}/analyze?requestId=
GET/POST   /resumes（POST 为 multipart：file + requestId?）
GET/DELETE /resumes/{id}             GET /resumes/{id}/file（二进制流）
           POST /resumes/{id}/analyze?requestId=
GET/POST   /applications             GET/PATCH/DELETE /applications/{id}
           POST /applications/{id}/rounds
           GET/PATCH/DELETE /applications/{id}/rounds/{roundId}
           POST /rounds/{roundId}/briefing?requestId=
           GET/POST /applications/{id}/offers
           GET/PATCH /offers/{id}?applicationId=…
           POST /offers/compare?requestId=
           POST /offers/{id}/accept?applicationId=&requestId=
GET/PATCH  /onboarding-plans/{applicationId}
```

View JSON 形状（camelCase；AI 字段以对象内嵌、未生成时为 null）：

```json
CompanyView      { "id","name","industry","size","website","notes","createdAt" }
PositionView     { "id","companyId","title","jdText","analysis"(对象或null),"sourceUrl","status":"OPEN|CLOSED","createdAt" }
ResumeView       { "id","version","filename","fileType","profile"(对象或null),"status":"PROCESSING|READY|FAILED","error","createdAt" }
ApplicationView  { "id","companyId","positionId","resumeId","status","expectedSalary","notes","appliedAt","createdAt","updatedAt" }
RoundView        { "id","applicationId","roundType","scheduledAt","locationOrLink","status":"PLANNED|COMPLETED|CANCELLED","briefing"(对象或null),"notes" }
OfferView        { "id","applicationId","baseSalary","bonus","equity","benefits","location","receivedAt","deadlineAt","status":"RECEIVED|ACCEPTED|DECLINED|EXPIRED" }
OnboardingPlanView { "id","applicationId","checklist"(JSON或null),"goals"(JSON或null),"generatedAt","updatedAt" }
```

AI 动作响应体（career-service 对外层组装，计划① Global Constraints）：

```json
POST /positions/{id}/analyze  → { "generated":bool, "analysis":对象或null, "error":string或null }
POST /resumes/{id}/analyze    → { "generated":bool, "profile":对象或null, "error":string或null }
POST /rounds/{roundId}/briefing → { "generated":bool, "briefing":对象或null, "error":string或null }
POST /offers/compare          → { "generated":bool, "analysis":对象或null, "error":string或null }
POST /offers/{id}/accept      → { "offer":OfferView, "onboardingPlanGenerated":bool, "onboardingPlan":对象或null, "onboardingPlanError":string或null }
```

创建/更新命令（JSON body）：

```json
CompanyCommand        { "name"(必填),"industry?","size?","website?","notes?" }
PositionCommand       { "companyId?","title"(必填),"jdText?","sourceUrl?" }   PATCH 另支持 "status"
ApplicationCommand    { "companyId"(必填),"positionId"(必填),"resumeId?","expectedSalary?","notes?","status?"(默认 WISHLIST) }
ApplicationUpdate     { "status?","resumeId?","expectedSalary?","notes?" }
RoundCommand          { "roundType"(字符串,建议 WRITTEN/TECH1/TECH2/CROSS/HR/FINAL),"scheduledAt?"(ISO-8601),"locationOrLink?","notes?" }  PATCH 另支持 "status"
OfferCommand          { "baseSalary?","bonus?","equity?","benefits?","location?","receivedAt?"(ISO),"deadlineAt?"(ISO) }  PATCH 另支持 "status"
OnboardingPlanUpdate  { "checklist?","goals?" }（全量覆盖，人工编辑不改 generatedAt）
```

状态机（前端按钮只渲染合法目标，计划① Task 6 规则）：

- `ApplicationStatus`：主链 `WISHLIST(0)→APPLIED(1)→INTERVIEWING(2)→OFFER(3)→ACCEPTED(4)` 允许向前跳级；`REJECTED/CLOSED` 可从任意非 terminal 进入；`ACCEPTED/REJECTED/CLOSED` terminal 封闭。
- `RoundStatus`：仅 `PLANNED→COMPLETED`、`PLANNED→CANCELLED`。
- `OfferStatus`：仅 `RECEIVED→ACCEPTED/DECLINED/EXPIRED`（**ACCEPTED 必须走 `POST /offers/{id}/accept`**，联动申请与入职计划；DECLINED/EXPIRED 走 PATCH）。

申请列表按 `updatedAt` 倒序返回；`GET /career/onboarding-plans/{applicationId}` 无计划时 `data=null`（非 404），PATCH 无计划时 404 `PLAN_NOT_FOUND`。

### 2. AI 产出 JSON schema（来源：计划② Produces 第 2 节，字段名即渲染合同；缺失信息 = 空数组/空串/null）

**§2.1 profileJson（简历档案，渲染于简历页）**

```json
{
  "summary": "string 一句话画像",
  "education": [ { "school","major","degree","start","end" } ],
  "experiences": [ { "company","title","start","end","highlights":["string"] } ],
  "projects": [ { "name","role","description","techStack":["string"],"metrics":["string"] } ],
  "skills": [ { "name","level":"精通|熟练|了解","evidence" } ],
  "highlights": ["string"],
  "riskPoints": ["string"]
}
```

**§2.2 analysisJson（JD 分析，渲染于职位页）**

```json
{
  "positionTitle": "string",
  "responsibilities": ["string"],
  "requirements": [ { "text","priority":"必须|加分" } ],
  "techStack": [ { "name","mustHave":bool } ],
  "focusPoints": ["string"],
  "salaryClues": { "range","months","note" }（未提的字段为 null）,
  "matchScore": "0-100 整数；无简历输入时 null",
  "gaps": [ { "requirement","status":"满足|部分满足|缺失","suggestion" } ],
  "summary": "string"
}
```

**§2.3 briefingJson（轮次前情提要，渲染于面试准备页）**

```json
{
  "companyOverview": ["string"],
  "predictedQuestions": [ { "question","source":"JD|简历|复盘|通用","tip" } ],
  "selfIntroPoints": ["string"],
  "weaknessMitigation": [ { "weakness","strategy" } ],
  "questionsToAsk": ["string"],
  "summary": "string"
}
```

**§2.4 analysisJson（Offer 对比结果，`POST /offers/compare` 响应体 `analysis` 字段，即时返回不落库）**

```json
{
  "verdict": "string（用 label A/B/C 指代 Offer）",
  "offers": [ { "offerId","label":"A|B|C","total","compensation","growth","stability","workLifeBalance","risk" } ],
  "comparison": [ { "dimension","values":[ { "offerId","value" } ],"best" } ],
  "risks": [ { "offerId","risk","severity":"高|中|低" } ],
  "advice": ["string"]
}
```

说明：total/compensation/growth/stability/workLifeBalance/risk 均 0-100 整数，risk 越高风险越大；`analysis=null` 即生成失败（前端显示"生成失败可重试"）。

**§2.5 onboarding-plan（入职计划，`OnboardingPlanView.checklist/goals` 两字段）**

```json
{
  "checklist": [ { "phase":"入职前|第一周|第一个月","item","detail","priority":"必须|建议" } ],
  "goals": {
    "30": { "theme","items":["string"],"successCriteria":["string"] },
    "60": { "theme","items":["string"],"successCriteria":["string"] },
    "90": { "theme","items":["string"],"successCriteria":["string"] }
  }
}
```

### 3. question-service 对外 API（来源：计划③ Produces 第 4/6 节）

前缀 `/questions`：

```
用户端：
GET  /questions/recommend?positionId?&resumeId?&size?          → List<QuestionView>
GET  /questions/practice-sessions?status?&page=&size=          → List<PracticeSessionView>（不含 records）
POST /questions/practice-sessions                              → PracticeSessionView（创建响应含 records）
GET  /questions/practice-sessions/{sessionId}                  → PracticeSessionView（含 records）
POST /questions/practice-sessions/{sessionId}/answers          → AnswerResultView
POST /questions/practice-sessions/{sessionId}/records/{recordId}/self-rating → PracticeRecordView
POST /questions/practice-sessions/{sessionId}/finish           → PracticeSessionView
POST /questions/practice-records/{recordId}/adopt              → QuestionView
GET  /questions/practice/review?source?&limit=                 → ReviewView
POST /questions/ai-generate                                    → AiGenerateView

管理端（requireAdmin，经 admin-service 透传，前缀 /admin）：
GET/POST   /admin/questions（筛选 status/type/category/keyword + page/size）→ QuestionPageView / QuestionView
GET/PATCH/DELETE /admin/questions/{id}
POST /admin/questions/{id}/publish | /disable
GET  /admin/questions/stats → QuestionStatsView
```

请求体：

```json
POST /questions/practice-sessions { "source"?:"BANK_RECOMMEND|MANUAL","positionId"?,"resumeId"?,"questionIds"?(MANUAL 必填),"size"?(1~20 缺省 10) }
POST …/answers                    { "recordId"(必填),"userAnswer"(必填非空),"requestId"? }
POST …/self-rating                { "selfRating":"MASTERED|FUZZY|FAILED" }
POST /questions/ai-generate       { "positionId"?,"resumeId"?,"count"?(1~10 缺省 5),"types"?:["CODING"…],"requestId"? }
QuestionCommand（管理）            { "title"(必填≤200),"content"?,"type"?,"category"?,"difficulty"?,"tags"?:[string],"referenceAnswer"?,"status"?:"DRAFT|PUBLISHED" }（PATCH 全字段可选，null=不改）
```

响应形状：

```json
QuestionView         { "id","title","content","type","category","difficulty","tags":[],"referenceAnswer"(用户端推荐/未作答一律 null),"source":"MANUAL|AI_ADOPTED","status":"DRAFT|PUBLISHED|DISABLED","createdAt","updatedAt" }
QuestionPageView     { "items":[QuestionView],"total","page","size" }
QuestionStatsView    { "total","draft","published","disabled","byType":{},"byCategory":{} }
PracticeSessionView  { "id","source":"BANK_RECOMMEND|AI_GENERATED|MANUAL","status":"ONGOING|FINISHED","context"(对象或null: positionId/resumeId/requestId/count/types),"createdAt","finishedAt","records"(仅 detail/创建响应携带，list 为 null) }
PracticeRecordView   { "id","sessionId","questionId"(题库题)或null,"generatedQuestion"({title,content,type,difficulty,tags,referenceAnswer}或null),"title","content","type","difficulty","tags":[],"referenceAnswer"(未作答不下发=null),"userAnswer","selfRating","aiFeedback"(对象或null),"answered",answeredAt,"adopted" }
AnswerResultView     { "record":PracticeRecordView, "feedbackGenerated":bool, "error":string或null }
AiGenerateView       { "generated":bool, "sessionId":string或null, "records":[PracticeRecordView], "error":string或null }
ReviewView           { "wrongRecords":[PracticeRecordView],"categoryAccuracy":[{"category","total","mastered","accuracy"}],"sourceBreakdown":[{"source","total","mastered","fuzzy","failed"}],"weakTags":[{"tag","count"}] }
```

**三条渲染硬约定（计划③ Implementer Notes 回执）**：`PracticeRecordView.referenceAnswer` 未作答时为 null（作答后才下发）；AI 题渲染优先用宽容字段 `title/content/type/difficulty/tags`（`generatedQuestion` 仅溯源展示）；`AnswerResultView.error` 非空时 UI 显示"批改失败可重试"而非报错页（record 已落库，重试=重发同请求，409 `RECORD_ANSWERED` 时提示"作答已保存，可直接自评后继续"）。

批改对象 schema（计划③ Produces 第 6 节，`PracticeRecordView.aiFeedback`）：

```json
{ "score":0, "verdict":"GOOD|PARTIAL|POOR", "strengths":[], "gaps":[], "referenceComparison":"Markdown", "suggestions":[], "keyPoints":[] }
```

错误码：`SESSION_FINISHED`/`RECORD_ANSWERED`（409）、`SESSION_NOT_FOUND`/`RECORD_NOT_FOUND`（404）、`INVALID_SELF_RATING`/`INVALID_SOURCE`/`QUESTION_NOT_PRACTICABLE`/`INVALID_STATUS`（400）、`AI_UNAVAILABLE/AI_GENERATION_FAILED/AI_PARSE_FAILED/EMPTY_INPUT`（AI 失败，HTTP 200 + failure）。

### 4. interview-service 关联字段（来源：计划① Task 5）

- `InterviewView` JSON 新增可空字段 `applicationId`、`roundId`（报告页读取）。
- WebSocket `start` 命令新增可选 `application_id`、`round_id`（camel/snake 双向由 Jackson 处理；live 页与 `scenario_id` 一致用 snake_case）。

### 5. assistant 草案合同（来源：规格第 6 节推导——**以计划④ Produces 为最终合同**）

规格第 6 节已确认：`AssistantController`（`/api/v2/ai/assistant/sessions`）提供会话创建、发消息、拉历史；消息持久化到数据库；每条助手消息存 `toolCallsJson`（工具名、参数、结果摘要）供前端展开"AI 做了什么"；高危动作（配额扣减类，如 `create_mock_interview`）先返回预览卡片、用户确认后执行；无 `AI_API_KEY` 时降级为规则式应答（仅"打开 XX 页面"类指令提示）。工具清单：`search_knowledge / get_position / get_resume_profile / get_application_status / generate_question_set / recommend_questions / create_mock_interview / generate_briefing`。

Task 11 按以下草案形状实现（实现前必须与计划④ Produces 逐字段对齐；若计划④字段名不同，以计划④为准并同步修改 `lib/assistant.ts` 与 `AssistantDock.tsx`，页面结构不变）：

```
POST /ai/assistant/sessions                                → { "id" }
GET  /ai/assistant/sessions/{sessionId}/messages           → [AssistantMessage]
POST /ai/assistant/sessions/{sessionId}/messages           body { "requestId","content" } → AssistantMessage（本轮助手回复）
POST /ai/assistant/sessions/{sessionId}/messages/{messageId}/tools/{callId}/confirm  body {} → AssistantMessage（执行结果回复）

AssistantMessage { "id","role":"user|assistant","content","toolCalls":[ToolCall],"createdAt" }
ToolCall         { "id","tool","status":"EXECUTED|PENDING_CONFIRM|FAILED","args":{...},"summary","error" }
```

### 6. admin API（来源：计划① Task 15 + 计划③ Task 12）

- `GET /admin/career/stats` → `{ "applicationStatusCounts":{...},"totalApplications","totalPositions","totalResumes","totalRounds","totalOffers" }`（本计划仅可选展示，题库管理为主）。
- admin questions 8 端点见 Consumes 第 3 节"管理端"（形状与 question-service 对外管理端一致）。

### 7. report 题目来源字段（假设合同——以 report-service 实施计划为最终合同）

- 规格第 4/5 节："有关联时 reportJson 增加可选'对 JD 要求点命中情况'段落"；"报告页展示'本次题目来源'"。
- 前端假设字段：`reportJson.sources?: string[]`（本次题目来源说明）与 `reportJson.jdHits?: [{ "requirement","hit":bool,"comment" }]`（命中分析）。字段缺失（undefined/null）时区块整体隐藏，行为与旧版一致；report-service 定稿后若字段名不同，仅需调整 report 页 `ReportBody` 接口与渲染块。
- 确定合同（计划① Task 5）：`GET /interviews/{id}` 的 `InterviewView` 新增可空 `applicationId`/`roundId`，报告页据此显示"已关联求职申请"提示。

---

### Task 1: 共享类型库 lib/career.ts + 导航分组 + 9 个页面路由骨架

**Files:**
- Create: `springcloud-v2/web/lib/career.ts`
- Modify: `springcloud-v2/web/app/components/Shell.tsx`
- Modify: `springcloud-v2/web/app/globals.css`（末尾追加）
- Create: `springcloud-v2/web/app/pipeline/page.tsx`
- Create: `springcloud-v2/web/app/positions/page.tsx`
- Create: `springcloud-v2/web/app/resumes/page.tsx`
- Create: `springcloud-v2/web/app/interview-prep/page.tsx`
- Create: `springcloud-v2/web/app/offers/page.tsx`
- Create: `springcloud-v2/web/app/onboarding/page.tsx`
- Create: `springcloud-v2/web/app/practice/page.tsx`
- Create: `springcloud-v2/web/app/review/page.tsx`

**Interfaces:**
- Consumes: `lib/api.ts` 的 `asArray/asRecord/toEpochSeconds`；Consumes 汇总第 1/2/3 节全部形状。
- Produces（后续全部 Task 消费）:
  - `lib/career.ts`：career/question 全部 View 类型与 `normalizeXxx` 归一化函数、AI JSON 宽容解析器（`parsePositionAnalysis/parseResumeProfile/parseRoundBriefing/parseOfferCompareAnalysis/parseOnboardingPlan/parseAiFeedback`）、申请状态机映射（`APP_STATUSES/APP_STATUS_LABEL/APP_STATUS_TONE/nextStatuses/isAppStatus`）、工具函数（`strOf/numOf/boolOf/strArray/recArray/isoTime/localInputToIso/nowLocalInput/newRequestId`）与枚举中文标签（`QUESTION_TYPE_LABEL/DIFFICULTY_LABEL/SELF_RATING_LABEL/PRACTICE_SOURCE_LABEL/VERDICT_LABEL`）。
  - `Shell.tsx` 导航三组：既有 NAV（工作台/面试备考/知识库/会员/账号）、CAREER_NAV（管道/职位/简历/面试准备/Offer/入职）、PRACTICE_NAV（刷题/错题复盘）；admin 项仅管理员可见（不变）。
  - 9 个骨架页路由全部可访问（"即将上线"空态），后续 Task 逐页整文件替换为完整实现。

- [ ] **Step 1: 创建 lib/career.ts**

创建 `springcloud-v2/web/lib/career.ts`：

```ts
/**
 * 求职管道 + 刷题前端共享类型与工具。
 * 消费合同：career-service 计划① Produces 第 4 节；AI 产出 JSON 计划② Produces §2.1–§2.5；
 * question-service 计划③ Produces 第 4/6 节。AI 字段一律宽容解析（缺失/类型不符 → 空值，不抛错）。
 */
import { asArray, asRecord, toEpochSeconds } from "./api";

// ---------- 通用工具 ----------

export function strOf(value: unknown, fallback = ""): string {
  return typeof value === "string" ? value : fallback;
}

export function numOf(value: unknown, fallback = 0): number {
  const parsed = typeof value === "number" ? value : Number(value);
  return Number.isFinite(parsed) ? parsed : fallback;
}

export function boolOf(value: unknown): boolean {
  return value === true;
}

export function strArray(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === "string") : [];
}

export function recArray(value: unknown): Record<string, unknown>[] {
  return Array.isArray(value) ? value.map(asRecord) : [];
}

/** 后端 Instant（ISO-8601 字符串）→ 本地时间显示 */
export function isoTime(value: unknown): string {
  const epoch = toEpochSeconds(value);
  return epoch ? new Date(epoch * 1000).toLocaleString("zh-CN", { hour12: false }) : "—";
}

/** datetime-local 输入值 → ISO-8601（Instant 反序列化格式）；空/非法返回 undefined */
export function localInputToIso(value: string): string | undefined {
  if (!value) return undefined;
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime()) ? undefined : parsed.toISOString();
}

/** datetime-local 默认值（当前时间） */
export function nowLocalInput(): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** AI 生成类 POST 的幂等 requestId */
export function newRequestId(): string {
  if (typeof crypto !== "undefined" && crypto.randomUUID) return crypto.randomUUID();
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 12)}`;
}

// ---------- 申请状态机（计划① Task 6 规则的前端镜像） ----------

export type ApplicationStatus =
  | "WISHLIST" | "APPLIED" | "INTERVIEWING" | "OFFER" | "ACCEPTED" | "REJECTED" | "CLOSED";

export const APP_STATUSES: ApplicationStatus[] = [
  "WISHLIST", "APPLIED", "INTERVIEWING", "OFFER", "ACCEPTED", "REJECTED", "CLOSED",
];

export const APP_STATUS_LABEL: Record<ApplicationStatus, string> = {
  WISHLIST: "意向",
  APPLIED: "已投递",
  INTERVIEWING: "面试中",
  OFFER: "Offer",
  ACCEPTED: "已接受",
  REJECTED: "未通过",
  CLOSED: "已关闭",
};

/** badge 色调（空串=默认灰） */
export const APP_STATUS_TONE: Record<ApplicationStatus, string> = {
  WISHLIST: "",
  APPLIED: "amber",
  INTERVIEWING: "amber",
  OFFER: "green",
  ACCEPTED: "green",
  REJECTED: "red",
  CLOSED: "",
};

const MAIN_CHAIN: ApplicationStatus[] = ["WISHLIST", "APPLIED", "INTERVIEWING", "OFFER", "ACCEPTED"];

/** 合法流转目标：主链向前跳级 + REJECTED/CLOSED；terminal 返回空 */
export function nextStatuses(current: ApplicationStatus): ApplicationStatus[] {
  const idx = MAIN_CHAIN.indexOf(current);
  if (idx < 0) return [];
  return [...MAIN_CHAIN.slice(idx + 1), "REJECTED" as const, "CLOSED" as const];
}

export function isAppStatus(value: unknown): value is ApplicationStatus {
  return APP_STATUSES.includes(value as ApplicationStatus);
}

// ---------- career 类型与归一化 ----------

export interface CompanyView {
  id: string; name: string; industry: string; size: string; website: string; notes: string; createdAt: number;
}

export interface PositionAnalysis {
  positionTitle: string | null;
  responsibilities: string[];
  requirements: { text: string; priority: string }[];
  techStack: { name: string; mustHave: boolean }[];
  focusPoints: string[];
  salaryClues: { range: string | null; months: string | null; note: string | null } | null;
  matchScore: number | null;
  gaps: { requirement: string; status: string; suggestion: string }[];
  summary: string;
}

export interface PositionView {
  id: string; companyId: string; title: string; jdText: string;
  analysis: PositionAnalysis | null; sourceUrl: string; status: string; createdAt: number;
}

export interface ResumeProfile {
  summary: string;
  education: { school: string; major: string; degree: string; start: string; end: string }[];
  experiences: { company: string; title: string; start: string; end: string; highlights: string[] }[];
  projects: { name: string; role: string; description: string; techStack: string[]; metrics: string[] }[];
  skills: { name: string; level: string; evidence: string }[];
  highlights: string[];
  riskPoints: string[];
}

export interface ResumeView {
  id: string; version: number; filename: string; fileType: string;
  profile: ResumeProfile | null; status: string; error: string; createdAt: number;
}

export interface ApplicationView {
  id: string; companyId: string; positionId: string; resumeId: string;
  status: ApplicationStatus; expectedSalary: string; notes: string;
  appliedAt: number; createdAt: number; updatedAt: number;
}

export interface RoundBriefing {
  companyOverview: string[];
  predictedQuestions: { question: string; source: string; tip: string }[];
  selfIntroPoints: string[];
  weaknessMitigation: { weakness: string; strategy: string }[];
  questionsToAsk: string[];
  summary: string;
}

export interface RoundView {
  id: string; applicationId: string; roundType: string; scheduledAt: number;
  locationOrLink: string; status: string; briefing: RoundBriefing | null; notes: string;
}

export interface OfferView {
  id: string; applicationId: string; baseSalary: string; bonus: string; equity: string;
  benefits: string; location: string; receivedAt: number; deadlineAt: number; status: string;
}

export interface OfferCompareAnalysis {
  verdict: string;
  offers: { offerId: string; label: string; total: number; compensation: number; growth: number; stability: number; workLifeBalance: number; risk: number }[];
  comparison: { dimension: string; values: { offerId: string; value: string }[]; best: string }[];
  risks: { offerId: string; risk: string; severity: string }[];
  advice: string[];
}

export interface ChecklistItem { phase: string; item: string; detail: string; priority: string; }
export interface GoalStage { theme: string; items: string[]; successCriteria: string[]; }
export type GoalKey = "30" | "60" | "90";
export type Goals = Record<GoalKey, GoalStage>;
export const GOAL_KEYS: GoalKey[] = ["30", "60", "90"];

export interface OnboardingPlanView {
  id: string; applicationId: string; checklist: ChecklistItem[] | null; goals: Goals | null;
  generatedAt: number; updatedAt: number;
}

function epochOf(value: unknown): number {
  return toEpochSeconds(value) ?? 0;
}

export function normalizeCompany(raw: unknown): CompanyView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), name: strOf(r.name), industry: strOf(r.industry), size: strOf(r.size),
    website: strOf(r.website), notes: strOf(r.notes), createdAt: epochOf(r.createdAt),
  };
}

export function normalizeCompanies(raw: unknown): CompanyView[] {
  return asArray(raw).map(normalizeCompany);
}

export function parsePositionAnalysis(value: unknown): PositionAnalysis | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const responsibilities = strArray(r.responsibilities);
  const requirements = recArray(r.requirements).map((item) => ({
    text: strOf(item.text), priority: strOf(item.priority, "加分"),
  }));
  const summary = strOf(r.summary);
  // 全空视为未生成（AI 占位降级或异常输出）
  if (!responsibilities.length && !requirements.length && !summary && !strArray(r.focusPoints).length) return null;
  const salary = asRecord(r.salaryClues);
  const matchScore = r.matchScore === null || r.matchScore === undefined ? null : numOf(r.matchScore, -1);
  return {
    positionTitle: strOf(r.positionTitle) || null,
    responsibilities,
    requirements,
    techStack: recArray(r.techStack).map((item) => ({ name: strOf(item.name), mustHave: boolOf(item.mustHave) })),
    focusPoints: strArray(r.focusPoints),
    salaryClues: {
      range: strOf(salary.range) || null,
      months: strOf(salary.months) || null,
      note: strOf(salary.note) || null,
    },
    matchScore: matchScore !== null && matchScore >= 0 ? matchScore : null,
    gaps: recArray(r.gaps).map((item) => ({
      requirement: strOf(item.requirement), status: strOf(item.status, "缺失"), suggestion: strOf(item.suggestion),
    })),
    summary,
  };
}

export function normalizePosition(raw: unknown): PositionView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), companyId: strOf(r.companyId), title: strOf(r.title), jdText: strOf(r.jdText),
    analysis: parsePositionAnalysis(r.analysis), sourceUrl: strOf(r.sourceUrl),
    status: strOf(r.status, "OPEN"), createdAt: epochOf(r.createdAt),
  };
}

export function normalizePositions(raw: unknown): PositionView[] {
  return asArray(raw).map(normalizePosition);
}

export function parseResumeProfile(value: unknown): ResumeProfile | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const education = recArray(r.education).map((item) => ({
    school: strOf(item.school), major: strOf(item.major), degree: strOf(item.degree),
    start: strOf(item.start), end: strOf(item.end),
  }));
  const skills = recArray(r.skills).map((item) => ({
    name: strOf(item.name), level: strOf(item.level, "了解"), evidence: strOf(item.evidence),
  }));
  const highlights = strArray(r.highlights);
  const riskPoints = strArray(r.riskPoints);
  if (!education.length && !skills.length && !highlights.length && !riskPoints.length && !recArray(r.experiences).length && !recArray(r.projects).length) return null;
  return {
    summary: strOf(r.summary),
    education,
    experiences: recArray(r.experiences).map((item) => ({
      company: strOf(item.company), title: strOf(item.title), start: strOf(item.start), end: strOf(item.end),
      highlights: strArray(item.highlights),
    })),
    projects: recArray(r.projects).map((item) => ({
      name: strOf(item.name), role: strOf(item.role), description: strOf(item.description),
      techStack: strArray(item.techStack), metrics: strArray(item.metrics),
    })),
    skills,
    highlights,
    riskPoints,
  };
}

export function normalizeResume(raw: unknown): ResumeView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), version: numOf(r.version, 1), filename: strOf(r.filename, "未命名简历"),
    fileType: strOf(r.fileType), profile: parseResumeProfile(r.profile), status: strOf(r.status, "PROCESSING"),
    error: strOf(r.error), createdAt: epochOf(r.createdAt),
  };
}

export function normalizeResumes(raw: unknown): ResumeView[] {
  return asArray(raw).map(normalizeResume);
}

export function normalizeApplication(raw: unknown): ApplicationView {
  const r = asRecord(raw);
  const status = r.status;
  return {
    id: strOf(r.id), companyId: strOf(r.companyId), positionId: strOf(r.positionId), resumeId: strOf(r.resumeId),
    status: isAppStatus(status) ? status : "WISHLIST", expectedSalary: strOf(r.expectedSalary),
    notes: strOf(r.notes), appliedAt: epochOf(r.appliedAt), createdAt: epochOf(r.createdAt), updatedAt: epochOf(r.updatedAt),
  };
}

export function normalizeApplications(raw: unknown): ApplicationView[] {
  return asArray(raw).map(normalizeApplication);
}

export function parseRoundBriefing(value: unknown): RoundBriefing | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const predicted = recArray(r.predictedQuestions).map((item) => ({
    question: strOf(item.question), source: strOf(item.source, "通用"), tip: strOf(item.tip),
  }));
  const summary = strOf(r.summary);
  if (!predicted.length && !summary && !strArray(r.selfIntroPoints).length && !strArray(r.companyOverview).length) return null;
  return {
    companyOverview: strArray(r.companyOverview),
    predictedQuestions: predicted,
    selfIntroPoints: strArray(r.selfIntroPoints),
    weaknessMitigation: recArray(r.weaknessMitigation).map((item) => ({
      weakness: strOf(item.weakness), strategy: strOf(item.strategy),
    })),
    questionsToAsk: strArray(r.questionsToAsk),
    summary,
  };
}

export function normalizeRound(raw: unknown): RoundView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), applicationId: strOf(r.applicationId), roundType: strOf(r.roundType, "未标注轮次"),
    scheduledAt: epochOf(r.scheduledAt), locationOrLink: strOf(r.locationOrLink),
    status: strOf(r.status, "PLANNED"), briefing: parseRoundBriefing(r.briefing), notes: strOf(r.notes),
  };
}

export function normalizeRounds(raw: unknown): RoundView[] {
  return asArray(raw).map(normalizeRound);
}

export function normalizeOffer(raw: unknown): OfferView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), applicationId: strOf(r.applicationId), baseSalary: strOf(r.baseSalary),
    bonus: strOf(r.bonus), equity: strOf(r.equity), benefits: strOf(r.benefits), location: strOf(r.location),
    receivedAt: epochOf(r.receivedAt), deadlineAt: epochOf(r.deadlineAt), status: strOf(r.status, "RECEIVED"),
  };
}

export function normalizeOffers(raw: unknown): OfferView[] {
  return asArray(raw).map(normalizeOffer);
}

export function parseOfferCompareAnalysis(value: unknown): OfferCompareAnalysis | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const offers = recArray(r.offers).map((item) => ({
    offerId: strOf(item.offerId), label: strOf(item.label), total: numOf(item.total),
    compensation: numOf(item.compensation), growth: numOf(item.growth), stability: numOf(item.stability),
    workLifeBalance: numOf(item.workLifeBalance), risk: numOf(item.risk),
  }));
  const verdict = strOf(r.verdict);
  if (!offers.length && !verdict) return null;
  return {
    verdict,
    offers,
    comparison: recArray(r.comparison).map((item) => ({
      dimension: strOf(item.dimension),
      values: recArray(item.values).map((v) => ({ offerId: strOf(v.offerId), value: strOf(v.value) })),
      best: strOf(item.best),
    })),
    risks: recArray(r.risks).map((item) => ({
      offerId: strOf(item.offerId), risk: strOf(item.risk), severity: strOf(item.severity, "中"),
    })),
    advice: strArray(r.advice),
  };
}

function parseChecklist(value: unknown): ChecklistItem[] | null {
  if (!Array.isArray(value)) return null;
  return recArray(value).map((item) => ({
    phase: strOf(item.phase, "第一个月"), item: strOf(item.item), detail: strOf(item.detail),
    priority: strOf(item.priority, "建议"),
  }));
}

function parseGoals(value: unknown): Goals | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const parseStage = (raw: unknown): GoalStage => {
    const s = asRecord(raw);
    return { theme: strOf(s.theme), items: strArray(s.items), successCriteria: strArray(s.successCriteria) };
  };
  const hasAny = GOAL_KEYS.some((key) => r[key] && typeof r[key] === "object");
  if (!hasAny) return null;
  return { "30": parseStage(r["30"]), "60": parseStage(r["60"]), "90": parseStage(r["90"]) };
}

export function normalizeOnboardingPlan(raw: unknown): OnboardingPlanView | null {
  if (!raw || typeof raw !== "object") return null;
  const r = asRecord(raw);
  if (!strOf(r.id)) return null;
  return {
    id: strOf(r.id), applicationId: strOf(r.applicationId),
    checklist: parseChecklist(r.checklist), goals: parseGoals(r.goals),
    generatedAt: epochOf(r.generatedAt), updatedAt: epochOf(r.updatedAt),
  };
}

// ---------- question 类型与归一化 ----------

export type QuestionType = "CONCEPT" | "CODING" | "SYSTEM_DESIGN" | "PROJECT" | "BEHAVIOR";
export type Difficulty = "EASY" | "MEDIUM" | "HARD";
export type SelfRating = "MASTERED" | "FUZZY" | "FAILED";
export type PracticeSource = "BANK_RECOMMEND" | "AI_GENERATED" | "MANUAL";

export const QUESTION_TYPES: QuestionType[] = ["CONCEPT", "CODING", "SYSTEM_DESIGN", "PROJECT", "BEHAVIOR"];
export const QUESTION_TYPE_LABEL: Record<QuestionType, string> = {
  CONCEPT: "概念", CODING: "编程", SYSTEM_DESIGN: "系统设计", PROJECT: "项目", BEHAVIOR: "行为面",
};
export const DIFFICULTIES: Difficulty[] = ["EASY", "MEDIUM", "HARD"];
export const DIFFICULTY_LABEL: Record<Difficulty, string> = { EASY: "简单", MEDIUM: "中等", HARD: "困难" };
export const SELF_RATING_LABEL: Record<SelfRating, string> = {
  MASTERED: "已掌握", FUZZY: "模糊", FAILED: "未掌握",
};
export const PRACTICE_SOURCE_LABEL: Record<PracticeSource, string> = {
  BANK_RECOMMEND: "题库推荐", AI_GENERATED: "AI 生题", MANUAL: "手动组卷",
};
export const VERDICT_LABEL: Record<string, string> = { GOOD: "良好", PARTIAL: "部分达成", POOR: "不及格" };

export interface QuestionView {
  id: string; title: string; content: string; type: string; category: string; difficulty: string;
  tags: string[]; referenceAnswer: string | null; source: string; status: string;
  createdAt: number; updatedAt: number;
}

export interface AiFeedback {
  score: number; verdict: string; strengths: string[]; gaps: string[];
  referenceComparison: string; suggestions: string[]; keyPoints: string[];
}

export interface PracticeRecordView {
  id: string; sessionId: string; questionId: string | null;
  generatedQuestion: { title: string; content: string; type: string; difficulty: string; tags: string[]; referenceAnswer: string | null } | null;
  title: string; content: string; type: string; difficulty: string; tags: string[];
  referenceAnswer: string | null; userAnswer: string; selfRating: SelfRating | null;
  aiFeedback: AiFeedback | null; answered: boolean; answeredAt: number; adopted: boolean;
}

export interface PracticeSessionView {
  id: string; source: PracticeSource; status: string;
  context: Record<string, unknown> | null; createdAt: number; finishedAt: number | null;
  records: PracticeRecordView[] | null;
}

export interface AnswerResultView { record: PracticeRecordView; feedbackGenerated: boolean; error: string | null; }

export interface ReviewView {
  wrongRecords: PracticeRecordView[];
  categoryAccuracy: { category: string; total: number; mastered: number; accuracy: number }[];
  sourceBreakdown: { source: string; total: number; mastered: number; fuzzy: number; failed: number }[];
  weakTags: { tag: string; count: number }[];
}

export function parseAiFeedback(value: unknown): AiFeedback | null {
  if (!value || typeof value !== "object") return null;
  const r = asRecord(value);
  const score = numOf(r.score, -1);
  return {
    score: score >= 0 && score <= 100 ? score : 0,
    verdict: strOf(r.verdict, "PARTIAL"),
    strengths: strArray(r.strengths),
    gaps: strArray(r.gaps),
    referenceComparison: strOf(r.referenceComparison),
    suggestions: strArray(r.suggestions),
    keyPoints: strArray(r.keyPoints),
  };
}

export function normalizeQuestion(raw: unknown): QuestionView {
  const r = asRecord(raw);
  return {
    id: strOf(r.id), title: strOf(r.title, "未命名题目"), content: strOf(r.content),
    type: strOf(r.type, "CONCEPT"), category: strOf(r.category), difficulty: strOf(r.difficulty, "MEDIUM"),
    tags: strArray(r.tags), referenceAnswer: typeof r.referenceAnswer === "string" ? r.referenceAnswer : null,
    source: strOf(r.source, "MANUAL"), status: strOf(r.status, "DRAFT"),
    createdAt: epochOf(r.createdAt), updatedAt: epochOf(r.updatedAt),
  };
}

export function normalizeQuestions(raw: unknown): QuestionView[] {
  return asArray(raw).map(normalizeQuestion);
}

export function normalizePracticeRecord(raw: unknown): PracticeRecordView {
  const r = asRecord(raw);
  const gq = asRecord(r.generatedQuestion);
  const generated = r.generatedQuestion && typeof r.generatedQuestion === "object"
    ? {
        title: strOf(gq.title), content: strOf(gq.content), type: strOf(gq.type, "CONCEPT"),
        difficulty: strOf(gq.difficulty, "MEDIUM"), tags: strArray(gq.tags),
        referenceAnswer: typeof gq.referenceAnswer === "string" ? gq.referenceAnswer : null,
      }
    : null;
  const rating = r.selfRating;
  return {
    id: strOf(r.id), sessionId: strOf(r.sessionId),
    questionId: typeof r.questionId === "string" && r.questionId ? r.questionId : null,
    generatedQuestion: generated,
    title: strOf(r.title, generated?.title || "未命名题目"), content: strOf(r.content, generated?.content || ""),
    type: strOf(r.type, generated?.type || "CONCEPT"), difficulty: strOf(r.difficulty, generated?.difficulty || "MEDIUM"),
    tags: r.tags !== undefined ? strArray(r.tags) : generated?.tags ?? [],
    referenceAnswer: typeof r.referenceAnswer === "string" ? r.referenceAnswer : null,
    userAnswer: strOf(r.userAnswer), selfRating: rating === "MASTERED" || rating === "FUZZY" || rating === "FAILED" ? rating : null,
    aiFeedback: parseAiFeedback(r.aiFeedback), answered: boolOf(r.answered),
    answeredAt: epochOf(r.answeredAt), adopted: boolOf(r.adopted),
  };
}

export function normalizePracticeRecords(raw: unknown): PracticeRecordView[] {
  return asArray(raw).map(normalizePracticeRecord);
}

export function normalizePracticeSession(raw: unknown): PracticeSessionView {
  const r = asRecord(raw);
  const source = r.source;
  return {
    id: strOf(r.id),
    source: source === "AI_GENERATED" || source === "MANUAL" ? source : "BANK_RECOMMEND",
    status: strOf(r.status, "ONGOING"),
    context: r.context && typeof r.context === "object" ? asRecord(r.context) : null,
    createdAt: epochOf(r.createdAt), finishedAt: toEpochSeconds(r.finishedAt),
    records: r.records === null || r.records === undefined ? null : normalizePracticeRecords(r.records),
  };
}

export function normalizePracticeSessions(raw: unknown): PracticeSessionView[] {
  return asArray(raw).map(normalizePracticeSession);
}

export function normalizeAnswerResult(raw: unknown): AnswerResultView {
  const r = asRecord(raw);
  return {
    record: normalizePracticeRecord(r.record), feedbackGenerated: boolOf(r.feedbackGenerated),
    error: typeof r.error === "string" && r.error ? r.error : null,
  };
}

export function normalizeReview(raw: unknown): ReviewView {
  const r = asRecord(raw);
  return {
    wrongRecords: normalizePracticeRecords(r.wrongRecords),
    categoryAccuracy: recArray(r.categoryAccuracy).map((item) => ({
      category: strOf(item.category, "未分类"), total: numOf(item.total), mastered: numOf(item.mastered),
      accuracy: numOf(item.accuracy),
    })),
    sourceBreakdown: recArray(r.sourceBreakdown).map((item) => ({
      source: strOf(item.source, "BANK_RECOMMEND"), total: numOf(item.total),
      mastered: numOf(item.mastered), fuzzy: numOf(item.fuzzy), failed: numOf(item.failed),
    })),
    weakTags: recArray(r.weakTags).map((item) => ({ tag: strOf(item.tag), count: numOf(item.count) })),
  };
}
```

- [ ] **Step 2: Shell.tsx 增加导航三组**

修改 `springcloud-v2/web/app/components/Shell.tsx`——将文件顶部 `NAV`/`ADMIN` 常量块：

```tsx
const NAV = [
  { href: "/home", label: "工作台", icon: "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z" },
  { href: "/prepare", label: "面试备考", icon: "M4 4h16v12H9l-5 4zM8 8h8M8 12h5" },
  { href: "/kb", label: "知识库", icon: "M12 6c-3-2-6-2-9-1v14c3-1 6-1 9 1 3-2 6-2 9-1V5c-3-1-6-1-9 1v14" },
  { href: "/billing", label: "会员", icon: "M3 6h18v13H3zM3 10h18M7 15h4" },
  { href: "/account", label: "账号", icon: "M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21a8 8 0 0 1 16 0" },
];
const ADMIN = { href: "/admin", label: "管理后台", icon: "M12 3 3 7v5c0 4 4 8 9 10 5-2 9-6 9-10V7zM8 12l3 3 5-6" };
```

替换为：

```tsx
const NAV = [
  { href: "/home", label: "工作台", icon: "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z" },
  { href: "/prepare", label: "面试备考", icon: "M4 4h16v12H9l-5 4zM8 8h8M8 12h5" },
  { href: "/kb", label: "知识库", icon: "M12 6c-3-2-6-2-9-1v14c3-1 6-1 9 1 3-2 6-2 9-1V5c-3-1-6-1-9 1v14" },
  { href: "/billing", label: "会员", icon: "M3 6h18v13H3zM3 10h18M7 15h4" },
  { href: "/account", label: "账号", icon: "M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21a8 8 0 0 1 16 0" },
];
// 计划⑤：求职管道导航组
const CAREER_NAV = [
  { href: "/pipeline", label: "求职管道", icon: "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6zM10 7h4M7 10v4M17 10v4M10 17h4" },
  { href: "/positions", label: "职位", icon: "M5 4h14v16l-7-4-7 4zM9 9h6M9 12h4" },
  { href: "/resumes", label: "简历", icon: "M6 3h9l4 4v14H6zM9 9h6M9 13h6M9 17h4" },
  { href: "/interview-prep", label: "面试准备", icon: "M12 3a9 9 0 1 0 9 9M12 3v9l6 4" },
  { href: "/offers", label: "Offer", icon: "M3 10l9-6 9 6-9 6zM7 12v5c0 1 2 3 5 3s5-2 5-3v-5" },
  { href: "/onboarding", label: "入职计划", icon: "M4 5h16v15H4zM4 9h16M9 13l2 2 4-4" },
];
// 计划⑤：刷题导航组
const PRACTICE_NAV = [
  { href: "/practice", label: "刷题", icon: "M5 4h14v5H5zM5 13h6v7H5zM13 13h6v7h-6zM8 9.5h.01M16 9.5h.01" },
  { href: "/review", label: "错题复盘", icon: "M12 3a9 9 0 1 0 9 9M12 3v9l-5 3" },
];
const ADMIN = { href: "/admin", label: "管理后台", icon: "M12 3 3 7v5c0 4 4 8 9 10 5-2 9-6 9-10V7zM8 12l3 3 5-6" };
```

再将组件内的：

```tsx
  const focused = pathname === "/live";
  const current = pathname.startsWith("/report/") ? "/home" : pathname;
  const nav = user?.is_admin ? [...NAV, ADMIN] : NAV;
```

替换为：

```tsx
  const focused = pathname === "/live";
  const current = pathname.startsWith("/report/") ? "/home" : pathname;
  const allNav = [...NAV, ...CAREER_NAV, ...PRACTICE_NAV, ADMIN];
```

将侧边栏 `<nav>` 渲染块：

```tsx
          <nav id="workspace-nav" className={`workspace-nav${menuOpen ? " is-open" : ""}`} aria-label="工作区导航">
            {nav.map((item) => (
              <Link key={item.href} href={item.href} aria-current={current === item.href ? (pathname === item.href ? "page" : "location") : undefined} onClick={() => setMenuOpen(false)}>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={item.icon} /></svg>
                {item.label}
              </Link>
            ))}
          </nav>
```

替换为：

```tsx
          <nav id="workspace-nav" className={`workspace-nav${menuOpen ? " is-open" : ""}`} aria-label="工作区导航">
            {NAV.map((item) => (
              <Link key={item.href} href={item.href} aria-current={current === item.href ? (pathname === item.href ? "page" : "location") : undefined} onClick={() => setMenuOpen(false)}>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={item.icon} /></svg>
                {item.label}
              </Link>
            ))}
            <span className="workspace-nav-label">求职管道</span>
            {CAREER_NAV.map((item) => (
              <Link key={item.href} href={item.href} aria-current={current === item.href ? (pathname === item.href ? "page" : "location") : undefined} onClick={() => setMenuOpen(false)}>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={item.icon} /></svg>
                {item.label}
              </Link>
            ))}
            <span className="workspace-nav-label">刷题复盘</span>
            {PRACTICE_NAV.map((item) => (
              <Link key={item.href} href={item.href} aria-current={current === item.href ? (pathname === item.href ? "page" : "location") : undefined} onClick={() => setMenuOpen(false)}>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={item.icon} /></svg>
                {item.label}
              </Link>
            ))}
            {user?.is_admin && (
              <Link href={ADMIN.href} aria-current={current === ADMIN.href ? "page" : undefined} onClick={() => setMenuOpen(false)}>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={ADMIN.icon} /></svg>
                {ADMIN.label}
              </Link>
            )}
          </nav>
```

最后将 topbar 的位置标题：

```tsx
{focused ? <Link href="/home" className="brand"><Logo />返回工作台</Link> : <span className="workspace-location">{pathname.startsWith("/report/") ? "面试复盘" : NAV.find((item) => item.href === pathname)?.label}</span>}
```

替换为：

```tsx
{focused ? <Link href="/home" className="brand"><Logo />返回工作台</Link> : <span className="workspace-location">{pathname.startsWith("/report/") ? "面试复盘" : allNav.find((item) => item.href === pathname)?.label}</span>}
```

- [ ] **Step 3: globals.css 末尾追加导航组与通用样式**

在 `springcloud-v2/web/app/globals.css` 文件末尾追加：

```css
/* ---------- 计划⑤：导航分组与通用表单 ---------- */
.workspace-nav-label {
  color: var(--text-faint);
  font-size: 0.72rem;
  font-weight: 700;
  letter-spacing: 0.08em;
  padding: 8px 10px 2px;
}

/* AI 产出卡片（职位解析/前情提要/对比结果/简历档案共用） */
.ai-card {
  border: 1px solid var(--accent-line);
  background: var(--accent-soft);
  border-radius: var(--radius);
  padding: 14px 16px;
  margin-top: 12px;
  display: grid;
  gap: 8px;
}
.ai-card h4 { margin: 0; font-size: 0.95rem; }
.ai-card-head { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
.ai-list { margin: 0; padding-left: 18px; display: grid; gap: 4px; font-size: 0.88rem; line-height: 1.6; }
.ai-plain { margin: 0; padding: 0; list-style: none; display: grid; gap: 4px; font-size: 0.88rem; line-height: 1.6; }
.ai-chips { display: flex; flex-wrap: wrap; gap: 6px; }
.match-row { display: flex; align-items: center; gap: 10px; font-size: 0.85rem; }
.match-row b { font-size: 1.1rem; }
.match-bar { flex: 1; max-width: 220px; height: 8px; background: var(--bg-hover); border-radius: 4px; overflow: hidden; }
.match-bar i { display: block; height: 100%; background: var(--accent); }
.pre-wrap { white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.7; font-size: 0.9rem; }

/* 表单栅格（各新页面复用） */
.form-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px; margin: 10px 0; }
.form-grid label { display: grid; gap: 4px; font-size: 0.82rem; color: var(--text-dim); font-weight: 600; }
.form-grid label input, .form-grid label select, .form-grid label textarea { font-weight: 400; color: var(--text); }
.toolbar { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin: 14px 0; }
```

- [ ] **Step 4: 创建 9 个骨架页**

9 个骨架页结构一致（标题与文案不同），保证导航无 404；后续 Task 整文件替换。以 `springcloud-v2/web/app/pipeline/page.tsx` 为例：

```tsx
"use client";

import { Shell } from "../components/Shell";

export default function PipelinePage() {
  return (
    <Shell>
      <div className="page">
        <header className="page-heading"><h1>求职管道</h1></header>
        <p className="empty">功能建设中，即将上线</p>
      </div>
    </Shell>
  );
}
```

其余 8 个文件同构，仅替换标题与文案：`positions`→「职位」、`resumes`→「简历」、`interview-prep`→「面试准备」、`offers`→「Offer 对比」、`onboarding`→「入职计划」、`practice`→「刷题」、`review`→「错题复盘」；组件名依次为 `PositionsPage/ResumesPage/InterviewPrepPage/OffersPage/OnboardingPage/PracticePage/ReviewPage`。

- [ ] **Step 5: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过（0 error），路由表新增 9 条。

- [ ] **Step 6: 手工验证**

- `npm run dev`（cwd: `springcloud-v2/web`）后登录，侧边栏出现「求职管道」「刷题复盘」两个分组标签与 8 个新导航项（管理员额外看到管理后台）。
- 依次点击 9 个新导航项，全部渲染"功能建设中，即将上线"空态，无控制台报错。
- 顶部面包屑文字随页面切换（如进入 /positions 显示"职位"）。
- 退出登录后访问 /pipeline 被重定向到 /login（Shell 既有守卫生效）。

- [ ] **Step 7: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 新增 career/question 共享类型库与九个页面路由骨架"
```

---

### Task 2: 职位页 app/positions（公司字典 + 职位 CRUD + JD 解析渲染）

**Files:**
- Modify: `springcloud-v2/web/app/positions/page.tsx`（整文件替换骨架）
- Modify: `springcloud-v2/web/app/globals.css`（末尾追加）

**Interfaces:**
- Consumes（Consumes 汇总第 1/2 节）:
  - `GET/POST /career/companies`、`DELETE /career/companies/{id}`（409 提示）
  - `GET/POST /career/positions`、`GET/PATCH/DELETE /career/positions/{id}`
  - `POST /career/positions/{id}/analyze?requestId=` → `{generated,analysis,error}`
  - `PositionView.analysis` 渲染严格按计划② §2.2 schema。

- [ ] **Step 1: 整文件替换 positions/page.tsx**

创建 `springcloud-v2/web/app/positions/page.tsx`：

```tsx
"use client";

import { useCallback, useEffect, useState } from "react";
import { asRecord, del, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  CompanyView, PositionAnalysis, PositionView,
  normalizeCompanies, normalizePositions,
  newRequestId, strOf, isoTime,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const emptyPositionForm = { companyId: "", title: "", sourceUrl: "", jdText: "" };
const emptyCompanyForm = { name: "", industry: "", size: "", website: "", notes: "" };

/** JD 解析结果（计划② §2.2），字段缺失即隐藏 */
function PositionAnalysisCard({ analysis }: { analysis: PositionAnalysis }) {
  const salaryText = [analysis.salaryClues?.range, analysis.salaryClues?.months, analysis.salaryClues?.note]
    .filter(Boolean).join(" · ");
  return (
    <div className="ai-card">
      <div className="ai-card-head">
        <h4>JD 解析{analysis.positionTitle ? ` · ${analysis.positionTitle}` : ""}</h4>
        {analysis.matchScore !== null && (
          <div className="match-row">
            <span>简历匹配度</span>
            <span className="match-bar"><i style={{ width: `${Math.min(100, Math.max(0, analysis.matchScore))}%` }} /></span>
            <b>{analysis.matchScore}</b>
          </div>
        )}
      </div>
      {analysis.summary && <p className="hint">{analysis.summary}</p>}
      {salaryText && <p className="hint">薪资线索：{salaryText}</p>}
      {analysis.responsibilities.length > 0 && (
        <>
          <h4>岗位职责</h4>
          <ul className="ai-list">{analysis.responsibilities.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
      {analysis.requirements.length > 0 && (
        <>
          <h4>任职要求</h4>
          <ul className="ai-list">
            {analysis.requirements.map((item, i) => (
              <li key={i}>{item.text} <span className={`badge ${item.priority === "必须" ? "red" : ""}`}>{item.priority}</span></li>
            ))}
          </ul>
        </>
      )}
      {analysis.techStack.length > 0 && (
        <>
          <h4>技术栈</h4>
          <div className="ai-chips">
            {analysis.techStack.map((item, i) => (
              <span className={`badge ${item.mustHave ? "green" : ""}`} key={i}>{item.name}{item.mustHave ? "（必须）" : ""}</span>
            ))}
          </div>
        </>
      )}
      {analysis.focusPoints.length > 0 && (
        <>
          <h4>面试考察点</h4>
          <ul className="ai-list">{analysis.focusPoints.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
      {analysis.gaps.length > 0 && (
        <>
          <h4>差距清单</h4>
          <ul className="ai-list">
            {analysis.gaps.map((item, i) => (
              <li key={i}>
                {item.requirement}
                <span className={`badge ${item.status === "满足" ? "green" : item.status === "部分满足" ? "amber" : "red"}`} style={{ marginLeft: 6 }}>{item.status}</span>
                {item.suggestion && <div className="hint">建议：{item.suggestion}</div>}
              </li>
            ))}
          </ul>
        </>
      )}
    </div>
  );
}

function PositionsContent() {
  const [companies, setCompanies] = useState<CompanyView[] | null>(null);
  const [positions, setPositions] = useState<PositionView[] | null>(null);
  const [expandedId, setExpandedId] = useState("");
  const [analyzingId, setAnalyzingId] = useState("");
  const [form, setForm] = useState(emptyPositionForm);
  const [creating, setCreating] = useState(false);
  const [companyForm, setCompanyForm] = useState(emptyCompanyForm);
  const [addingCompany, setAddingCompany] = useState(false);

  const load = useCallback(() => {
    get<unknown>("/career/companies")
      .then((raw) => setCompanies(normalizeCompanies(raw)))
      .catch((e) => showToast((e as Error).message, true));
    get<unknown>("/career/positions")
      .then((raw) => setPositions(normalizePositions(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, []);
  useEffect(load, [load]);

  async function addCompany() {
    if (!companyForm.name.trim()) { showToast("公司名称必填", true); return; }
    setAddingCompany(true);
    try {
      await post("/career/companies", {
        name: companyForm.name.trim(),
        industry: companyForm.industry.trim() || undefined,
        size: companyForm.size.trim() || undefined,
        website: companyForm.website.trim() || undefined,
        notes: companyForm.notes.trim() || undefined,
      });
      showToast("公司已添加");
      setCompanyForm(emptyCompanyForm);
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setAddingCompany(false);
    }
  }

  async function removeCompany(company: CompanyView) {
    if (!window.confirm(`确定删除公司「${company.name}」？有关联申请时会被拒绝`)) return;
    try {
      await del(`/career/companies/${company.id}`);
      showToast("公司已删除");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function createPosition() {
    if (!form.title.trim()) { showToast("职位名称必填", true); return; }
    setCreating(true);
    try {
      await post("/career/positions", {
        companyId: form.companyId || undefined,
        title: form.title.trim(),
        sourceUrl: form.sourceUrl.trim() || undefined,
        jdText: form.jdText.trim() || undefined,
      });
      showToast("职位已创建，可点击「AI 解析」生成 JD 分析");
      setForm(emptyPositionForm);
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setCreating(false);
    }
  }

  async function analyze(p: PositionView) {
    setAnalyzingId(p.id);
    try {
      const raw = await post<unknown>(`/career/positions/${p.id}/analyze?requestId=${newRequestId()}`);
      const body = asRecord(raw);
      if (body.generated === true) {
        showToast("JD 解析完成");
      } else {
        showToast(strOf(body.error, "AI 服务暂不可用，可稍后重试"), true);
      }
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setAnalyzingId("");
    }
  }

  async function toggleStatus(p: PositionView) {
    const next = p.status === "OPEN" ? "CLOSED" : "OPEN";
    try {
      await patch(`/career/positions/${p.id}`, { status: next });
      showToast(next === "OPEN" ? "职位已开启" : "职位已关闭");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function removePosition(p: PositionView) {
    if (!window.confirm(`确定删除职位「${p.title}」？有关联申请时会被拒绝`)) return;
    try {
      await del(`/career/positions/${p.id}`);
      showToast("职位已删除");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>职位</h1>
        <p className="hint">维护公司字典与目标职位，粘贴 JD 交给 AI 解析职责、技术栈、考察点与匹配度。</p>
      </header>

      <section className="card" style={{ padding: 16 }}>
        <div className="section-title" style={{ marginTop: 0 }}>公司字典</div>
        {(companies ?? []).map((company) => (
          <div className="list-item" key={company.id}>
            <div>
              <div className="t">{company.name}</div>
              <div className="meta">{[company.industry, company.size, company.website].filter(Boolean).join(" · ") || "—"}</div>
            </div>
            <button className="ghost btn-sm" onClick={() => removeCompany(company)}>删除</button>
          </div>
        ))}
        {companies !== null && companies.length === 0 && <p className="hint">还没有公司，先添加目标公司</p>}
        {companies === null && <p className="hint">正在加载公司…</p>}
        <div className="form-grid">
          <label>公司名称 *<input value={companyForm.name} onChange={(e) => setCompanyForm({ ...companyForm, name: e.target.value })} placeholder="如：字节跳动" /></label>
          <label>行业<input value={companyForm.industry} onChange={(e) => setCompanyForm({ ...companyForm, industry: e.target.value })} placeholder="如：互联网" /></label>
          <label>规模<input value={companyForm.size} onChange={(e) => setCompanyForm({ ...companyForm, size: e.target.value })} placeholder="如：1000-5000 人" /></label>
          <label>官网<input value={companyForm.website} onChange={(e) => setCompanyForm({ ...companyForm, website: e.target.value })} placeholder="https://" /></label>
          <label style={{ gridColumn: "1 / -1" }}>备注<input value={companyForm.notes} onChange={(e) => setCompanyForm({ ...companyForm, notes: e.target.value })} placeholder="业务方向、内推渠道等" /></label>
        </div>
        <button onClick={addCompany} disabled={addingCompany}>{addingCompany ? "添加中…" : "添加公司"}</button>
      </section>

      <section className="card" style={{ padding: 16, marginTop: 14 }}>
        <div className="section-title" style={{ marginTop: 0 }}>新建职位</div>
        <div className="form-grid">
          <label>所属公司<select value={form.companyId} onChange={(e) => setForm({ ...form, companyId: e.target.value })}>
            <option value="">不关联公司</option>
            {(companies ?? []).map((company) => <option key={company.id} value={company.id}>{company.name}</option>)}
          </select></label>
          <label>职位名称 *<input value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} placeholder="如：Java 后端工程师" /></label>
          <label>来源链接<input value={form.sourceUrl} onChange={(e) => setForm({ ...form, sourceUrl: e.target.value })} placeholder="招聘页 URL（可选）" /></label>
        </div>
        <label className="hint" style={{ display: "grid", gap: 4 }}>
          JD 原文（粘贴完整 JD 可获得匹配度与差距清单）
          <textarea className="pre-wrap" rows={6} value={form.jdText} onChange={(e) => setForm({ ...form, jdText: e.target.value })} placeholder="岗位职责、任职要求、薪资范围…" />
        </label>
        <div style={{ marginTop: 10 }}>
          <button onClick={createPosition} disabled={creating}>{creating ? "创建中…" : "创建职位"}</button>
        </div>
      </section>

      <div className="section-head">
        <h2 className="section-title">职位列表</h2>
        <p className="hint">点击卡片展开 JD 与解析结果。</p>
      </div>
      {positions === null && <p className="hint" role="status">正在加载职位…</p>}
      {positions !== null && positions.length === 0 && <p className="empty" role="status">还没有职位，先创建一个</p>}
      {(positions ?? []).map((p) => {
        const company = (companies ?? []).find((c) => c.id === p.companyId);
        const expanded = expandedId === p.id;
        return (
          <article className="card" key={p.id} style={{ padding: 16, marginTop: 12 }}>
            <div style={{ display: "flex", justifyContent: "space-between", gap: 10, flexWrap: "wrap", alignItems: "center" }}>
              <div style={{ cursor: "pointer", flex: 1, minWidth: 0 }} onClick={() => setExpandedId(expanded ? "" : p.id)}>
                <strong>{p.title}</strong>
                <div className="meta">{company?.name || "未关联公司"} · {p.status === "OPEN" ? "跟进中" : "已关闭"} · 创建于 {isoTime(p.createdAt)}</div>
              </div>
              <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
                <button className="btn-sm" onClick={() => analyze(p)} disabled={analyzingId === p.id}>
                  {analyzingId === p.id ? "解析中…" : p.analysis ? "重新解析" : "AI 解析"}
                </button>
                <button className="ghost btn-sm" onClick={() => toggleStatus(p)}>{p.status === "OPEN" ? "关闭职位" : "重新开启"}</button>
                <button className="ghost btn-sm" onClick={() => removePosition(p)}>删除</button>
              </div>
            </div>
            {expanded && (
              <>
                {p.sourceUrl && <p className="hint" style={{ marginTop: 8 }}>来源：<a href={p.sourceUrl} target="_blank" rel="noreferrer">{p.sourceUrl}</a></p>}
                {p.jdText ? <p className="pre-wrap" style={{ marginTop: 8 }}>{p.jdText}</p> : <p className="hint" style={{ marginTop: 8 }}>未填写 JD，粘贴后可重新解析</p>}
                {p.analysis
                  ? <PositionAnalysisCard analysis={p.analysis} />
                  : <p className="hint" style={{ marginTop: 8 }}>尚未解析或解析失败，点击「AI 解析」重试（失败不扣费）</p>}
              </>
            )}
          </article>
        );
      })}
    </div>
  );
}

export default function PositionsPage() {
  return (
    <Shell>
      <PositionsContent />
    </Shell>
  );
}
```

- [ ] **Step 2: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 3: 手工验证**（需 career-service 已实现并启动）

- 创建公司「测试公司」→ 列表出现；创建职位「Java 后端」关联该公司 → 列表出现。
- 粘贴一段真实 JD 创建职位 → 点「AI 解析」→ 卡片展开出现解析结果：匹配度进度条、岗位职责/任职要求（必须=红徽章）/技术栈（必须=绿徽章）/考察点/差距清单（满足=绿、部分满足=amber、缺失=红）逐项渲染。
- 无 AI key 场景：点「AI 解析」toast 显示降级文案，页面无崩溃，可再次点击重试。
- 删除有关联申请的公司 → toast 显示后端 409 文案；删除无引用公司成功。
- 关闭职位 → 徽章变「已关闭」；重新开启恢复。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 职位页公司字典与JD解析渲染"
```

---

### Task 3: 简历页 app/resumes（多版本上传 + 解析进度轮询 + 档案渲染 + 重解析）

**Files:**
- Modify: `springcloud-v2/web/app/resumes/page.tsx`（整文件替换骨架）

**Interfaces:**
- Consumes（Consumes 汇总第 1/2 节）:
  - `POST /career/resumes`（multipart：`file` + `requestId` 表单字段）→ `ResumeView`
  - `GET /career/resumes` → `List<ResumeView>`（多版本）
  - `GET /career/resumes/{id}`（轮询用）、`DELETE /career/resumes/{id}`（409 `RESUME_IN_USE`）
  - `GET /career/resumes/{id}/file`（二进制，经 `authFetch` 下载）
  - `POST /career/resumes/{id}/analyze?requestId=` → `{generated,profile,error}`
  - `ResumeView.profile` 渲染严格按计划② §2.1 schema。

- [ ] **Step 1: 整文件替换 resumes/page.tsx**

创建 `springcloud-v2/web/app/resumes/page.tsx`：

```tsx
"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { asRecord, authFetch, del, get, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  ResumeProfile, ResumeView, normalizeResumes,
  newRequestId, isoTime,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

/** 简历档案（计划② §2.1），字段缺失即隐藏 */
function ResumeProfileCard({ profile }: { profile: ResumeProfile }) {
  return (
    <div className="ai-card">
      {profile.summary && <p className="hint">{profile.summary}</p>}
      {profile.education.length > 0 && (
        <>
          <h4>教育经历</h4>
          <ul className="ai-plain">
            {profile.education.map((item, i) => (
              <li key={i}>{[item.school, item.major, item.degree, [item.start, item.end].filter(Boolean).join(" ~ ")].filter(Boolean).join(" · ")}</li>
            ))}
          </ul>
        </>
      )}
      {profile.experiences.length > 0 && (
        <>
          <h4>工作经历</h4>
          <ul className="ai-plain">
            {profile.experiences.map((item, i) => (
              <li key={i}>
                <strong>{[item.company, item.title].filter(Boolean).join(" · ")}</strong>
                <span className="hint" style={{ marginLeft: 6 }}>{[item.start, item.end].filter(Boolean).join(" ~ ")}</span>
                {item.highlights.length > 0 && <ul className="ai-list">{item.highlights.map((h, j) => <li key={j}>{h}</li>)}</ul>}
              </li>
            ))}
          </ul>
        </>
      )}
      {profile.projects.length > 0 && (
        <>
          <h4>项目经历</h4>
          <ul className="ai-plain">
            {profile.projects.map((item, i) => (
              <li key={i}>
                <strong>{[item.name, item.role].filter(Boolean).join(" · ")}</strong>
                {item.description && <div className="hint">{item.description}</div>}
                {item.techStack.length > 0 && (
                  <div className="ai-chips" style={{ marginTop: 4 }}>{item.techStack.map((t, j) => <span className="badge" key={j}>{t}</span>)}</div>
                )}
                {item.metrics.length > 0 && <ul className="ai-list">{item.metrics.map((m, j) => <li key={j}>{m}</li>)}</ul>}
              </li>
            ))}
          </ul>
        </>
      )}
      {profile.skills.length > 0 && (
        <>
          <h4>技能</h4>
          <ul className="ai-plain">
            {profile.skills.map((item, i) => (
              <li key={i}>{item.name} <span className={`badge ${item.level === "精通" ? "green" : item.level === "熟练" ? "amber" : ""}`}>{item.level}</span>
                {item.evidence && <span className="hint" style={{ marginLeft: 6 }}>{item.evidence}</span>}
              </li>
            ))}
          </ul>
        </>
      )}
      {profile.highlights.length > 0 && (
        <>
          <h4>亮点</h4>
          <ul className="ai-list">{profile.highlights.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
      {profile.riskPoints.length > 0 && (
        <>
          <h4>风险点（面试可能被追问）</h4>
          <ul className="ai-list" style={{ color: "var(--red)" }}>{profile.riskPoints.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
    </div>
  );
}

function ResumesContent() {
  const [resumes, setResumes] = useState<ResumeView[] | null>(null);
  const [uploading, setUploading] = useState(false);
  const [analyzingId, setAnalyzingId] = useState("");
  const [expandedId, setExpandedId] = useState("");
  const fileRef = useRef<HTMLInputElement>(null);

  const load = useCallback(() => {
    get<unknown>("/career/resumes")
      .then((raw) => setResumes(normalizeResumes(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, []);
  useEffect(load, [load]);

  // 解析异步进行：存在 PROCESSING 版本时每 3 秒轮询刷新
  useEffect(() => {
    if (!(resumes ?? []).some((r) => r.status === "PROCESSING")) return;
    const timer = window.setInterval(load, 3000);
    return () => window.clearInterval(timer);
  }, [resumes, load]);

  async function upload() {
    const file = fileRef.current?.files?.[0];
    if (!file) { showToast("请先选择简历文件", true); return; }
    setUploading(true);
    const form = new FormData();
    form.append("file", file);
    form.append("requestId", newRequestId());
    try {
      const raw = await post<unknown>("/career/resumes", form);
      const status = strOf(asRecord(raw).status, "PROCESSING");
      showToast(status === "PROCESSING" ? "已上传，AI 解析中…" : "上传完成");
      if (fileRef.current) fileRef.current.value = "";
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setUploading(false);
    }
  }

  async function reanalyze(r: ResumeView) {
    setAnalyzingId(r.id);
    try {
      const raw = await post<unknown>(`/career/resumes/${r.id}/analyze?requestId=${newRequestId()}`);
      const body = asRecord(raw);
      if (body.generated === true) {
        showToast("AI 档案已更新");
      } else {
        showToast(strOf(body.error, "AI 服务暂不可用，可稍后重试"), true);
      }
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setAnalyzingId("");
    }
  }

  async function download(r: ResumeView) {
    try {
      const res = await authFetch(`/career/resumes/${r.id}/file`);
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = r.filename || `resume-v${r.version}`;
      a.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function removeResume(r: ResumeView) {
    if (!window.confirm(`确定删除「${r.filename}」（v${r.version}）？有关联申请时会被拒绝`)) return;
    try {
      await del(`/career/resumes/${r.id}`);
      showToast("简历已删除");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>简历</h1>
        <p className="hint">上传简历（支持 txt、md、pdf、docx，10MB 以内），同一文件可多次上传形成多版本；AI 生成结构化档案，解析失败可重试。</p>
      </header>

      <div className="toolbar">
        <input type="file" accept=".txt,.md,.pdf,.docx" ref={fileRef} style={{ maxWidth: 320 }} />
        <button onClick={upload} disabled={uploading}>{uploading ? "上传中…" : "上传并解析"}</button>
      </div>

      {resumes === null && <p className="hint" role="status">正在加载简历…</p>}
      {resumes !== null && resumes.length === 0 && <p className="empty" role="status">还没有简历，上传第一份</p>}
      {(resumes ?? []).map((r) => {
        const expanded = expandedId === r.id;
        const badge = r.status === "READY" ? "green" : r.status === "FAILED" ? "red" : "amber";
        const statusText = r.status === "READY" ? "已就绪" : r.status === "FAILED" ? "解析失败" : "解析中";
        return (
          <article className="card" key={r.id} style={{ padding: 16, marginTop: 12 }}>
            <div style={{ display: "flex", justifyContent: "space-between", gap: 10, flexWrap: "wrap", alignItems: "center" }}>
              <div style={{ cursor: "pointer", flex: 1, minWidth: 0 }} onClick={() => setExpandedId(expanded ? "" : r.id)}>
                <strong>{r.filename}</strong>
                <span className="badge" style={{ marginLeft: 8 }}>v{r.version}</span>
                <div className="meta">
                  {r.fileType.toUpperCase()} · 上传于 {isoTime(r.createdAt)}
                  {r.error && <span style={{ color: "var(--red)" }}> · {r.error}</span>}
                </div>
              </div>
              <div style={{ display: "flex", gap: 6, alignItems: "center", flexWrap: "wrap" }}>
                <span className={`badge ${badge}`}>{statusText}</span>
                <button className="ghost btn-sm" onClick={() => download(r)}>下载</button>
                <button className="btn-sm" onClick={() => reanalyze(r)} disabled={analyzingId === r.id || r.status === "PROCESSING"}>
                  {analyzingId === r.id ? "解析中…" : r.profile ? "重新解析" : "解析档案"}
                </button>
                <button className="ghost btn-sm" onClick={() => removeResume(r)}>删除</button>
              </div>
            </div>
            {expanded && (
              r.profile
                ? <ResumeProfileCard profile={r.profile} />
                : <p className="hint" style={{ marginTop: 8 }}>
                    {r.status === "PROCESSING" ? "AI 正在解析，稍后自动刷新" : "暂无 AI 档案，可点击「解析档案」重试（失败不扣费或已退款）"}
                  </p>
            )}
          </article>
        );
      })}
    </div>
  );
}

export default function ResumesPage() {
  return (
    <Shell>
      <ResumesContent />
    </Shell>
  );
}
```

- [ ] **Step 2: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 3: 手工验证**（需 career-service 已实现并启动）

- 上传 txt 简历 → 列表出现 v1 且徽章「解析中」；存在 PROCESSING 时列表每 3 秒自动刷新，READY 后徽章变绿。
- 展开卡片：档案按 §2.1 渲染（教育/经历/项目/技能带等级徽章/亮点/风险点红色段落）；无 AI key 时显示"暂无 AI 档案，可点击解析档案重试"。
- 同文件再传一次 → v2 出现；「下载」保存的文件名与原文件一致。
- 删除未关联申请的简历成功；被申请引用时 toast 显示 409 文案「简历使用中」类信息。
- FAILED 版本点「解析档案」→ 重新扣 1 次 resumeParse 配额并重试（后端幂等）。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 简历页多版本上传解析进度与档案渲染"
```

---

### Task 4: 管道看板 app/pipeline（七列看板 + 按钮流转 + 申请详情）

**Files:**
- Modify: `springcloud-v2/web/app/pipeline/page.tsx`（整文件替换骨架）
- Modify: `springcloud-v2/web/app/globals.css`（末尾追加）

**Interfaces:**
- Consumes（Consumes 汇总第 1 节）:
  - `GET /career/applications`（updatedAt 倒序）、`GET/POST /career/applications`、`PATCH/DELETE /career/applications/{id}`
  - `GET /career/applications/{id}/rounds` → `List<RoundView>`、`GET /career/applications/{id}/offers` → `List<OfferView>`（详情面板）
  - `GET /career/companies|positions|resumes`（卡片名称 join 与新建申请下拉）
  - 非法流转 409 `ILLEGAL_TRANSITION`（前端只渲染 `nextStatuses` 合法目标规避）；删除申请级联软删轮次/Offer 并解除面试关联（后端行为，前端 confirm 提示）。

- [ ] **Step 1: 整文件替换 pipeline/page.tsx**

创建 `springcloud-v2/web/app/pipeline/page.tsx`：

```tsx
"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { del, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  APP_STATUS_LABEL, APP_STATUS_TONE, APP_STATUSES, ApplicationStatus,
  ApplicationView, CompanyView, OfferView, PositionView, ResumeView, RoundView,
  normalizeApplications, normalizeCompanies, normalizeOffers, normalizePositions,
  normalizeResumes, normalizeRounds, nextStatuses, isoTime,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const emptyForm = { companyId: "", positionId: "", resumeId: "", expectedSalary: "", notes: "" };

function PipelineContent() {
  const [apps, setApps] = useState<ApplicationView[] | null>(null);
  const [companies, setCompanies] = useState<CompanyView[]>([]);
  const [positions, setPositions] = useState<PositionView[]>([]);
  const [resumes, setResumes] = useState<ResumeView[]>([]);
  const [detailId, setDetailId] = useState("");
  const [detailRounds, setDetailRounds] = useState<RoundView[]>([]);
  const [detailOffers, setDetailOffers] = useState<OfferView[]>([]);
  const [notesDraft, setNotesDraft] = useState("");
  const [movingId, setMovingId] = useState("");
  const [form, setForm] = useState(emptyForm);
  const [creating, setCreating] = useState(false);

  const load = useCallback(() => {
    get<unknown>("/career/applications")
      .then((raw) => setApps(normalizeApplications(raw)))
      .catch((e) => showToast((e as Error).message, true));
    get<unknown>("/career/companies").then((raw) => setCompanies(normalizeCompanies(raw))).catch(() => {});
    get<unknown>("/career/positions").then((raw) => setPositions(normalizePositions(raw))).catch(() => {});
    get<unknown>("/career/resumes").then((raw) => setResumes(normalizeResumes(raw))).catch(() => {});
  }, []);
  useEffect(load, [load]);

  // 详情面板：轮次 + Offer + 笔记草稿
  useEffect(() => {
    if (!detailId) { setDetailRounds([]); setDetailOffers([]); return; }
    get<unknown>(`/career/applications/${detailId}/rounds`)
      .then((raw) => setDetailRounds(normalizeRounds(raw)))
      .catch(() => setDetailRounds([]));
    get<unknown>(`/career/applications/${detailId}/offers`)
      .then((raw) => setDetailOffers(normalizeOffers(raw)))
      .catch(() => setDetailOffers([]));
    const current = (apps ?? []).find((a) => a.id === detailId);
    setNotesDraft(current?.notes ?? "");
  }, [detailId, apps]);

  const companyNames = new Map(companies.map((c) => [c.id, c.name]));
  const positionTitles = new Map(positions.map((p) => [p.id, p.title]));

  async function create() {
    if (!form.companyId || !form.positionId) { showToast("公司与职位必选", true); return; }
    setCreating(true);
    try {
      await post("/career/applications", {
        companyId: form.companyId,
        positionId: form.positionId,
        resumeId: form.resumeId || undefined,
        expectedSalary: form.expectedSalary.trim() || undefined,
        notes: form.notes.trim() || undefined,
      });
      showToast("申请已创建（意向）");
      setForm(emptyForm);
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setCreating(false);
    }
  }

  async function transition(a: ApplicationView, target: ApplicationStatus) {
    setMovingId(a.id);
    try {
      await patch(`/career/applications/${a.id}`, { status: target });
      showToast(`已流转为「${APP_STATUS_LABEL[target]}」`);
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setMovingId("");
    }
  }

  async function saveNotes(a: ApplicationView) {
    try {
      await patch(`/career/applications/${a.id}`, { notes: notesDraft });
      showToast("备注已保存");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function removeApp(a: ApplicationView) {
    if (!window.confirm(`确定删除申请「${positionTitles.get(a.positionId) || "未知职位"}」？其轮次与 Offer 将一并删除，已关联的面试记录保留但解除关联`)) return;
    try {
      await del(`/career/applications/${a.id}`);
      showToast("申请已删除");
      setDetailId("");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  const detail = (apps ?? []).find((a) => a.id === detailId) ?? null;

  return (
    <div className="page" style={{ maxWidth: 1400 }}>
      <header className="page-heading">
        <h1>求职管道</h1>
        <p className="hint">从意向到入职的全生命周期看板。点击卡片查看轮次与 Offer 详情；按钮流转与后端状态机一致（允许向前跳级，可标记未通过/关闭）。</p>
      </header>

      <section className="card" style={{ padding: 16 }}>
        <div className="section-title" style={{ marginTop: 0 }}>新建申请</div>
        <div className="form-grid">
          <label>公司 *<select value={form.companyId} onChange={(e) => setForm({ ...form, companyId: e.target.value, positionId: "" })}>
            <option value="">选择公司</option>
            {companies.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
          </select></label>
          <label>职位 *<select value={form.positionId} onChange={(e) => setForm({ ...form, positionId: e.target.value })}>
            <option value="">选择职位</option>
            {positions.filter((p) => !form.companyId || p.companyId === form.companyId || !p.companyId)
              .map((p) => <option key={p.id} value={p.id}>{p.title}</option>)}
          </select></label>
          <label>简历<select value={form.resumeId} onChange={(e) => setForm({ ...form, resumeId: e.target.value })}>
            <option value="">暂不关联</option>
            {resumes.map((r) => <option key={r.id} value={r.id}>{r.filename}（v{r.version}）</option>)}
          </select></label>
          <label>期望薪资<input value={form.expectedSalary} onChange={(e) => setForm({ ...form, expectedSalary: e.target.value })} placeholder="如 25k-35k" /></label>
        </div>
        <label className="hint" style={{ display: "grid", gap: 4 }}>备注<input value={form.notes} onChange={(e) => setForm({ ...form, notes: e.target.value })} placeholder="内推人、投递渠道等" /></label>
        <div style={{ marginTop: 10 }}>
          <button onClick={create} disabled={creating}>{creating ? "创建中…" : "创建申请"}</button>
        </div>
      </section>

      <div className="kanban" role="list" aria-label="申请看板">
        {APP_STATUSES.map((status) => {
          const cards = (apps ?? []).filter((a) => a.status === status);
          return (
            <section className="kanban-col" key={status} role="listitem">
              <header className="kanban-col-head">
                <span>{APP_STATUS_LABEL[status]}</span>
                <b>{apps === null ? "…" : cards.length}</b>
              </header>
              {cards.map((a) => {
                const targets = nextStatuses(a.status);
                return (
                  <article className="card kanban-card" key={a.id}>
                    <div style={{ cursor: "pointer" }} onClick={() => setDetailId(detailId === a.id ? "" : a.id)}>
                      <strong>{positionTitles.get(a.positionId) || "未知职位"}</strong>
                      <small className="kanban-card-company">{companyNames.get(a.companyId) || "未知公司"}</small>
                      <div className="meta">{isoTime(a.updatedAt)}{a.expectedSalary && ` · ${a.expectedSalary}`}</div>
                      {detailId === a.id && <span className="badge green">详情见下方</span>}
                    </div>
                    {targets.length > 0 && (
                      <div className="kanban-actions" onClick={(e) => e.stopPropagation()}>
                        {targets.map((target) => (
                          <button
                            key={target}
                            className={target === "REJECTED" || target === "CLOSED" ? "ghost btn-sm" : "btn-sm"}
                            disabled={movingId === a.id}
                            onClick={() => transition(a, target)}
                          >
                            {target === "REJECTED" ? "未通过" : target === "CLOSED" ? "关闭" : `→ ${APP_STATUS_LABEL[target]}`}
                          </button>
                        ))}
                      </div>
                    )}
                  </article>
                );
              })}
              {apps !== null && cards.length === 0 && <p className="hint" style={{ textAlign: "center", margin: 0 }}>空</p>}
            </section>
          );
        })}
      </div>
      {apps === null && <p className="hint" role="status">正在加载申请…</p>}
      {apps !== null && apps.length === 0 && <p className="empty" role="status">还没有申请，从上方表单创建第一个</p>}

      {detail && (
        <section className="card" style={{ padding: 16, marginTop: 16 }} aria-label="申请详情">
          <div className="section-title" style={{ marginTop: 0 }}>
            {positionTitles.get(detail.positionId) || "未知职位"}
            <span className={`badge ${APP_STATUS_TONE[detail.status]}`} style={{ marginLeft: 8 }}>{APP_STATUS_LABEL[detail.status]}</span>
          </div>
          <p className="hint">
            {companyNames.get(detail.companyId) || "未知公司"} · 投递时间 {isoTime(detail.appliedAt)}
            {detail.expectedSalary && ` · 期望 ${detail.expectedSalary}`}
          </p>
          <div className="toolbar">
            <Link className="ghost btn-sm" href={`/interview-prep?application=${encodeURIComponent(detail.id)}`}>面试准备 ↗</Link>
            <Link className="ghost btn-sm" href={`/offers?application=${encodeURIComponent(detail.id)}`}>Offer 对比 ↗</Link>
            {detail.status === "ACCEPTED" && (
              <Link className="ghost btn-sm" href={`/onboarding?application=${encodeURIComponent(detail.id)}`}>入职计划 ↗</Link>
            )}
            <span style={{ flex: 1 }} />
            <button className="ghost btn-sm" onClick={() => removeApp(detail)}>删除申请</button>
          </div>

          <label className="hint" style={{ display: "grid", gap: 4, marginTop: 8 }}>备注
            <textarea rows={2} value={notesDraft} onChange={(e) => setNotesDraft(e.target.value)} />
          </label>
          <div style={{ marginTop: 8 }}>
            <button className="btn-sm" onClick={() => saveNotes(detail)}>保存备注</button>
          </div>

          <div className="grid-2" style={{ marginTop: 16 }}>
            <div>
              <div className="section-title" style={{ marginTop: 0 }}>轮次（{detailRounds.length}）</div>
              {detailRounds.length === 0 && <p className="hint">暂无轮次，去「面试准备」添加</p>}
              <ul className="ai-plain">
                {detailRounds.map((r) => (
                  <li key={r.id}>
                    <span className={`badge ${r.status === "PLANNED" ? "amber" : r.status === "COMPLETED" ? "green" : ""}`}>{r.status === "PLANNED" ? "待进行" : r.status === "COMPLETED" ? "已完成" : "已取消"}</span>
                    {" "}{r.roundType} · {isoTime(r.scheduledAt)}
                  </li>
                ))}
              </ul>
            </div>
            <div>
              <div className="section-title" style={{ marginTop: 0 }}>Offer（{detailOffers.length}）</div>
              {detailOffers.length === 0 && <p className="hint">暂无 Offer，去「Offer 对比」录入</p>}
              <ul className="ai-plain">
                {detailOffers.map((o) => (
                  <li key={o.id}>
                    <span className={`badge ${o.status === "RECEIVED" ? "amber" : o.status === "ACCEPTED" ? "green" : "red"}`}>{o.status}</span>
                    {" "}{[o.baseSalary, o.location].filter(Boolean).join(" · ") || "—"} · {isoTime(o.receivedAt)}
                  </li>
                ))}
              </ul>
            </div>
          </div>
        </section>
      )}
    </div>
  );
}

export default function PipelinePage() {
  return (
    <Shell>
      <PipelineContent />
    </Shell>
  );
}
```

- [ ] **Step 2: globals.css 末尾追加看板样式**

```css
/* ---------- 计划⑤：管道看板 ---------- */
.kanban {
  display: grid;
  grid-template-columns: repeat(7, minmax(196px, 1fr));
  gap: 10px;
  overflow-x: auto;
  padding-bottom: 10px;
  align-items: start;
  margin-top: 16px;
}
.kanban-col {
  background: var(--bg-hover);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 10px;
  display: grid;
  gap: 8px;
  min-height: 110px;
}
.kanban-col-head { display: flex; justify-content: space-between; align-items: center; font-weight: 700; font-size: 0.86rem; }
.kanban-card { padding: 10px 12px; display: grid; gap: 6px; }
.kanban-card-company { display: block; color: var(--text-dim); font-size: 0.8rem; margin-top: 2px; }
.kanban-actions { display: flex; flex-wrap: wrap; gap: 4px; border-top: 1px dashed var(--border); padding-top: 6px; }
@media (max-width: 1200px) {
  .kanban { grid-template-columns: repeat(7, 220px); }
}
```

- [ ] **Step 3: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 4: 手工验证**（需 career-service 已实现并启动）

- 创建申请 → 出现在「意向」列；逐个点击流转按钮 → 卡片按列移动，且只能看到合法目标（意向列出现 →已投递/→面试中/→Offer/→已接受/未通过/关闭；已接受/未通过/已关闭列卡片无流转按钮）。
- 非法流转防御：直接对 terminal 状态申请调 PATCH（可用开发者工具）→ 后端 409 toast 显示当前状态说明。
- 点击卡片 → 下方详情面板显示公司/职位/投递时间/备注编辑/轮次与 Offer 简表/三个跳转链接；「保存备注」后刷新仍在。
- 删除申请 → confirm 文案说明级联删除与面试解除关联；删除后看板与详情刷新。
- 看板横向可滚动（窗口 < 1200px 时每列固定 220px 宽）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 求职管道七列看板按钮流转与申请详情"
```

---

### Task 5: 面试准备页 app/interview-prep（轮次日程 + 前情提要 + 关联模拟面试入口）

**Files:**
- Modify: `springcloud-v2/web/app/interview-prep/page.tsx`（整文件替换骨架）

**Interfaces:**
- Consumes（Consumes 汇总第 1/2/4 节）:
  - `GET /career/applications`（选择申请；支持 `?application=` 预选，供看板/智能体跳转）
  - `GET/POST /career/applications/{id}/rounds`、`PATCH/DELETE /career/applications/{id}/rounds/{roundId}`
  - `POST /career/rounds/{roundId}/briefing?requestId=` → `{generated,briefing,error}`；`briefing` 渲染严格按计划② §2.3
  - 轮次状态机：仅 `PLANNED→COMPLETED/CANCELLED`
  - 关联模拟面试入口：跳转 `/live?application={applicationId}&round={roundId}`（live 页在 Task 12 消费这两个 query 参数并随 WS start 发送 `application_id/round_id`）

- [ ] **Step 1: 整文件替换 interview-prep/page.tsx**

创建 `springcloud-v2/web/app/interview-prep/page.tsx`：

```tsx
"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { asRecord, del, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  ApplicationView, CompanyView, PositionView, RoundBriefing, RoundView,
  normalizeApplications, normalizeCompanies, normalizePositions, normalizeRounds,
  newRequestId, localInputToIso, isoTime,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const ROUND_TYPE_SUGGESTIONS = ["WRITTEN", "TECH1", "TECH2", "CROSS", "HR", "FINAL"];
const emptyRoundForm = { roundType: "TECH1", scheduledAt: "", locationOrLink: "", notes: "" };

function RoundBriefingCard({ briefing }: { briefing: RoundBriefing }) {
  return (
    <div className="ai-card">
      <div className="ai-card-head"><h4>前情提要</h4></div>
      {briefing.summary && <p className="hint"><b>本轮重点：</b>{briefing.summary}</p>}
      {briefing.companyOverview.length > 0 && (
        <>
          <h4>公司速览</h4>
          <ul className="ai-list">{briefing.companyOverview.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
      {briefing.predictedQuestions.length > 0 && (
        <>
          <h4>高频问题预测</h4>
          <ul className="ai-plain">
            {briefing.predictedQuestions.map((item, i) => (
              <li key={i}>
                <span className="badge">{item.source}</span> {item.question}
                {item.tip && <div className="hint">要点：{item.tip}</div>}
              </li>
            ))}
          </ul>
        </>
      )}
      {briefing.selfIntroPoints.length > 0 && (
        <>
          <h4>自我介绍要点</h4>
          <ol className="ai-list">{briefing.selfIntroPoints.map((item, i) => <li key={i}>{item}</li>)}</ol>
        </>
      )}
      {briefing.weaknessMitigation.length > 0 && (
        <>
          <h4>弱化策略</h4>
          <ul className="ai-plain">
            {briefing.weaknessMitigation.map((item, i) => (
              <li key={i}>{item.weakness} → {item.strategy}</li>
            ))}
          </ul>
        </>
      )}
      {briefing.questionsToAsk.length > 0 && (
        <>
          <h4>反问建议</h4>
          <ul className="ai-list">{briefing.questionsToAsk.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
    </div>
  );
}

function InterviewPrepContent() {
  const router = useRouter();
  const [apps, setApps] = useState<ApplicationView[]>([]);
  const [companies, setCompanies] = useState<CompanyView[]>([]);
  const [positions, setPositions] = useState<PositionView[]>([]);
  const [appId, setAppId] = useState("");
  const [rounds, setRounds] = useState<RoundView[] | null>(null);
  const [roundForm, setRoundForm] = useState(emptyRoundForm);
  const [creating, setCreating] = useState(false);
  const [briefingId, setBriefingId] = useState("");
  const [expandedId, setExpandedId] = useState("");

  // 支持从看板/智能体带 ?application= 跳入
  useEffect(() => {
    const id = new URLSearchParams(window.location.search).get("application") || "";
    if (id) setAppId(id);
  }, []);

  const loadApps = useCallback(() => {
    get<unknown>("/career/applications").then((raw) => setApps(normalizeApplications(raw))).catch((e) => showToast((e as Error).message, true));
    get<unknown>("/career/companies").then((raw) => setCompanies(normalizeCompanies(raw))).catch(() => {});
    get<unknown>("/career/positions").then((raw) => setPositions(normalizePositions(raw))).catch(() => {});
  }, []);
  useEffect(loadApps, [loadApps]);

  // 预选的申请不存在（已删除/他人资源）时清空
  useEffect(() => {
    if (apps.length && appId && !apps.some((a) => a.id === appId)) setAppId("");
  }, [apps, appId]);

  const loadRounds = useCallback(() => {
    if (!appId) { setRounds(null); return; }
    get<unknown>(`/career/applications/${appId}/rounds`)
      .then((raw) => setRounds(normalizeRounds(raw).sort((a, b) => a.scheduledAt - b.scheduledAt)))
      .catch((e) => showToast((e as Error).message, true));
  }, [appId]);
  useEffect(loadRounds, [loadRounds]);

  const companyNames = new Map(companies.map((c) => [c.id, c.name]));
  const positionTitles = new Map(positions.map((p) => [p.id, p.title]));

  async function createRound() {
    if (!appId) { showToast("请先选择申请", true); return; }
    if (!roundForm.roundType.trim()) { showToast("轮次类型必填", true); return; }
    setCreating(true);
    try {
      await post(`/career/applications/${appId}/rounds`, {
        roundType: roundForm.roundType.trim(),
        scheduledAt: localInputToIso(roundForm.scheduledAt),
        locationOrLink: roundForm.locationOrLink.trim() || undefined,
        notes: roundForm.notes.trim() || undefined,
      });
      showToast("轮次已创建");
      setRoundForm(emptyRoundForm);
      loadRounds();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setCreating(false);
    }
  }

  async function changeStatus(r: RoundView, status: "COMPLETED" | "CANCELLED") {
    try {
      await patch(`/career/applications/${appId}/rounds/${r.id}`, { status });
      showToast(status === "COMPLETED" ? "轮次已完成" : "轮次已取消");
      loadRounds();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function removeRound(r: RoundView) {
    if (!window.confirm(`确定删除轮次「${r.roundType}」？`)) return;
    try {
      await del(`/career/applications/${appId}/rounds/${r.id}`);
      showToast("轮次已删除");
      loadRounds();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function generateBriefing(r: RoundView) {
    setBriefingId(r.id);
    try {
      const raw = await post<unknown>(`/career/rounds/${r.id}/briefing?requestId=${newRequestId()}`);
      const body = asRecord(raw);
      if (body.generated === true) {
        showToast("前情提要已生成");
        setExpandedId(r.id);
      } else {
        showToast(strOf(body.error, "AI 服务暂不可用，可稍后重试"), true);
      }
      loadRounds();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setBriefingId("");
    }
  }

  function startMock(r: RoundView) {
    router.push(`/live?application=${encodeURIComponent(appId)}&round=${encodeURIComponent(r.id)}`);
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>面试准备</h1>
        <p className="hint">记录每轮笔试/面试日程，轮次前生成前情提要（公司速览/高频问题/自我介绍/弱化策略/反问建议），也可直接发起关联该轮次的模拟面试。</p>
      </header>

      <div className="toolbar">
        <label className="hint" style={{ display: "grid", gap: 4, minWidth: 320 }}>
          选择申请
          <select value={appId} onChange={(e) => setAppId(e.target.value)}>
            <option value="">选择要准备的申请</option>
            {apps.map((a) => (
              <option key={a.id} value={a.id}>
                {companyNames.get(a.companyId) || "未知公司"} · {positionTitles.get(a.positionId) || "未知职位"}（{a.status}）
              </option>
            ))}
          </select>
        </label>
        <Link className="ghost btn-sm" href="/pipeline">去管道看板</Link>
      </div>

      {appId && (
        <section className="card" style={{ padding: 16 }}>
          <div className="section-title" style={{ marginTop: 0 }}>新建轮次</div>
          <div className="form-grid">
            <label>轮次类型 *<input list="round-types" value={roundForm.roundType} onChange={(e) => setRoundForm({ ...roundForm, roundType: e.target.value })} placeholder="选择或自由输入" />
              <datalist id="round-types">
                {ROUND_TYPE_SUGGESTIONS.map((t) => <option key={t} value={t} />)}
              </datalist>
            </label>
            <label>日程时间<input type="datetime-local" value={roundForm.scheduledAt} onChange={(e) => setRoundForm({ ...roundForm, scheduledAt: e.target.value })} /></label>
            <label>地点 / 会议链接<input value={roundForm.locationOrLink} onChange={(e) => setRoundForm({ ...roundForm, locationOrLink: e.target.value })} placeholder="会议室或腾讯会议链接" /></label>
            <label style={{ gridColumn: "1 / -1" }}>备注<input value={roundForm.notes} onChange={(e) => setRoundForm({ ...roundForm, notes: e.target.value })} placeholder="面试官背景、注意事项" /></label>
          </div>
          <button onClick={createRound} disabled={creating}>{creating ? "创建中…" : "创建轮次"}</button>
        </section>
      )}

      <div className="section-head">
        <h2 className="section-title">轮次日程</h2>
        <p className="hint">{appId ? "按日程时间升序。" : "先选择一个申请。"}</p>
      </div>
      {!appId && <p className="empty" role="status">请先在上方选择申请</p>}
      {appId && rounds === null && <p className="hint" role="status">正在加载轮次…</p>}
      {appId && rounds !== null && rounds.length === 0 && <p className="empty" role="status">还没有轮次，先创建一个</p>}
      {(rounds ?? []).map((r) => {
        const expanded = expandedId === r.id;
        return (
          <article className="card" key={r.id} style={{ padding: 16, marginTop: 12 }}>
            <div style={{ display: "flex", justifyContent: "space-between", gap: 10, flexWrap: "wrap", alignItems: "center" }}>
              <div style={{ cursor: "pointer", flex: 1, minWidth: 0 }} onClick={() => setExpandedId(expanded ? "" : r.id)}>
                <strong>{r.roundType}</strong>
                <span className={`badge ${r.status === "PLANNED" ? "amber" : r.status === "COMPLETED" ? "green" : ""}`} style={{ marginLeft: 8 }}>
                  {r.status === "PLANNED" ? "待进行" : r.status === "COMPLETED" ? "已完成" : "已取消"}
                </span>
                <div className="meta">{r.scheduledAt ? isoTime(r.scheduledAt) : "未定日程"}{r.locationOrLink && ` · ${r.locationOrLink}`}{r.notes && ` · ${r.notes}`}</div>
              </div>
              <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
                {r.status === "PLANNED" && (
                  <>
                    <button className="btn-sm" onClick={() => startMock(r)}>关联模拟面试</button>
                    <button className="ghost btn-sm" onClick={() => changeStatus(r, "COMPLETED")}>标记完成</button>
                    <button className="ghost btn-sm" onClick={() => changeStatus(r, "CANCELLED")}>取消</button>
                  </>
                )}
                <button className="btn-sm" onClick={() => generateBriefing(r)} disabled={briefingId === r.id}>
                  {briefingId === r.id ? "生成中…" : r.briefing ? "重新生成提纲" : "生成前情提要"}
                </button>
                <button className="ghost btn-sm" onClick={() => removeRound(r)}>删除</button>
              </div>
            </div>
            {expanded && (
              r.briefing
                ? <RoundBriefingCard briefing={r.briefing} />
                : <p className="hint" style={{ marginTop: 8 }}>暂无前情提要，点击「生成前情提要」重试（JD 分析 + 简历档案 + 公司信息作为输入，失败不扣费）</p>
            )}
          </article>
        );
      })}
    </div>
  );
}

export default function InterviewPrepPage() {
  return (
    <Shell>
      <InterviewPrepContent />
    </Shell>
  );
}
```

- [ ] **Step 2: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 3: 手工验证**（需 career-service 已实现并启动）

- 从管道看板点「面试准备 ↗」→ 自动选中该申请（query 参数预选生效）；申请被删除后进入本页，选择器自动清空。
- 创建轮次（选 TECH1 + 日程时间）→ 列表按时间升序出现，徽章「待进行」。
- 点「生成前情提要」→ toast 成功后自动展开：公司速览/高频问题预测（source 徽章 JD/简历/复盘/通用）/自我介绍要点（有序列表）/弱化策略/反问建议逐节渲染。
- 「关联模拟面试」→ 跳转 `/live?application=…&round=…`（live 页本 Task 之前尚未消费参数，仅验证跳转 URL 正确；Task 12 完成后回归验证 start 消息携带）。
- 「标记完成」→ 徽章变绿且流转按钮消失（PLANNED 之外不可再流转）；取消同理。
- 无 AI key 时生成提纲 → toast 降级文案，卡片显示空态说明。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 面试准备页轮次日程前情提要与关联模拟面试入口"
```

---

### Task 6: Offer 页 app/offers（录入/多选对比/接受联动入职计划）

**Files:**
- Modify: `springcloud-v2/web/app/offers/page.tsx`（整文件替换骨架）

**Interfaces:**
- Consumes（Consumes 汇总第 1/2 节）:
  - `GET /career/applications`（支持 `?application=` 预选）；`GET/POST /career/applications/{id}/offers`
  - `PATCH /offers/{id}?applicationId=`（DECLINED/EXPIRED 流转）
  - `POST /offers/compare?requestId=` body `{offerIds, preference?}` → `{generated,analysis,error}`；`analysis` 渲染严格按计划② §2.4
  - `POST /offers/{id}/accept?applicationId=&requestId=` → `{offer,onboardingPlanGenerated,onboardingPlan,onboardingPlanError}`（接受联动申请置 ACCEPTED + 生成入职计划）
  - Offer 状态机：`RECEIVED→ACCEPTED/DECLINED/EXPIRED`；ACCEPTED 只能走 accept 端点。

- [ ] **Step 1: 整文件替换 offers/page.tsx**

创建 `springcloud-v2/web/app/offers/page.tsx`：

```tsx
"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { asRecord, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  ApplicationView, CompanyView, OfferCompareAnalysis, OfferView, PositionView,
  normalizeApplications, normalizeCompanies, normalizeOffers, normalizePositions,
  parseOfferCompareAnalysis, localInputToIso, newRequestId, isoTime,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const emptyOfferForm = {
  baseSalary: "", bonus: "", equity: "", benefits: "", location: "",
  receivedAt: "", deadlineAt: "",
};

const COMPARE_DIMENSIONS: { key: "compensation" | "growth" | "stability" | "workLifeBalance" | "risk"; label: string }[] = [
  { key: "compensation", label: "薪酬" },
  { key: "growth", label: "成长" },
  { key: "stability", label: "稳定" },
  { key: "workLifeBalance", label: "平衡" },
  { key: "risk", label: "风险" },
];

/** Offer 对比结果（计划② §2.4），analysis=null 显示失败可重试 */
function CompareResultCard({ analysis }: { analysis: OfferCompareAnalysis }) {
  return (
    <div className="ai-card">
      <div className="ai-card-head"><h4>AI 对比结论</h4></div>
      {analysis.verdict && <p className="hint"><b>建议倾向：</b>{analysis.verdict}</p>}
      {analysis.offers.length > 0 && (
        <>
          <h4>综合评分</h4>
          {analysis.offers.map((o) => (
            <div key={o.offerId} className="ai-plain" style={{ borderBottom: "1px dashed var(--border)", paddingBottom: 6 }}>
              <div><span className="badge green">{o.label}</span> <b>{o.total}</b>/100</div>
              <div className="ai-chips" style={{ marginTop: 4 }}>
                {COMPARE_DIMENSIONS.map((dim) => (
                  <span className="badge" key={dim.key}>{dim.label} {o[dim.key]}</span>
                ))}
              </div>
            </div>
          ))}
        </>
      )}
      {analysis.comparison.length > 0 && (
        <>
          <h4>逐维对比</h4>
          <div style={{ overflowX: "auto" }}>
            <table className="table">
              <thead><tr><th>维度</th>{analysis.offers.map((o) => <th key={o.offerId}>{o.label}</th>)}</tr></thead>
              <tbody>
                {analysis.comparison.map((row, i) => (
                  <tr key={i}>
                    <td>{row.dimension}</td>
                    {analysis.offers.map((o) => {
                      const cell = row.values.find((v) => v.offerId === o.offerId);
                      const best = row.best === o.offerId;
                      return <td key={o.offerId}>{cell?.value || "—"}{best && <span className="badge green" style={{ marginLeft: 4 }}>最优</span>}</td>;
                    })}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
      {analysis.risks.length > 0 && (
        <>
          <h4>风险提示</h4>
          <ul className="ai-list">
            {analysis.risks.map((item, i) => (
              <li key={i}>
                <span className={`badge ${item.severity === "高" ? "red" : item.severity === "中" ? "amber" : ""}`}>{item.severity}</span>
                {" "}{item.risk}
              </li>
            ))}
          </ul>
        </>
      )}
      {analysis.advice.length > 0 && (
        <>
          <h4>行动建议</h4>
          <ul className="ai-list">{analysis.advice.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
    </div>
  );
}

function OffersContent() {
  const [apps, setApps] = useState<ApplicationView[]>([]);
  const [companies, setCompanies] = useState<CompanyView[]>([]);
  const [positions, setPositions] = useState<PositionView[]>([]);
  const [appId, setAppId] = useState("");
  const [offers, setOffers] = useState<OfferView[] | null>(null);
  const [selected, setSelected] = useState<string[]>([]);
  const [offerForm, setOfferForm] = useState(emptyOfferForm);
  const [creating, setCreating] = useState(false);
  const [preference, setPreference] = useState("");
  const [comparing, setComparing] = useState(false);
  const [compareResult, setCompareResult] = useState<OfferCompareAnalysis | null>(null);
  const [compareFailed, setCompareFailed] = useState(false);
  const [acceptingId, setAcceptingId] = useState("");
  const [planReady, setPlanReady] = useState(false);

  useEffect(() => {
    const id = new URLSearchParams(window.location.search).get("application") || "";
    if (id) setAppId(id);
  }, []);

  const loadApps = useCallback(() => {
    get<unknown>("/career/applications").then((raw) => setApps(normalizeApplications(raw))).catch((e) => showToast((e as Error).message, true));
    get<unknown>("/career/companies").then((raw) => setCompanies(normalizeCompanies(raw))).catch(() => {});
    get<unknown>("/career/positions").then((raw) => setPositions(normalizePositions(raw))).catch(() => {});
  }, []);
  useEffect(loadApps, [loadApps]);

  useEffect(() => {
    if (apps.length && appId && !apps.some((a) => a.id === appId)) setAppId("");
  }, [apps, appId]);

  const loadOffers = useCallback(() => {
    if (!appId) { setOffers(null); return; }
    get<unknown>(`/career/applications/${appId}/offers`)
      .then((raw) => setOffers(normalizeOffers(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, [appId]);
  useEffect(loadOffers, [loadOffers]);

  const companyNames = new Map(companies.map((c) => [c.id, c.name]));
  const positionTitles = new Map(positions.map((p) => [p.id, p.title]));

  function toggleSelect(id: string) {
    setSelected((prev) => (prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id]));
  }

  async function createOffer() {
    if (!appId) { showToast("请先选择申请", true); return; }
    setCreating(true);
    try {
      await post(`/career/applications/${appId}/offers`, {
        baseSalary: offerForm.baseSalary.trim() || undefined,
        bonus: offerForm.bonus.trim() || undefined,
        equity: offerForm.equity.trim() || undefined,
        benefits: offerForm.benefits.trim() || undefined,
        location: offerForm.location.trim() || undefined,
        receivedAt: localInputToIso(offerForm.receivedAt),
        deadlineAt: localInputToIso(offerForm.deadlineAt),
      });
      showToast("Offer 已录入");
      setOfferForm(emptyOfferForm);
      loadOffers();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setCreating(false);
    }
  }

  async function declineOrExpire(o: OfferView, status: "DECLINED" | "EXPIRED") {
    try {
      await patch(`/career/offers/${o.id}?applicationId=${appId}`, { status });
      showToast(status === "DECLINED" ? "已标记婉拒" : "已标记过期");
      loadOffers();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function acceptOffer(o: OfferView) {
    if (!window.confirm("接受该 Offer 会把申请置为「已接受」，并自动生成入职计划（消耗 1 次入职计划配额）。确定？")) return;
    setAcceptingId(o.id);
    setPlanReady(false);
    try {
      const raw = await post<unknown>(`/career/offers/${o.id}/accept?applicationId=${appId}&requestId=${newRequestId()}`);
      const body = asRecord(raw);
      if (body.onboardingPlanGenerated === true) {
        showToast("Offer 已接受，入职计划已生成");
        setPlanReady(true);
      } else {
        showToast(strOf(body.onboardingPlanError, "Offer 已接受；入职计划生成失败，可稍后在入职计划页重试"), true);
      }
      loadOffers();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setAcceptingId("");
    }
  }

  async function compare() {
    if (selected.length < 2) { showToast("请至少勾选 2 个 Offer", true); return; }
    setComparing(true);
    setCompareFailed(false);
    try {
      const raw = await post<unknown>(`/career/offers/compare?requestId=${newRequestId()}`, {
        offerIds: selected,
        preference: preference.trim() ? { priority: preference.trim() } : undefined,
      });
      const body = asRecord(raw);
      const analysis = parseOfferCompareAnalysis(body.analysis);
      if (body.generated === true && analysis) {
        setCompareResult(analysis);
        setCompareFailed(false);
      } else {
        setCompareResult(null);
        setCompareFailed(true);
        showToast(strOf(body.error, "AI 服务暂不可用，可稍后重试"), true);
      }
    } catch (e) {
      setCompareFailed(true);
      showToast(errText(e), true);
    } finally {
      setComparing(false);
    }
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>Offer 对比</h1>
        <p className="hint">按申请录入多个 Offer，勾选 2 个以上交给 AI 做量化对比与风险提示；「接受」将联动申请状态并自动生成入职计划。</p>
      </header>

      <div className="toolbar">
        <label className="hint" style={{ display: "grid", gap: 4, minWidth: 320 }}>
          选择申请
          <select value={appId} onChange={(e) => { setAppId(e.target.value); setSelected([]); setCompareResult(null); }}>
            <option value="">选择申请</option>
            {apps.map((a) => (
              <option key={a.id} value={a.id}>
                {companyNames.get(a.companyId) || "未知公司"} · {positionTitles.get(a.positionId) || "未知职位"}（{a.status}）
              </option>
            ))}
          </select>
        </label>
      </div>

      {appId && (
        <section className="card" style={{ padding: 16 }}>
          <div className="section-title" style={{ marginTop: 0 }}>录入 Offer</div>
          <div className="form-grid">
            <label>基本薪资<input value={offerForm.baseSalary} onChange={(e) => setOfferForm({ ...offerForm, baseSalary: e.target.value })} placeholder="如 30k × 12" /></label>
            <label>奖金<input value={offerForm.bonus} onChange={(e) => setOfferForm({ ...offerForm, bonus: e.target.value })} placeholder="如 年终 3 个月" /></label>
            <label>股权 / 期权<input value={offerForm.equity} onChange={(e) => setOfferForm({ ...offerForm, equity: e.target.value })} placeholder="如 RSU 40 万 / 4 年" /></label>
            <label>福利<input value={offerForm.benefits} onChange={(e) => setOfferForm({ ...offerForm, benefits: e.target.value })} placeholder="如 五险一金 + 补贴" /></label>
            <label>工作地点<input value={offerForm.location} onChange={(e) => setOfferForm({ ...offerForm, location: e.target.value })} placeholder="如 北京·海淀" /></label>
            <label>收到时间<input type="datetime-local" value={offerForm.receivedAt} onChange={(e) => setOfferForm({ ...offerForm, receivedAt: e.target.value })} /></label>
            <label>答复截止<input type="datetime-local" value={offerForm.deadlineAt} onChange={(e) => setOfferForm({ ...offerForm, deadlineAt: e.target.value })} /></label>
          </div>
          <button onClick={createOffer} disabled={creating}>{creating ? "录入中…" : "录入 Offer"}</button>
        </section>
      )}

      <div className="section-head">
        <h2 className="section-title">Offer 列表</h2>
        <p className="hint">{appId ? "勾选后对比；状态流转与后端一致。" : "先选择一个申请。"}</p>
      </div>
      {!appId && <p className="empty" role="status">请先在上方选择申请</p>}
      {appId && offers === null && <p className="hint" role="status">正在加载 Offer…</p>}
      {appId && offers !== null && offers.length === 0 && <p className="empty" role="status">还没有 Offer，先录入一个</p>}
      {(offers ?? []).map((o) => (
        <article className="card" key={o.id} style={{ padding: 16, marginTop: 12 }}>
          <div style={{ display: "flex", gap: 10, alignItems: "flex-start" }}>
            {o.status === "RECEIVED" && (
              <input type="checkbox" aria-label={`选择 Offer ${o.id}`} checked={selected.includes(o.id)} onChange={() => toggleSelect(o.id)} style={{ marginTop: 4 }} />
            )}
            <div style={{ flex: 1, minWidth: 0 }}>
              <div>
                <span className={`badge ${o.status === "RECEIVED" ? "amber" : o.status === "ACCEPTED" ? "green" : "red"}`}>
                  {o.status === "RECEIVED" ? "待决策" : o.status === "ACCEPTED" ? "已接受" : o.status === "DECLINED" ? "已婉拒" : "已过期"}
                </span>
                <b style={{ marginLeft: 8 }}>{o.baseSalary || "薪资未填"}</b>
                {o.location && <span className="hint" style={{ marginLeft: 8 }}>{o.location}</span>}
              </div>
              <div className="meta">
                {[o.bonus && `奖金 ${o.bonus}`, o.equity && `股权 ${o.equity}`, o.benefits].filter(Boolean).join(" · ") || "—"}
              </div>
              <div className="meta">
                收到 {isoTime(o.receivedAt)}{o.deadlineAt ? ` · 截止 ${isoTime(o.deadlineAt)}` : ""}
              </div>
              {o.status === "RECEIVED" && (
                <div className="toolbar" style={{ margin: "8px 0 0" }}>
                  <button className="btn-sm" onClick={() => acceptOffer(o)} disabled={acceptingId === o.id}>
                    {acceptingId === o.id ? "接受中…" : "接受（联动入职计划）"}
                  </button>
                  <button className="ghost btn-sm" onClick={() => declineOrExpire(o, "DECLINED")}>婉拒</button>
                  <button className="ghost btn-sm" onClick={() => declineOrExpire(o, "EXPIRED")}>标记过期</button>
                </div>
              )}
            </div>
          </div>
        </article>
      ))}

      {appId && (offers ?? []).filter((o) => o.status === "RECEIVED").length >= 2 && (
        <section className="card" style={{ padding: 16, marginTop: 14 }}>
          <div className="section-title" style={{ marginTop: 0 }}>AI 对比（消耗 1 次 offerCompare 配额）</div>
          <div className="toolbar" style={{ margin: 0 }}>
            <input value={preference} onChange={(e) => setPreference(e.target.value)} placeholder="你的偏好，如：更看重薪资与成长" style={{ flex: 1, minWidth: 220 }} />
            <button onClick={compare} disabled={comparing || selected.length < 2}>
              {comparing ? "对比中…" : `对比选中（${selected.length}）`}
            </button>
          </div>
          {compareResult && <CompareResultCard analysis={compareResult} />}
          {compareFailed && <p className="hint" style={{ marginTop: 8 }}>生成失败可重试（配额已退回）</p>}
        </section>
      )}

      {planReady && (
        <div className="toolbar" style={{ marginTop: 14 }}>
          <Link className="btn-sm" href={`/onboarding?application=${encodeURIComponent(appId)}`}>查看入职计划 ↗</Link>
        </div>
      )}
    </div>
  );
}

export default function OffersPage() {
  return (
    <Shell>
      <OffersContent />
    </Shell>
  );
}
```

- [ ] **Step 3: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 4: 手工验证**（需 career-service 已实现并启动）

- 从管道看板「Offer 对比 ↗」跳入 → 申请自动选中；录入两个 Offer（含截止时间）→ 列表出现「待决策」徽章与勾选框。
- 勾选 2 个 → 对比按钮可用 → 点击后渲染：建议倾向、综合评分（A/B 徽章 + 各维度分值徽章）、逐维对比表（最优列带绿徽章）、风险提示（高=红/中=amber/低=灰）、行动建议。
- 无 AI key / 配额不足 → 显示"生成失败可重试（配额已退回）"，可重试。
- 「婉拒」「标记过期」→ 徽章变化且勾选框消失（仅 RECEIVED 可对比）。
- 「接受」→ confirm 提示后 Offer 变绿、申请在看板中变为「已接受」；成功 toast 提示入职计划已生成并出现「查看入职计划」链接（AI 失败时 toast 展示 onboardingPlanError 文案，可去入职计划页重试）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): Offer页录入多选对比与接受联动入职计划"
```

---

### Task 7: 入职计划页 app/onboarding（清单 + 30/60/90 天目标编辑保存）

**Files:**
- Modify: `springcloud-v2/web/app/onboarding/page.tsx`（整文件替换骨架）

**Interfaces:**
- Consumes（Consumes 汇总第 1/2 节）:
  - `GET /career/applications`（支持 `?application=` 预选；ACCEPTED 排前）
  - `GET /career/onboarding-plans/{applicationId}` → `OnboardingPlanView` 或 `data=null`（未生成）
  - `PATCH /career/onboarding-plans/{applicationId}` body `{checklist?, goals?}`（全量覆盖；无计划 404 `PLAN_NOT_FOUND`）
  - `checklist/goals` 渲染与编辑严格按计划② §2.5 schema（phase 三档、priority 两档、goals 键固定 30/60/90）。

- [ ] **Step 1: 整文件替换 onboarding/page.tsx**

创建 `springcloud-v2/web/app/onboarding/page.tsx`：

```tsx
"use client";

import { useCallback, useEffect, useState } from "react";
import { get, patch } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  ApplicationView, ChecklistItem, GoalKey, Goals, OnboardingPlanView,
  normalizeApplications, normalizeOnboardingPlan, isoTime,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const PHASES = ["入职前", "第一周", "第一个月"];
const PRIORITIES = ["必须", "建议"];
const PHASE_BADGE: Record<string, string> = { 入职前: "red", 第一周: "amber", 第一个月: "green" };

function emptyGoals(): Goals {
  return {
    "30": { theme: "", items: [], successCriteria: [] },
    "60": { theme: "", items: [], successCriteria: [] },
    "90": { theme: "", items: [], successCriteria: [] },
  };
}

const GOAL_TITLES: Record<GoalKey, string> = { "30": "30 天", "60": "60 天", "90": "90 天" };

function OnboardingContent() {
  const [apps, setApps] = useState<ApplicationView[]>([]);
  const [appId, setAppId] = useState("");
  const [plan, setPlan] = useState<OnboardingPlanView | null>(null);
  const [loading, setLoading] = useState(false);
  const [editing, setEditing] = useState(false);
  const [draftChecklist, setDraftChecklist] = useState<ChecklistItem[]>([]);
  const [draftGoals, setDraftGoals] = useState<Goals>(emptyGoals());
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const id = new URLSearchParams(window.location.search).get("application") || "";
    if (id) setAppId(id);
  }, []);

  const loadApps = useCallback(() => {
    get<unknown>("/career/applications")
      .then((raw) => {
        const list = normalizeApplications(raw);
        // 已接受的申请排前（入职计划只在其上生成）
        list.sort((a, b) => (a.status === "ACCEPTED" ? -1 : 1) - (b.status === "ACCEPTED" ? -1 : 1));
        setApps(list);
      })
      .catch((e) => showToast((e as Error).message, true));
  }, []);
  useEffect(loadApps, [loadApps]);

  useEffect(() => {
    if (apps.length && appId && !apps.some((a) => a.id === appId)) setAppId("");
  }, [apps, appId]);

  const loadPlan = useCallback(() => {
    if (!appId) { setPlan(null); return; }
    setLoading(true);
    setEditing(false);
    get<unknown>(`/career/onboarding-plans/${appId}`)
      .then((raw) => setPlan(normalizeOnboardingPlan(raw)))
      .catch(() => setPlan(null))
      .finally(() => setLoading(false));
  }, [appId]);
  useEffect(loadPlan, [loadPlan]);

  function startEdit() {
    if (!plan) return;
    setDraftChecklist((plan.checklist ?? []).map((item) => ({ ...item })));
    const goals = plan.goals;
    setDraftGoals(goals
      ? {
          "30": { theme: goals["30"].theme, items: [...goals["30"].items], successCriteria: [...goals["30"].successCriteria] },
          "60": { theme: goals["60"].theme, items: [...goals["60"].items], successCriteria: [...goals["60"].successCriteria] },
          "90": { theme: goals["90"].theme, items: [...goals["90"].items], successCriteria: [...goals["90"].successCriteria] },
        }
      : emptyGoals());
    setEditing(true);
  }

  async function save() {
    if (!appId) return;
    setSaving(true);
    try {
      const raw = await patch<unknown>(`/career/onboarding-plans/${appId}`, {
        checklist: draftChecklist,
        goals: draftGoals,
      });
      setPlan(normalizeOnboardingPlan(raw));
      setEditing(false);
      showToast("入职计划已保存");
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setSaving(false);
    }
  }

  function updateChecklist(index: number, patchItem: Partial<ChecklistItem>) {
    setDraftChecklist((prev) => prev.map((item, i) => (i === index ? { ...item, ...patchItem } : item)));
  }

  function textareaToList(value: string): string[] {
    return value.split("\n").map((line) => line.trim()).filter(Boolean);
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>入职计划</h1>
        <p className="hint">接受 Offer 后自动生成入职清单与 30/60/90 天目标草案；所有内容可人工编辑覆盖，修改不触发重解析。</p>
      </header>

      <div className="toolbar">
        <label className="hint" style={{ display: "grid", gap: 4, minWidth: 320 }}>
          选择申请
          <select value={appId} onChange={(e) => setAppId(e.target.value)}>
            <option value="">选择申请（已接受的排前）</option>
            {apps.map((a) => (
              <option key={a.id} value={a.id}>{a.status === "ACCEPTED" ? "【已接受】" : ""}{a.companyId.slice(0, 8)}… · {a.positionId.slice(0, 8)}…（{a.status}）</option>
            ))}
          </select>
        </label>
        <span className="hint">提示：申请名称在管道页更易识别，此处展示 ID 前缀。</span>
      </div>

      {!appId && <p className="empty" role="status">请先在上方选择申请</p>}
      {appId && loading && <p className="hint" role="status">正在加载入职计划…</p>}
      {appId && !loading && plan === null && (
        <div className="card" style={{ padding: 24, textAlign: "center" }}>
          <p>该申请还没有入职计划</p>
          <p className="hint">接受 Offer（Offer 对比页「接受」按钮）后自动生成；生成失败可重新接受触发（幂等不重复扣费）。</p>
        </div>
      )}

      {plan && !editing && (
        <>
          <div className="toolbar">
            <span className="hint">生成于 {isoTime(plan.generatedAt)} · 更新于 {isoTime(plan.updatedAt)}</span>
            <span style={{ flex: 1 }} />
            <button className="btn-sm" onClick={startEdit}>编辑</button>
          </div>

          <section className="card" style={{ padding: 16 }}>
            <div className="section-title" style={{ marginTop: 0 }}>入职清单</div>
            {(plan.checklist ?? []).length === 0 && <p className="hint">清单为空，点击「编辑」添加</p>}
            <ul className="ai-plain">
              {(plan.checklist ?? []).map((item, i) => (
                <li key={i}>
                  <span className={`badge ${PHASE_BADGE[item.phase] ?? ""}`}>{item.phase}</span>
                  {" "}<span className={`badge ${item.priority === "必须" ? "red" : ""}`}>{item.priority}</span>
                  {" "}<strong>{item.item}</strong>
                  {item.detail && <div className="hint">{item.detail}</div>}
                </li>
              ))}
            </ul>
          </section>

          <div className="grid-2" style={{ marginTop: 14 }}>
            {(["30", "60", "90"] as GoalKey[]).map((key) => (
              <section className="card" key={key} style={{ padding: 16 }}>
                <div className="section-title" style={{ marginTop: 0 }}>{GOAL_TITLES[key]}目标</div>
                {plan.goals?.[key].theme && <p className="hint"><b>主题：</b>{plan.goals?.[key].theme}</p>}
                {(plan.goals?.[key].items ?? []).length === 0 && <p className="hint">目标项为空</p>}
                <ul className="ai-list">{(plan.goals?.[key].items ?? []).map((item, i) => <li key={i}>{item}</li>)}</ul>
                {(plan.goals?.[key].successCriteria ?? []).length > 0 && (
                  <>
                    <h4>验收标准</h4>
                    <ul className="ai-list">{(plan.goals?.[key].successCriteria ?? []).map((item, i) => <li key={i}>{item}</li>)}</ul>
                  </>
                )}
              </section>
            ))}
          </div>
        </>
      )}

      {plan && editing && (
        <>
          <section className="card" style={{ padding: 16 }}>
            <div className="section-title" style={{ marginTop: 0 }}>编辑入职清单</div>
            {draftChecklist.map((item, i) => (
              <div className="form-grid" key={i} style={{ alignItems: "end", borderBottom: "1px dashed var(--border)", paddingBottom: 8 }}>
                <label>阶段
                  <select value={item.phase} onChange={(e) => updateChecklist(i, { phase: e.target.value })}>
                    {PHASES.map((p) => <option key={p} value={p}>{p}</option>)}
                  </select>
                </label>
                <label>待办<input value={item.item} onChange={(e) => updateChecklist(i, { item: e.target.value })} /></label>
                <label style={{ gridColumn: "span 2" }}>怎么做 / 验收标准<input value={item.detail} onChange={(e) => updateChecklist(i, { detail: e.target.value })} /></label>
                <label>优先级
                  <select value={item.priority} onChange={(e) => updateChecklist(i, { priority: e.target.value })}>
                    {PRIORITIES.map((p) => <option key={p} value={p}>{p}</option>)}
                  </select>
                </label>
                <button className="ghost btn-sm" onClick={() => setDraftChecklist((prev) => prev.filter((_, index) => index !== i))}>删除</button>
              </div>
            ))}
            <button className="ghost btn-sm" onClick={() => setDraftChecklist((prev) => [...prev, { phase: "入职前", item: "", detail: "", priority: "建议" }])}>+ 添加清单项</button>
          </section>

          <div className="grid-2" style={{ marginTop: 14 }}>
            {(["30", "60", "90"] as GoalKey[]).map((key) => (
              <section className="card" key={key} style={{ padding: 16 }}>
                <div className="section-title" style={{ marginTop: 0 }}>{GOAL_TITLES[key]}目标</div>
                <label className="hint" style={{ display: "grid", gap: 4 }}>阶段主题
                  <input value={draftGoals[key].theme} onChange={(e) => setDraftGoals({ ...draftGoals, [key]: { ...draftGoals[key], theme: e.target.value } })} />
                </label>
                <label className="hint" style={{ display: "grid", gap: 4 }}>目标项（每行一条）
                  <textarea rows={4} value={draftGoals[key].items.join("\n")}
                    onChange={(e) => setDraftGoals({ ...draftGoals, [key]: { ...draftGoals[key], items: textareaToList(e.target.value) } })} />
                </label>
                <label className="hint" style={{ display: "grid", gap: 4 }}>验收标准（每行一条）
                  <textarea rows={4} value={draftGoals[key].successCriteria.join("\n")}
                    onChange={(e) => setDraftGoals({ ...draftGoals, [key]: { ...draftGoals[key], successCriteria: textareaToList(e.target.value) } })} />
                </label>
              </section>
            ))}
          </div>

          <div className="toolbar" style={{ marginTop: 14 }}>
            <button onClick={save} disabled={saving}>{saving ? "保存中…" : "保存（全量覆盖）"}</button>
            <button className="ghost" onClick={() => setEditing(false)}>取消</button>
          </div>
        </>
      )}
    </div>
  );
}

export default function OnboardingPage() {
  return (
    <Shell>
      <OnboardingContent />
    </Shell>
  );
}
```

- [ ] **Step 2: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 3: 手工验证**（需 career-service 已实现并启动）

- 选择未接受 Offer 的申请 → 显示"还没有入职计划"空态。
- 接受 Offer 后进入（或从 Offer 页跳入）→ 清单按阶段徽章渲染（入职前=红/第一周=amber/第一个月=green），30/60/90 三卡展示主题/目标项/验收标准。
- 「编辑」→ 清单逐行编辑（阶段/待办/详情/优先级/删除/添加），goals 每行一条输入 → 「保存」→ 渲染与草稿一致，生成时间不变、更新时间刷新（人工编辑不改 generatedAt）。
- 「取消」不落库，重新加载为服务器版本。
- 无计划时 PATCH（直接调用）→ toast 显示 404「入职计划不存在」。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 入职计划页清单与306090天目标编辑保存"
```

---

### Task 8: 刷题页 app/practice（推荐/AI 生题 + 逐题作答 + AI 批改 + 自评 + 采纳）

**Files:**
- Modify: `springcloud-v2/web/app/practice/page.tsx`（整文件替换骨架）

**Interfaces:**
- Consumes（Consumes 汇总第 1/3 节）:
  - `GET /career/positions|resumes`（生题上下文选择）
  - `GET /questions/practice-sessions?status=ONGOING&page=0&size=20`（继续进行中会话）
  - `POST /questions/practice-sessions`（BANK_RECOMMEND）/ `POST /questions/ai-generate`（AI 生题，失败 `{generated:false,error}`）
  - `GET /questions/practice-sessions/{id}`（含 records；支持 `?session=` 直接进入，供错题重练/智能体跳转）
  - `POST …/answers`（409 `RECORD_ANSWERED` 处理）、`POST …/records/{rid}/self-rating`、`POST …/finish`
  - `POST /questions/practice-records/{recordId}/adopt`（AI 题采纳入库，幂等）
  - 渲染遵守计划③三条硬约定（未作答不下发参考答案；AI 题用宽容字段；`AnswerResultView.error` 显示"批改失败可重试"）；`aiFeedback` 严格按计划③ Produces 第 6 节批改 schema。

- [ ] **Step 1: 整文件替换 practice/page.tsx**

创建 `springcloud-v2/web/app/practice/page.tsx`：

```tsx
"use client";

import { useCallback, useEffect, useState } from "react";
import { asRecord, get, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  AiFeedback, DIFFICULTY_LABEL, PositionView, PRACTICE_SOURCE_LABEL,
  PracticeRecordView, PracticeSessionView, QUESTION_TYPES, QUESTION_TYPE_LABEL,
  QuestionType, ResumeView, SELF_RATING_LABEL, SelfRating, VERDICT_LABEL,
  normalizePracticeRecord, normalizePracticeSession, normalizePracticeSessions,
  normalizePositions, normalizeResumes, newRequestId, isoTime,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

type HomeTab = "bank" | "ai";

function feedbackTextList(title: string, items: string[]): React.ReactNode {
  if (items.length === 0) return null;
  return (
    <>
      <h4>{title}</h4>
      <ul className="ai-list">{items.map((item, i) => <li key={i}>{item}</li>)}</ul>
    </>
  );
}

function FeedbackCard({ feedback }: { feedback: AiFeedback }) {
  return (
    <div className="ai-card">
      <div className="ai-card-head">
        <h4>AI 批改</h4>
        <div className="match-row">
          <span>得分</span>
          <span className="match-bar"><i style={{ width: `${Math.min(100, Math.max(0, feedback.score))}%` }} /></span>
          <b>{feedback.score}</b>
          <span className={`badge ${feedback.verdict === "GOOD" ? "green" : feedback.verdict === "POOR" ? "red" : "amber"}`}>
            {VERDICT_LABEL[feedback.verdict] ?? feedback.verdict}
          </span>
        </div>
      </div>
      {feedbackTextList("答得好的点", feedback.strengths)}
      {feedbackTextList("遗漏 / 错误点", feedback.gaps)}
      {feedback.referenceComparison && (
        <>
          <h4>与参考答案对照</h4>
          <p className="pre-wrap">{feedback.referenceComparison}</p>
        </>
      )}
      {feedbackTextList("改进建议", feedback.suggestions)}
      {feedbackTextList("参考要点", feedback.keyPoints)}
    </div>
  );
}

function PracticeContent() {
  const [positions, setPositions] = useState<PositionView[]>([]);
  const [resumes, setResumes] = useState<ResumeView[]>([]);
  const [positionId, setPositionId] = useState("");
  const [resumeId, setResumeId] = useState("");
  const [tab, setTab] = useState<HomeTab>("bank");
  const [size, setSize] = useState(10);
  const [count, setCount] = useState(5);
  const [types, setTypes] = useState<QuestionType[]>([]);
  const [generating, setGenerating] = useState(false);
  const [starting, setStarting] = useState(false);
  const [ongoing, setOngoing] = useState<PracticeSessionView[] | null>(null);
  const [session, setSession] = useState<PracticeSessionView | null>(null);
  const [answer, setAnswer] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [finishing, setFinishing] = useState(false);

  // 支持 ?session= 直接进入会话（错题重练 / 智能体跳转）
  useEffect(() => {
    const sid = new URLSearchParams(window.location.search).get("session") || "";
    if (sid) openSession(sid);
  }, []);

  const loadHome = useCallback(() => {
    get<unknown>("/career/positions").then((raw) => setPositions(normalizePositions(raw))).catch(() => {});
    get<unknown>("/career/resumes").then((raw) => setResumes(normalizeResumes(raw))).catch(() => {});
    get<unknown>("/questions/practice-sessions?status=ONGOING&page=0&size=20")
      .then((raw) => setOngoing(normalizePracticeSessions(raw)))
      .catch(() => setOngoing([]));
  }, []);
  useEffect(loadHome, [loadHome]);

  async function openSession(sessionId: string) {
    try {
      const raw = await get<unknown>(`/questions/practice-sessions/${sessionId}`);
      const s = normalizePracticeSession(raw);
      setSession(s);
      setAnswer("");
      window.history.replaceState(null, "", `/practice?session=${encodeURIComponent(s.id)}`);
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function startBank() {
    setStarting(true);
    try {
      const raw = await post<unknown>("/questions/practice-sessions", {
        source: "BANK_RECOMMEND",
        positionId: positionId || undefined,
        resumeId: resumeId || undefined,
        size,
      });
      const s = normalizePracticeSession(raw);
      setSession(s);
      setAnswer("");
      loadHome();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setStarting(false);
    }
  }

  async function generate() {
    setGenerating(true);
    try {
      const raw = await post<unknown>("/questions/ai-generate", {
        positionId: positionId || undefined,
        resumeId: resumeId || undefined,
        count,
        types: types.length ? types : undefined,
        requestId: newRequestId(),
      });
      const body = asRecord(raw);
      if (body.generated === true && typeof body.sessionId === "string" && body.sessionId) {
        showToast("AI 题组已生成，开始刷题");
        await openSession(body.sessionId);
        loadHome();
      } else {
        showToast(strOf(body.error, "AI 生题失败，可稍后重试"), true);
      }
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setGenerating(false);
    }
  }

  const records = session?.records ?? [];
  const currentIndex = records.findIndex((r) => !r.answered);
  const current: PracticeRecordView | null = currentIndex >= 0
    ? records[currentIndex]
    : records.length > 0 ? records[records.length - 1] : null;
  const answeredCount = records.filter((r) => r.answered).length;
  const isOngoing = session?.status === "ONGOING";
  const canAnswer = isOngoing && current !== null && !current.answered;

  async function submitAnswer() {
    if (!session || !current || !answer.trim()) return;
    setSubmitting(true);
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/answers`, {
        recordId: current.id,
        userAnswer: answer.trim(),
        requestId: newRequestId(),
      });
      const body = asRecord(raw);
      const updated = normalizePracticeRecord(body.record);
      setSession((prev) => prev
        ? { ...prev, records: (prev.records ?? []).map((r) => (r.id === updated.id ? updated : r)) }
        : prev);
      const error = typeof body.error === "string" && body.error ? body.error : null;
      if (error) showToast(`批改失败可重试：${error}`, true);
      else showToast("已提交，AI 批改完成");
      setAnswer("");
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setSubmitting(false);
    }
  }

  // 批改失败重试：重发同请求；后端 record 已作答会返回 409，此时引导自评
  async function retryGrading() {
    if (!session || !current) return;
    setSubmitting(true);
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/answers`, {
        recordId: current.id,
        userAnswer: current.userAnswer,
        requestId: newRequestId(),
      });
      const body = asRecord(raw);
      const updated = normalizePracticeRecord(body.record);
      setSession((prev) => prev
        ? { ...prev, records: (prev.records ?? []).map((r) => (r.id === updated.id ? updated : r)) }
        : prev);
      showToast("批改已生成");
    } catch (e) {
      showToast("作答已保存；AI 批改暂不可用，可直接自评后继续", true);
    } finally {
      setSubmitting(false);
    }
  }

  async function rate(rating: SelfRating) {
    if (!session || !current) return;
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/records/${current.id}/self-rating`, {
        selfRating: rating,
      });
      const updated = normalizePracticeRecord(raw);
      setSession((prev) => prev
        ? { ...prev, records: (prev.records ?? []).map((r) => (r.id === updated.id ? updated : r)) }
        : prev);
      showToast(`已自评为「${SELF_RATING_LABEL[rating]}」`);
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function adopt(r: PracticeRecordView) {
    try {
      await post(`/questions/practice-records/${r.id}/adopt`);
      showToast("已采纳入题库（source=AI_ADOPTED）");
      await openSession(session?.id ?? "");
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function finish() {
    if (!session) return;
    const unanswered = (session.records ?? []).filter((r) => !r.answered).length;
    if (unanswered > 0 && !window.confirm(`还有 ${unanswered} 题未作答，确定结束会话？`)) return;
    setFinishing(true);
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/finish`);
      setSession(normalizePracticeSession(raw));
      showToast("会话已结束，可到「错题复盘」查看统计");
      loadHome();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setFinishing(false);
    }
  }

  function backHome() {
    setSession(null);
    window.history.replaceState(null, "", "/practice");
    loadHome();
  }

  // ---------- 会话视图 ----------
  if (session) {
    return (
      <div className="page">
        <button className="ghost" onClick={backHome}>← 返回刷题首页</button>
        <header className="page-heading" style={{ marginTop: 12 }}>
          <h1>刷题 · {PRACTICE_SOURCE_LABEL[session.source]}</h1>
          <p className="hint">
            {session.status === "FINISHED" ? "会话已结束" : "进行中"} · 已答 {answeredCount}/{records.length} 题
            {session.source === "AI_GENERATED" && session.context && " · 题组因你的职位/简历而生，可在错题页溯源"}
            {" "}· 创建于 {isoTime(session.createdAt)}
          </p>
        </header>

        {records.length === 0 && <p className="empty">该会话没有题目</p>}

        {current && (
          <article className="card" style={{ padding: 18 }}>
            <div className="ai-chips">
              <span className="badge">{QUESTION_TYPE_LABEL[current.type as QuestionType] ?? current.type}</span>
              <span className={`badge ${current.difficulty === "HARD" ? "red" : current.difficulty === "MEDIUM" ? "amber" : "green"}`}>
                {DIFFICULTY_LABEL[current.difficulty as keyof typeof DIFFICULTY_LABEL] ?? current.difficulty}
              </span>
              {session.source === "AI_GENERATED" && <span className="badge amber">AI 生成</span>}
              {current.questionId === null && !current.adopted && isOngoing && current.answered && (
                <button className="ghost btn-sm" onClick={() => adopt(current)}>采纳入题库</button>
              )}
              {current.adopted && <span className="badge green">已入库</span>}
            </div>
            {current.tags.length > 0 && (
              <div className="ai-chips" style={{ marginTop: 6 }}>{current.tags.map((tag) => <span className="badge" key={tag}>{tag}</span>)}</div>
            )}
            <h2 style={{ margin: "10px 0 6px" }}>{current.title}</h2>
            <p className="pre-wrap">{current.content || "（无题目描述）"}</p>

            {!current.answered && isOngoing && (
              <>
                <textarea className="pre-wrap" rows={8} style={{ width: "100%", marginTop: 10 }} value={answer}
                  onChange={(e) => setAnswer(e.target.value)} placeholder="写下你的回答（提交后 AI 批改）" />
                <div className="toolbar" style={{ marginTop: 10 }}>
                  <button onClick={submitAnswer} disabled={submitting || !answer.trim()}>
                    {submitting ? "提交中…" : "提交作答"}
                  </button>
                  <span className="hint">第 {currentIndex + 1} / {records.length} 题</span>
                </div>
              </>
            )}

            {current.answered && (
              <>
                <div className="ai-card" style={{ marginTop: 12 }}>
                  <h4>我的作答</h4>
                  <p className="pre-wrap">{current.userAnswer}</p>
                  <p className="hint">作答于 {isoTime(current.answeredAt)}</p>
                  {current.aiFeedback === null && (
                    <div className="toolbar" style={{ margin: 0 }}>
                      <span className="hint" style={{ color: "var(--amber)" }}>批改失败可重试（作答已保存）</span>
                      {isOngoing && <button className="btn-sm" onClick={retryGrading} disabled={submitting}>{submitting ? "重试中…" : "重试批改"}</button>}
                    </div>
                  )}
                </div>
                {current.aiFeedback && <FeedbackCard feedback={current.aiFeedback} />}
                {current.referenceAnswer && (
                  <details style={{ marginTop: 10 }}>
                    <summary className="hint" style={{ cursor: "pointer" }}>查看参考答案</summary>
                    <p className="pre-wrap">{current.referenceAnswer}</p>
                  </details>
                )}
                {current.generatedQuestion && (
                  <details style={{ marginTop: 10 }}>
                    <summary className="hint" style={{ cursor: "pointer" }}>题目溯源（AI 原始题）</summary>
                    <p className="hint">{current.generatedQuestion.content}</p>
                  </details>
                )}
                {isOngoing && (
                  <div className="toolbar" style={{ marginTop: 10 }}>
                    <span className="hint">自评：</span>
                    {(["MASTERED", "FUZZY", "FAILED"] as SelfRating[]).map((rating) => (
                      <button
                        key={rating}
                        className={current.selfRating === rating ? "btn-sm" : "ghost btn-sm"}
                        onClick={() => rate(rating)}
                      >
                        {SELF_RATING_LABEL[rating]}
                      </button>
                    ))}
                    {current.selfRating && <span className="badge green">{SELF_RATING_LABEL[current.selfRating]}</span>}
                  </div>
                )}
              </>
            )}
          </article>
        )}

        <div className="toolbar" style={{ marginTop: 14 }}>
          {records.map((r, i) => (
            <span key={r.id} className={`badge ${!r.answered ? "" : r.selfRating === "MASTERED" ? "green" : r.selfRating === "FAILED" ? "red" : r.selfRating === "FUZZY" ? "amber" : "amber"}`} title={r.title}>
              {i + 1}
            </span>
          ))}
          {isOngoing && <span style={{ flex: 1 }} />}
          {isOngoing && <button className="ghost" onClick={finish} disabled={finishing}>{finishing ? "结束中…" : "结束会话"}</button>}
        </div>
      </div>
    );
  }

  // ---------- 首页视图 ----------
  return (
    <div className="page">
      <header className="page-heading">
        <h1>刷题</h1>
        <p className="hint">按当前申请职位与简历标签推荐题库题，或让 AI 针对目标 JD 生成题组；逐题作答后 AI 批改并自评，错题进入复盘。</p>
      </header>

      <section className="card" style={{ padding: 16 }}>
        <div className="section-title" style={{ marginTop: 0 }}>开始新会话</div>
        <div className="form-grid">
          <label>关联职位（可选）<select value={positionId} onChange={(e) => setPositionId(e.target.value)}>
            <option value="">不关联</option>
            {positions.map((p) => <option key={p.id} value={p.id}>{p.title}</option>)}
          </select></label>
          <label>关联简历（可选）<select value={resumeId} onChange={(e) => setResumeId(e.target.value)}>
            <option value="">不关联</option>
            {resumes.map((r) => <option key={r.id} value={r.id}>{r.filename}（v{r.version}）</option>)}
          </select></label>
        </div>
        <div className="toolbar" style={{ margin: "0 0 10px" }}>
          <button className={tab === "bank" ? "btn-sm" : "ghost btn-sm"} onClick={() => setTab("bank")}>题库推荐</button>
          <button className={tab === "ai" ? "btn-sm" : "ghost btn-sm"} onClick={() => setTab("ai")}>AI 生题（消耗 1 次配额）</button>
        </div>
        {tab === "bank" && (
          <div className="toolbar" style={{ margin: 0 }}>
            <label className="hint" style={{ display: "grid", gap: 4 }}>推荐题数（1~20）
              <input type="number" min={1} max={20} value={size} onChange={(e) => setSize(Math.min(20, Math.max(1, Number(e.target.value) || 10)))} style={{ width: 120 }} />
            </label>
            <button onClick={startBank} disabled={starting}>{starting ? "创建中…" : "开始推荐刷题"}</button>
            <span className="hint">无关联时按全局热门兜底。</span>
          </div>
        )}
        {tab === "ai" && (
          <>
            <div className="form-grid">
              <label>题数（1~10）<input type="number" min={1} max={10} value={count} onChange={(e) => setCount(Math.min(10, Math.max(1, Number(e.target.value) || 5)))} /></label>
            </div>
            <div className="toolbar" style={{ margin: 0 }}>
              <span className="hint">题型（不选则混合）：</span>
              {QUESTION_TYPES.map((t) => (
                <button key={t} className={types.includes(t) ? "btn-sm" : "ghost btn-sm"}
                  onClick={() => setTypes((prev) => (prev.includes(t) ? prev.filter((item) => item !== t) : [...prev, t]))}>
                  {QUESTION_TYPE_LABEL[t]}
                </button>
              ))}
            </div>
            <div className="toolbar" style={{ marginTop: 10 }}>
              <button onClick={generate} disabled={generating}>{generating ? "生成中…" : "AI 生成题组并开始"}</button>
              <span className="hint">失败自动退款，可重试。</span>
            </div>
          </>
        )}
      </section>

      <div className="section-head">
        <h2 className="section-title">进行中的会话</h2>
        <p className="hint">继续未完成的刷题。</p>
      </div>
      {ongoing === null && <p className="hint" role="status">正在加载…</p>}
      {ongoing !== null && ongoing.length === 0 && <p className="empty" role="status">没有进行中的会话</p>}
      {(ongoing ?? []).map((s) => (
        <div className="list-item card" key={s.id} style={{ padding: 14, marginTop: 10, cursor: "pointer" }} onClick={() => openSession(s.id)}>
          <div>
            <div className="t">{PRACTICE_SOURCE_LABEL[s.source]} · {isoTime(s.createdAt)}</div>
            <div className="meta">{JSON.stringify(s.context ?? {})}</div>
          </div>
          <span className="badge amber">继续</span>
        </div>
      ))}
    </div>
  );
}

export default function PracticePage() {
  return (
    <Shell>
      <PracticeContent />
    </Shell>
  );
}
```

- [ ] **Step 2: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 3: 手工验证**（需 question-service + career-service 已实现并启动）

- 首页选择职位/简历 → 「题库推荐」创建会话进入逐题视图；进度徽章（1/2/3…）随作答变色。
- 作答提交 → AI 批改卡渲染：得分进度条、verdict 徽章（良好=绿/部分达成=amber/不及格=红）、答得好/遗漏点/对照/建议/要点各节；「查看参考答案」折叠展开（未作答前该题不显示任何参考答案字段）。
- 自评三按钮 → 徽章更新；AI 题作答后出现「采纳入题库」→ toast 成功并显示「已入库」徽章。
- 「AI 生题」→ 关联职位 + 选题型 → 生成后自动进入会话，题目带「AI 生成」徽章与溯源折叠块；无 AI key 时 toast 失败文案且不产生会话。
- 批改失败场景（无 AI key）→ 显示"批改失败可重试"与「重试批改」；重试返回 409 时 toast"作答已保存；AI 批改暂不可用，可直接自评后继续"。
- 结束会话（含未答题目时 confirm）→ 状态变已结束，作答与自评控件隐藏；`/practice?session={id}` 直达恢复有效。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 刷题页推荐AI生题逐题作答批改自评与采纳"
```

---

### Task 9: 错题复盘页 app/review（错题本 + category 正确率 + source 溯源统计 + 重练）

**Files:**
- Modify: `springcloud-v2/web/app/review/page.tsx`（整文件替换骨架）

**Interfaces:**
- Consumes（Consumes 汇总第 3 节）:
  - `GET /questions/practice/review?source?&limit=50` → `ReviewView`（统计口径按计划③：categoryAccuracy 仅统计题库题已自评 record；sourceBreakdown 按会话 source 聚合）
  - `POST /questions/practice-sessions` body `{source:"MANUAL", questionIds:[…]}`（错题重练：仅题库题有 `questionId`；DISABLED 题返回 400 `QUESTION_NOT_PRACTICABLE` 提示）
  - 重练成功后跳转 `/practice?session={id}`（Task 8 已支持该参数）。

- [ ] **Step 1: 整文件替换 review/page.tsx**

创建 `springcloud-v2/web/app/review/page.tsx`：

```tsx
"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { get, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  DIFFICULTY_LABEL, Difficulty, PRACTICE_SOURCE_LABEL, PracticeRecordView,
  PracticeSource, QUESTION_TYPE_LABEL, QuestionType, ReviewView, SELF_RATING_LABEL,
  SelfRating, VERDICT_LABEL, normalizePracticeSession, normalizeReview,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const SOURCE_FILTERS: { value: PracticeSource | ""; label: string }[] = [
  { value: "", label: "全部来源" },
  { value: "BANK_RECOMMEND", label: PRACTICE_SOURCE_LABEL.BANK_RECOMMEND },
  { value: "AI_GENERATED", label: PRACTICE_SOURCE_LABEL.AI_GENERATED },
  { value: "MANUAL", label: PRACTICE_SOURCE_LABEL.MANUAL },
];

function ReviewContent() {
  const router = useRouter();
  const [source, setSource] = useState<PracticeSource | "">("");
  const [review, setReview] = useState<ReviewView | null>(null);
  const [failed, setFailed] = useState(false);
  const [replayingId, setReplayingId] = useState("");

  const load = useCallback(() => {
    const query = source ? `?source=${source}&limit=50` : "?limit=50";
    get<unknown>(`/questions/practice/review${query}`)
      .then((raw) => {
        setReview(normalizeReview(raw));
        setFailed(false);
      })
      .catch((e) => {
        setFailed(true);
        showToast((e as Error).message, true);
      });
  }, [source]);
  useEffect(load, [load]);

  async function replay(r: PracticeRecordView) {
    if (!r.questionId) return;
    setReplayingId(r.id);
    try {
      const raw = await post<unknown>("/questions/practice-sessions", {
        source: "MANUAL",
        questionIds: [r.questionId],
      });
      const s = normalizePracticeSession(raw);
      router.push(`/practice?session=${encodeURIComponent(s.id)}`);
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setReplayingId("");
    }
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>错题复盘</h1>
        <p className="hint">FUZZY / FAILED 自评的错题聚合重练；category 正确率、来源（JD/简历/推荐）分布与薄弱标签帮你定位短板。</p>
      </header>

      <div className="toolbar">
        {SOURCE_FILTERS.map((item) => (
          <button key={item.value} className={source === item.value ? "btn-sm" : "ghost btn-sm"} onClick={() => setSource(item.value)}>
            {item.label}
          </button>
        ))}
        <span className="hint">统计口径：正确率仅统计题库题且已自评的作答。</span>
      </div>

      {failed && <p className="empty" role="status">统计加载失败，请确认 question-service 可用后重试</p>}
      {!failed && review === null && <p className="hint" role="status">正在加载统计…</p>}

      {review && (
        <>
          <div className="stat-row">
            <div className="stat"><dt className="k">错题数</dt><dd className="v">{review.wrongRecords.length}</dd></div>
            <div className="stat"><dt className="k">薄弱标签</dt><dd className="v">{review.weakTags.length}</dd></div>
          </div>

          <div className="grid-2">
            <section className="card" style={{ padding: 16 }}>
              <div className="section-title" style={{ marginTop: 0 }}>分类正确率</div>
              {review.categoryAccuracy.length === 0 && <p className="hint">暂无数据（先去刷题并自评）</p>}
              <ul className="ai-plain">
                {review.categoryAccuracy.map((item) => (
                  <li key={item.category}>
                    <div className="match-row">
                      <span style={{ minWidth: 90 }}>{item.category}</span>
                      <span className="match-bar"><i style={{ width: `${Math.round(item.accuracy * 100)}%` }} /></span>
                      <span className="hint">{Math.round(item.accuracy * 100)}%（{item.mastered}/{item.total}）</span>
                    </div>
                  </li>
                ))}
              </ul>
            </section>
            <section className="card" style={{ padding: 16 }}>
              <div className="section-title" style={{ marginTop: 0 }}>来源分布</div>
              {review.sourceBreakdown.length === 0 && <p className="hint">暂无数据</p>}
              <table className="table">
                <thead><tr><th>来源</th><th>总数</th><th>已掌握</th><th>模糊</th><th>未掌握</th></tr></thead>
                <tbody>
                  {review.sourceBreakdown.map((item) => (
                    <tr key={item.source}>
                      <td>{PRACTICE_SOURCE_LABEL[item.source as PracticeSource] ?? item.source}</td>
                      <td>{item.total}</td><td>{item.mastered}</td><td>{item.fuzzy}</td><td>{item.failed}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {review.weakTags.length > 0 && (
                <>
                  <div className="section-title">薄弱标签（错题频次 Top5）</div>
                  <div className="ai-chips">
                    {review.weakTags.map((item) => <span className="badge red" key={item.tag}>{item.tag} × {item.count}</span>)}
                  </div>
                </>
              )}
            </section>
          </div>

          <div className="section-head">
            <h2 className="section-title">错题本（{review.wrongRecords.length}）</h2>
            <p className="hint">按作答时间倒序，最多 50 条；题库题可一键重练。</p>
          </div>
          {review.wrongRecords.length === 0 && <p className="empty" role="status">太棒了，当前筛选下没有错题</p>}
          {review.wrongRecords.map((r) => (
            <article className="card" key={r.id} style={{ padding: 16, marginTop: 12 }}>
              <div style={{ display: "flex", justifyContent: "space-between", gap: 10, flexWrap: "wrap", alignItems: "center" }}>
                <div style={{ minWidth: 0 }}>
                  <div className="ai-chips">
                    <span className="badge">{QUESTION_TYPE_LABEL[r.type as QuestionType] ?? r.type}</span>
                    <span className={`badge ${r.difficulty === "HARD" ? "red" : r.difficulty === "MEDIUM" ? "amber" : "green"}`}>
                      {DIFFICULTY_LABEL[r.difficulty as Difficulty] ?? r.difficulty}
                    </span>
                    <span className={`badge ${r.selfRating === "FAILED" ? "red" : "amber"}`}>
                      {r.selfRating ? SELF_RATING_LABEL[r.selfRating] : "未自评"}
                    </span>
                    {r.questionId === null && <span className="badge amber">AI 生成题</span>}
                    {r.aiFeedback && (
                      <span className={`badge ${r.aiFeedback.verdict === "GOOD" ? "green" : r.aiFeedback.verdict === "POOR" ? "red" : "amber"}`}>
                        批改 {r.aiFeedback.score} · {VERDICT_LABEL[r.aiFeedback.verdict] ?? r.aiFeedback.verdict}
                      </span>
                    )}
                  </div>
                  <h3 style={{ margin: "8px 0 4px" }}>{r.title}</h3>
                  <p className="hint" style={{ margin: 0 }}>作答于 {r.answeredAt ? new Date(r.answeredAt * 1000).toLocaleString("zh-CN") : "—"}</p>
                </div>
                {r.questionId && (
                  <button className="btn-sm" onClick={() => replay(r)} disabled={replayingId === r.id}>
                    {replayingId === r.id ? "创建中…" : "重练此题"}
                  </button>
                )}
              </div>
              <details style={{ marginTop: 8 }}>
                <summary className="hint" style={{ cursor: "pointer" }}>展开我的作答与批改</summary>
                <p className="pre-wrap" style={{ marginTop: 8 }}><b>我的作答：</b>{r.userAnswer}</p>
                {r.aiFeedback && (
                  <div className="ai-card">
                    {r.aiFeedback.gaps.length > 0 && (
                      <>
                        <h4>遗漏 / 错误点</h4>
                        <ul className="ai-list">{r.aiFeedback.gaps.map((item, i) => <li key={i}>{item}</li>)}</ul>
                      </>
                    )}
                    {r.aiFeedback.suggestions.length > 0 && (
                      <>
                        <h4>改进建议</h4>
                        <ul className="ai-list">{r.aiFeedback.suggestions.map((item, i) => <li key={i}>{item}</li>)}</ul>
                      </>
                    )}
                  </div>
                )}
                {r.referenceAnswer && (
                  <>
                    <p className="hint" style={{ marginTop: 8 }}><b>参考答案：</b></p>
                    <p className="pre-wrap">{r.referenceAnswer}</p>
                  </>
                )}
              </details>
            </article>
          ))}
        </>
      )}
    </div>
  );
}

export default function ReviewPage() {
  return (
    <Shell>
      <ReviewContent />
    </Shell>
  );
}
```

- [ ] **Step 2: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 3: 手工验证**（需 question-service 已实现并启动，且已有自评数据）

- 来源筛选四个 chip 切换 → 请求携带 `source` 参数，统计与错题列表随之变化。
- 分类正确率进度条按 accuracy 渲染；来源分布表三行数据与后端一致；薄弱标签显示频次。
- 错题卡片展开 → 我的作答/AI 批改遗漏点/改进建议/参考答案依次渲染；题库题有「重练此题」，AI 题只显示「AI 生成题」徽章无按钮。
- 「重练此题」→ 跳转 `/practice?session=…` 直接进入单题 MANUAL 会话；题目已被下架时 toast 显示后端 400 文案。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 错题复盘页错题本统计溯源与重练"
```

---

### Task 10: 管理端题库管理（app/admin QuestionsSection）

**Files:**
- Create: `springcloud-v2/web/app/admin/QuestionsSection.tsx`
- Modify: `springcloud-v2/web/app/admin/page.tsx`（追加 tab）

**Interfaces:**
- Consumes（Consumes 汇总第 3/6 节，admin-service 透传）:
  - `GET /admin/questions/stats` → `QuestionStatsView`
  - `GET /admin/questions?status?&type?&category?&keyword?&page=&size=` → `QuestionPageView`
  - `POST /admin/questions`（QuestionCommand）、`GET/PATCH/DELETE /admin/questions/{id}`
  - `POST /admin/questions/{id}/publish | /disable`（幂等）
  - 组件结构对齐现有 `GlobalKbSection.tsx`（默认导出 + 自管数据 + showToast 错误提示）。

- [ ] **Step 1: 创建 QuestionsSection.tsx**

创建 `springcloud-v2/web/app/admin/QuestionsSection.tsx`：

```tsx
"use client";

/**
 * 题库管理：刷题题库 CRUD、发布/下架与统计。
 * 数据经 admin-service 透传 question-service（形状 = 计划③ Produces 第 4 节管理端）。
 */
import { useCallback, useEffect, useState } from "react";
import { asArray, asRecord, del, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  DIFFICULTIES, DIFFICULTY_LABEL, QUESTION_TYPES, QUESTION_TYPE_LABEL,
  QuestionType, QuestionView, normalizeQuestion,
} from "@/lib/career";
import { showToast } from "../components/Toast";

interface QuestionStats {
  total: number; draft: number; published: number; disabled: number;
  byType: Record<string, number>; byCategory: Record<string, number>;
}

interface QuestionPage {
  items: QuestionView[]; total: number; page: number; size: number;
}

const PAGE_SIZE = 20;

function emptyForm() {
  return { title: "", content: "", type: "CONCEPT" as QuestionType, category: "", difficulty: "MEDIUM", tags: "", referenceAnswer: "", status: "DRAFT" };
}

function QuestionsSection() {
  const [stats, setStats] = useState<QuestionStats | null>(null);
  const [pageData, setPageData] = useState<QuestionPage | null>(null);
  const [page, setPage] = useState(0);
  const [filter, setFilter] = useState({ status: "", type: "", category: "", keyword: "" });
  const [editing, setEditing] = useState<QuestionView | null>(null);
  const [form, setForm] = useState(emptyForm());
  const [isNew, setIsNew] = useState(false);
  const [busy, setBusy] = useState(false);

  const loadStats = useCallback(() => {
    get<unknown>("/admin/questions/stats")
      .then((raw) => {
        const r = asRecord(raw);
        setStats({
          total: Number(r.total ?? 0) || 0, draft: Number(r.draft ?? 0) || 0,
          published: Number(r.published ?? 0) || 0, disabled: Number(r.disabled ?? 0) || 0,
          byType: (asRecord(r.byType) as Record<string, number>) ?? {},
          byCategory: (asRecord(r.byCategory) as Record<string, number>) ?? {},
        });
      })
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  const loadList = useCallback(() => {
    const params = new URLSearchParams();
    if (filter.status) params.set("status", filter.status);
    if (filter.type) params.set("type", filter.type);
    if (filter.category) params.set("category", filter.category);
    if (filter.keyword) params.set("keyword", filter.keyword);
    params.set("page", String(page));
    params.set("size", String(PAGE_SIZE));
    get<unknown>(`/admin/questions?${params.toString()}`)
      .then((raw) => {
        const r = asRecord(raw);
        setPageData({
          items: asArray(r.items).map(normalizeQuestion),
          total: Number(r.total ?? 0) || 0,
          page: Number(r.page ?? 0) || 0,
          size: Number(r.size ?? PAGE_SIZE) || PAGE_SIZE,
        });
      })
      .catch((e) => showToast((e as Error).message, true));
  }, [filter, page]);

  useEffect(() => { loadStats(); }, [loadStats]);
  useEffect(() => { loadList(); }, [loadList]);

  function openCreate() {
    setIsNew(true);
    setForm(emptyForm());
    setEditing({} as QuestionView);
  }

  function openEdit(q: QuestionView) {
    setIsNew(false);
    setForm({
      title: q.title, content: q.content, type: (q.type as QuestionType) ?? "CONCEPT",
      category: q.category, difficulty: (q.difficulty as "EASY" | "MEDIUM" | "HARD") ?? "MEDIUM",
      tags: q.tags.join(","), referenceAnswer: q.referenceAnswer ?? "", status: q.status === "PUBLISHED" ? "PUBLISHED" : "DRAFT",
    });
    setEditing(q);
  }

  async function save() {
    if (!form.title.trim()) { showToast("题目标题必填（≤200 字）", true); return; }
    const tagList = form.tags.split(/[,，]/).map((t) => t.trim()).filter(Boolean);
    const body = {
      title: form.title.trim(),
      content: form.content.trim() || undefined,
      type: form.type,
      category: form.category.trim() || undefined,
      difficulty: form.difficulty,
      tags: tagList.length ? tagList : undefined,
      referenceAnswer: form.referenceAnswer.trim() || undefined,
      status: form.status,
    };
    setBusy(true);
    try {
      if (isNew) {
        await post("/admin/questions", body);
        showToast("题目已创建");
      } else if (editing) {
        await patch(`/admin/questions/${editing.id}`, body);
        showToast("题目已保存");
      }
      setEditing(null);
      loadList();
      loadStats();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setBusy(false);
    }
  }

  async function toggleStatus(q: QuestionView) {
    const target = q.status === "PUBLISHED" ? "disable" : "publish";
    try {
      await post(`/admin/questions/${q.id}/${target}`);
      showToast(target === "publish" ? "已发布" : "已下架");
      loadList();
      loadStats();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function remove(q: QuestionView) {
    if (!window.confirm(`确定删除题目「${q.title}」？`)) return;
    try {
      await del(`/admin/questions/${q.id}`);
      showToast("题目已删除");
      loadList();
      loadStats();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  const totalPages = pageData ? Math.max(1, Math.ceil(pageData.total / PAGE_SIZE)) : 1;

  return (
    <section>
      <div className="stat-row">
        <div className="stat"><dt className="k">总题数</dt><dd className="v">{stats?.total ?? "—"}</dd></div>
        <div className="stat"><dt className="k">草稿</dt><dd className="v">{stats?.draft ?? "—"}</dd></div>
        <div className="stat"><dt className="k">已发布</dt><dd className="v">{stats?.published ?? "—"}</dd></div>
        <div className="stat"><dt className="k">已下架</dt><dd className="v">{stats?.disabled ?? "—"}</dd></div>
      </div>
      {stats && (
        <p className="hint">
          按类型：{Object.entries(stats.byType).map(([key, count]) => `${QUESTION_TYPE_LABEL[key as QuestionType] ?? key} ${count}`).join(" · ") || "—"}
        </p>
      )}
      {stats && Object.keys(stats.byCategory).length > 0 && (
        <p className="hint">按方向：{Object.entries(stats.byCategory).map(([key, count]) => `${key} ${count}`).join(" · ")}</p>
      )}

      {editing !== null && (
        <div className="card" style={{ padding: 16, marginBottom: 14 }}>
          <div className="section-title" style={{ marginTop: 0 }}>{isNew ? "新建题目" : `编辑题目`}</div>
          <div className="form-grid">
            <label style={{ gridColumn: "1 / -1" }}>标题 *（≤200 字）<input value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} /></label>
            <label>题型<select value={form.type} onChange={(e) => setForm({ ...form, type: e.target.value as QuestionType })}>
              {QUESTION_TYPES.map((t) => <option key={t} value={t}>{QUESTION_TYPE_LABEL[t]}</option>)}
            </select></label>
            <label>岗位方向 / 分类<input value={form.category} onChange={(e) => setForm({ ...form, category: e.target.value })} placeholder="如 后端开发" /></label>
            <label>难度<select value={form.difficulty} onChange={(e) => setForm({ ...form, difficulty: e.target.value as "EASY" | "MEDIUM" | "HARD" })}>
              {DIFFICULTIES.map((d) => <option key={d} value={d}>{DIFFICULTY_LABEL[d]}</option>)}
            </select></label>
            <label>状态<select value={form.status} onChange={(e) => setForm({ ...form, status: e.target.value })}>
              <option value="DRAFT">草稿</option>
              <option value="PUBLISHED">发布</option>
            </select></label>
            <label style={{ gridColumn: "1 / -1" }}>标签（逗号分隔）<input value={form.tags} onChange={(e) => setForm({ ...form, tags: e.target.value })} placeholder="Java, 集合, Redis" /></label>
            <label style={{ gridColumn: "1 / -1" }}>题目内容（Markdown）<textarea className="pre-wrap" rows={4} value={form.content} onChange={(e) => setForm({ ...form, content: e.target.value })} /></label>
            <label style={{ gridColumn: "1 / -1" }}>参考答案（Markdown）<textarea className="pre-wrap" rows={6} value={form.referenceAnswer} onChange={(e) => setForm({ ...form, referenceAnswer: e.target.value })} /></label>
          </div>
          <div className="toolbar" style={{ margin: 0 }}>
            <button onClick={save} disabled={busy}>{busy ? "保存中…" : "保存"}</button>
            <button className="ghost" onClick={() => setEditing(null)}>取消</button>
          </div>
        </div>
      )}

      <div className="toolbar">
        <select value={filter.status} onChange={(e) => { setFilter({ ...filter, status: e.target.value }); setPage(0); }}>
          <option value="">全部状态</option>
          <option value="DRAFT">草稿</option>
          <option value="PUBLISHED">已发布</option>
          <option value="DISABLED">已下架</option>
        </select>
        <select value={filter.type} onChange={(e) => { setFilter({ ...filter, type: e.target.value }); setPage(0); }}>
          <option value="">全部题型</option>
          {QUESTION_TYPES.map((t) => <option key={t} value={t}>{QUESTION_TYPE_LABEL[t]}</option>)}
        </select>
        <input value={filter.category} onChange={(e) => { setFilter({ ...filter, category: e.target.value }); setPage(0); }} placeholder="分类筛选" style={{ width: 140 }} />
        <input value={filter.keyword} onChange={(e) => { setFilter({ ...filter, keyword: e.target.value }); setPage(0); }} placeholder="标题关键词" style={{ width: 180 }} />
        <span style={{ flex: 1 }} />
        <button className="btn-sm" onClick={openCreate}>+ 新建题目</button>
      </div>

      <table className="table">
        <thead><tr><th>标题</th><th>题型</th><th>分类</th><th>难度</th><th>来源</th><th>状态</th><th>操作</th></tr></thead>
        <tbody>
          {(pageData?.items ?? []).map((q) => (
            <tr key={q.id}>
              <td><strong>{q.title}</strong><small style={{ display: "block", color: "var(--text-dim)" }}>{q.tags.join("、")}</small></td>
              <td>{QUESTION_TYPE_LABEL[q.type as QuestionType] ?? q.type}</td>
              <td>{q.category || "—"}</td>
              <td>{DIFFICULTY_LABEL[q.difficulty as "EASY" | "MEDIUM" | "HARD"] ?? q.difficulty}</td>
              <td>{q.source === "AI_ADOPTED" ? "AI 采纳" : "人工"}</td>
              <td><span className={`badge ${q.status === "PUBLISHED" ? "green" : q.status === "DISABLED" ? "red" : ""}`}>{q.status === "PUBLISHED" ? "已发布" : q.status === "DISABLED" ? "已下架" : "草稿"}</span></td>
              <td>
                <div style={{ display: "flex", gap: 6 }}>
                  <button className="ghost btn-sm" onClick={() => openEdit(q)}>编辑</button>
                  {q.status !== "DISABLED" && (
                    <button className="ghost btn-sm" onClick={() => toggleStatus(q)}>{q.status === "PUBLISHED" ? "下架" : "发布"}</button>
                  )}
                  <button className="ghost btn-sm" onClick={() => remove(q)}>删除</button>
                </div>
              </td>
            </tr>
          ))}
          {pageData !== null && pageData.items.length === 0 && (
            <tr><td colSpan={7} style={{ textAlign: "center", color: "var(--text-faint)", padding: 24 }}>没有匹配的题目</td></tr>
          )}
        </tbody>
      </table>

      {pageData && (
        <div className="toolbar">
          <span className="hint">共 {pageData.total} 题 · 第 {pageData.page + 1}/{totalPages} 页</span>
          <span style={{ flex: 1 }} />
          <button className="ghost btn-sm" disabled={page <= 0} onClick={() => setPage(page - 1)}>上一页</button>
          <button className="ghost btn-sm" disabled={page >= totalPages - 1} onClick={() => setPage(page + 1)}>下一页</button>
        </div>
      )}
    </section>
  );
}

export default QuestionsSection;
```

- [ ] **Step 2: admin/page.tsx 追加 tab（4 处精确修改）**

1. import 区（`import GlobalKbSection from "./GlobalKbSection";` 之后）追加：

```tsx
import QuestionsSection from "./QuestionsSection";
```

2. `type SectionKey = "overview" | "users" | "plans" | "scenarios" | "config" | "ai" | "gkb";` 改为：

```tsx
type SectionKey = "overview" | "users" | "plans" | "scenarios" | "config" | "ai" | "gkb" | "questions";
```

3. `SECTIONS` 数组末尾（`gkb` 项之后）追加：

```tsx
  { key: "questions", label: "题库管理", desc: "刷题题库 CRUD、发布下架与统计" },
```

4. 渲染分支（`{tab === "gkb" && <GlobalKbSection />}` 之后）追加：

```tsx
        {tab === "questions" && <QuestionsSection />}
```

- [ ] **Step 3: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 4: 手工验证**（需 admin-service 与 question-service 已实现并启动，管理员账号登录）

- 管理后台出现「题库管理」tab → 统计卡与按类型/按分类汇总渲染。
- 新建题目（全字段）→ 列表出现「草稿」徽章；「发布」→ 绿徽章且 stats 已发布 +1。
- 编辑回填所有字段（tags 逗号串还原）；保存后列表更新。
- 筛选（状态/题型/分类/关键词）与分页（上一页/下一页在边界禁用）生效。
- 删除需 confirm；下架后的题不可再被推荐或手动组卷（回归 question-service `QUESTION_NOT_PRACTICABLE`）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 管理端题库管理Tab与CRUD发布统计"
```

---

### Task 11: 全局智能体悬浮入口（lib/assistant.ts + AssistantDock 全局挂载）

**Files:**
- Create: `springcloud-v2/web/lib/assistant.ts`
- Create: `springcloud-v2/web/app/components/AssistantDock.tsx`
- Modify: `springcloud-v2/web/app/components/Providers.tsx`（挂载 dock）
- Modify: `springcloud-v2/web/app/globals.css`（末尾追加）

**Interfaces:**
- Consumes（Consumes 汇总第 5 节草案合同——**实现前必须与计划④ Produces 逐字段对齐；计划④字段名不同时以计划④为准，同步修改本 Task 两个新文件即可，挂载方式与页面结构不变**）:
  - `POST /ai/assistant/sessions`、`GET/POST /ai/assistant/sessions/{id}/messages`
  - `POST /ai/assistant/sessions/{id}/messages/{messageId}/tools/{callId}/confirm`（高危动作确认执行）
  - `AssistantMessage.toolCalls` 渲染工具卡片；`PENDING_CONFIRM` 显示确认按钮；`EXECUTED` 的 `generate_question_set`（携带 `args.sessionId` 时）跳 `/practice?session=…`、`create_mock_interview` 跳 `/live`、`generate_briefing`（携带 `args.applicationId` 时）跳 `/interview-prep?application=…`。
- Produces: `AssistantDock` 在 `Providers` 内全局挂载（含 login 页之外的所有页面；未登录时组件返回 null）——这是本计划对其他页面的唯一暴露面，页面无需自行集成。

- [ ] **Step 1: 创建 lib/assistant.ts**

创建 `springcloud-v2/web/lib/assistant.ts`：

```ts
/**
 * 全局智能体 API 封装（草案合同）。
 * ⚠ assistant 后端由计划④落地：本文件按规格第 6 节推导的形状实现。
 * 实现本 Task 时若计划④已定稿，字段名以计划④ Produces 为最终合同并在此对齐。
 */
import { asArray, asRecord, get, post, toEpochSeconds } from "./api";
import { strOf, newRequestId } from "./career";

export interface ToolCallView {
  id: string;
  tool: string;
  status: "EXECUTED" | "PENDING_CONFIRM" | "FAILED";
  args: Record<string, unknown>;
  summary: string;
  error: string | null;
}

export interface AssistantMessage {
  id: string;
  role: "user" | "assistant";
  content: string;
  toolCalls: ToolCallView[];
  createdAt: number;
}

export const ASSISTANT_TOOLS = [
  "search_knowledge", "get_position", "get_resume_profile", "get_application_status",
  "generate_question_set", "recommend_questions", "create_mock_interview", "generate_briefing",
] as const;

export const TOOL_LABEL: Record<string, string> = {
  search_knowledge: "检索知识库",
  get_position: "查询职位",
  get_resume_profile: "查询简历档案",
  get_application_status: "查询申请进度",
  generate_question_set: "生成题组",
  recommend_questions: "推荐题目",
  create_mock_interview: "创建模拟面试",
  generate_briefing: "生成前情提要",
};

function normalizeToolCall(raw: unknown): ToolCallView {
  const r = asRecord(raw);
  const status = r.status;
  return {
    id: strOf(r.id, `call-${Math.random().toString(36).slice(2, 8)}`),
    tool: strOf(r.tool),
    status: status === "PENDING_CONFIRM" || status === "FAILED" ? status : "EXECUTED",
    args: asRecord(r.args),
    summary: strOf(r.summary),
    error: typeof r.error === "string" && r.error ? r.error : null,
  };
}

export function normalizeAssistantMessage(raw: unknown): AssistantMessage {
  const r = asRecord(raw);
  return {
    id: strOf(r.id, `msg-${Math.random().toString(36).slice(2, 8)}`),
    role: r.role === "user" ? "user" : "assistant",
    content: strOf(r.content),
    toolCalls: asArray(r.toolCalls).map(normalizeToolCall),
    createdAt: toEpochSeconds(r.createdAt) ?? 0,
  };
}

export function normalizeAssistantMessages(raw: unknown): AssistantMessage[] {
  return asArray(raw).map(normalizeAssistantMessage);
}

export async function createSession(): Promise<string> {
  const raw = await post<unknown>("/ai/assistant/sessions", {});
  return strOf(asRecord(raw).id);
}

export async function fetchMessages(sessionId: string): Promise<AssistantMessage[]> {
  const raw = await get<unknown>(`/ai/assistant/sessions/${sessionId}/messages`);
  return normalizeAssistantMessages(raw);
}

export async function sendMessage(sessionId: string, content: string): Promise<AssistantMessage> {
  const raw = await post<unknown>(`/ai/assistant/sessions/${sessionId}/messages`, {
    requestId: newRequestId(),
    content,
  });
  return normalizeAssistantMessage(raw);
}

/** 高危动作确认执行（规格第 6 节：先预览卡片、确认后执行） */
export async function confirmToolCall(sessionId: string, messageId: string, callId: string): Promise<AssistantMessage> {
  const raw = await post<unknown>(
    `/ai/assistant/sessions/${sessionId}/messages/${messageId}/tools/${callId}/confirm`,
    {},
  );
  return normalizeAssistantMessage(raw);
}
```

注意：若计划④把 `toolCallsJson` 中的参数字段命名为 `params`/`arguments`、状态字段命名为 `state`、历史消息端点路径不同等，仅需调整 `normalizeToolCall`/`normalizeAssistantMessage` 的字段读取与对应 fetch 路径；页面组件结构不变。

- [ ] **Step 2: 创建 AssistantDock.tsx**

创建 `springcloud-v2/web/app/components/AssistantDock.tsx`：

```tsx
"use client";

/**
 * 全局 AI 智能体悬浮入口：右下角 FAB + 对话浮层。
 * 渲染工具调用卡片（溯源"AI 做了什么"）与高危动作确认卡片，确认后引导跳转对应页面。
 */
import { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { useAuth } from "@/lib/auth";
import { errText } from "@/lib/format";
import {
  AssistantMessage, TOOL_LABEL, confirmToolCall, createSession,
  fetchMessages, sendMessage,
} from "@/lib/assistant";
import { showToast } from "./Toast";

const SESSION_KEY = "assistant-session";

/** 工具执行成功后的引导跳转（args 按草案合同字段） */
const TOOL_TARGET: Record<string, { href: (args: Record<string, unknown>) => string; label: string }> = {
  generate_question_set: {
    href: (args) => `/practice${typeof args.sessionId === "string" && args.sessionId ? `?session=${encodeURIComponent(args.sessionId)}` : ""}`,
    label: "去刷题",
  },
  create_mock_interview: { href: () => "/live", label: "去面试" },
  generate_briefing: {
    href: (args) => `/interview-prep${typeof args.applicationId === "string" && args.applicationId ? `?application=${encodeURIComponent(args.applicationId)}` : ""}`,
    label: "查看轮次",
  },
  recommend_questions: { href: () => "/practice", label: "去刷题" },
};

function ToolCallCard({
  message,
  call,
  confirmingId,
  onConfirm,
  onJump,
}: {
  message: AssistantMessage;
  call: { id: string; tool: string; status: "EXECUTED" | "PENDING_CONFIRM" | "FAILED"; args: Record<string, unknown>; summary: string; error: string | null };
  confirmingId: string;
  onConfirm: (message: AssistantMessage, callId: string) => void;
  onJump: (tool: string, args: Record<string, unknown>) => void;
}) {
  const target = TOOL_TARGET[call.tool];
  return (
    <div className="assistant-tool">
      <div className="assistant-tool-head">
        <span className="badge">{TOOL_LABEL[call.tool] ?? call.tool}</span>
        {call.status === "EXECUTED" && <span className="badge green">已执行</span>}
        {call.status === "PENDING_CONFIRM" && <span className="badge amber">待确认</span>}
        {call.status === "FAILED" && <span className="badge red">失败</span>}
      </div>
      {call.summary && <p className="hint">{call.summary}</p>}
      {call.error && <p className="hint" style={{ color: "var(--red)" }}>{call.error}</p>}
      <div className="assistant-tool-actions">
        {call.status === "PENDING_CONFIRM" && (
          <button className="btn-sm" disabled={confirmingId === call.id} onClick={() => onConfirm(message, call.id)}>
            {confirmingId === call.id ? "执行中…" : "确认执行"}
          </button>
        )}
        {call.status === "EXECUTED" && target && (
          <button className="ghost btn-sm" onClick={() => onJump(call.tool, call.args)}>{target.label}</button>
        )}
      </div>
    </div>
  );
}

export default function AssistantDock() {
  const router = useRouter();
  const { token } = useAuth();
  const [open, setOpen] = useState(false);
  const [sessionId, setSessionId] = useState("");
  const [messages, setMessages] = useState<AssistantMessage[]>([]);
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [confirmingId, setConfirmingId] = useState("");
  const bottomRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (typeof window === "undefined") return;
    setSessionId(window.localStorage.getItem(SESSION_KEY) ?? "");
  }, []);

  // 展开时拉历史（草案合同：GET messages 返回全量历史）
  useEffect(() => {
    if (!open || !sessionId) return;
    fetchMessages(sessionId).then(setMessages).catch(() => setMessages([]));
  }, [open, sessionId]);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: "smooth" });
  }, [messages, open]);

  async function ensureSession(): Promise<string> {
    let sid = sessionId;
    if (!sid) {
      sid = await createSession();
      try { window.localStorage.setItem(SESSION_KEY, sid); } catch { /* 存储不可用时仅内存态 */ }
      setSessionId(sid);
    }
    return sid;
  }

  async function send() {
    const text = input.trim();
    if (!text || sending) return;
    setSending(true);
    setInput("");
    setMessages((prev) => [
      ...prev,
      { id: `local-${Date.now()}`, role: "user", content: text, toolCalls: [], createdAt: Math.floor(Date.now() / 1000) },
    ]);
    try {
      const sid = await ensureSession();
      const reply = await sendMessage(sid, text);
      setMessages((prev) => [...prev, reply]);
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setSending(false);
    }
  }

  async function confirm(message: AssistantMessage, callId: string) {
    if (!sessionId) return;
    setConfirmingId(callId);
    try {
      const reply = await confirmToolCall(sessionId, message.id, callId);
      setMessages((prev) => [...prev, reply]);
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setConfirmingId("");
    }
  }

  async function newSession() {
    try {
      const sid = await createSession();
      try { window.localStorage.setItem(SESSION_KEY, sid); } catch { /* ignore */ }
      setSessionId(sid);
      setMessages([]);
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  function jump(tool: string, args: Record<string, unknown>) {
    const target = TOOL_TARGET[tool];
    if (target) router.push(target.href(args));
  }

  // 未登录不渲染（Providers 同时包裹 login 页）
  if (!token) return null;

  return (
    <>
      {!open && (
        <button type="button" className="assistant-fab" onClick={() => setOpen(true)} aria-label="打开 AI 智能体">AI</button>
      )}
      {open && (
        <section className="card assistant-panel" aria-label="AI 智能体对话">
          <header className="assistant-head">
            <b>AI 智能体</b>
            <div style={{ display: "flex", gap: 6 }}>
              <button className="ghost btn-sm" onClick={newSession}>新会话</button>
              <button className="ghost btn-sm" onClick={() => setOpen(false)}>收起</button>
            </div>
          </header>
          <div className="assistant-messages">
            {messages.length === 0 && (
              <p className="hint">问我求职流程、系统使用方法，或让我直接为你生成题组、创建模拟面试、生成前情提要。涉及配额的动作会先给你预览卡片确认。</p>
            )}
            {messages.map((m) => (
              <div key={m.id} className={`assistant-msg${m.role === "user" ? " me" : ""}`}>
                {m.content && <p className="assistant-copy">{m.content}</p>}
                {m.toolCalls.map((call) => (
                  <ToolCallCard key={call.id} message={m} call={call} confirmingId={confirmingId} onConfirm={confirm} onJump={jump} />
                ))}
              </div>
            ))}
            {sending && <p className="hint" role="status">思考中…</p>}
            <div ref={bottomRef} />
          </div>
          <footer className="assistant-input">
            <textarea
              rows={2}
              value={input}
              placeholder="输入问题，Enter 发送，Shift+Enter 换行"
              onChange={(e) => setInput(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === "Enter" && !e.shiftKey) {
                  e.preventDefault();
                  send();
                }
              }}
            />
            <button onClick={send} disabled={sending || !input.trim()}>{sending ? "…" : "发送"}</button>
          </footer>
        </section>
      )}
    </>
  );
}
```

- [ ] **Step 3: Providers.tsx 挂载 dock**

修改 `springcloud-v2/web/app/components/Providers.tsx`——import 区追加：

```tsx
import AssistantDock from "./AssistantDock";
```

`Providers` 组件的返回 JSX：

```tsx
  return (
    <AuthProvider>
      <ScrollToTop />
      {children}
      <AssistantDock />
      <ToastHost />
    </AuthProvider>
  );
```

（仅在 `{children}` 与 `<ToastHost />` 之间插入 `<AssistantDock />`，其余不变。）

- [ ] **Step 4: globals.css 末尾追加浮层样式**

```css
/* ---------- 计划⑤：智能体悬浮入口 ---------- */
.assistant-fab {
  position: fixed;
  right: 22px;
  bottom: 22px;
  width: 52px;
  height: 52px;
  border-radius: 50%;
  background: var(--lime);
  color: #1b2815;
  font-weight: 800;
  font-size: 0.95rem;
  border: none;
  cursor: pointer;
  box-shadow: 0 6px 24px rgba(0, 0, 0, 0.25);
  z-index: 60;
}
.assistant-fab:hover { background: var(--lime-hover); color: #1b2815; }
.assistant-panel {
  position: fixed;
  right: 22px;
  bottom: 22px;
  width: min(420px, calc(100vw - 32px));
  height: min(560px, calc(100dvh - 90px));
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px;
  z-index: 60;
}
.assistant-head { display: flex; justify-content: space-between; align-items: center; }
.assistant-messages { flex: 1; overflow-y: auto; display: grid; gap: 10px; align-content: start; }
.assistant-msg {
  background: var(--bg-hover);
  border-radius: 10px;
  padding: 10px 12px;
  font-size: 0.9rem;
  max-width: 92%;
}
.assistant-msg.me { background: var(--accent-soft); margin-left: auto; }
.assistant-copy { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.65; }
.assistant-tool {
  margin-top: 8px;
  border: 1px dashed var(--border-strong);
  border-radius: 8px;
  padding: 8px;
  display: grid;
  gap: 6px;
}
.assistant-tool-head { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; }
.assistant-tool-actions { display: flex; gap: 6px; }
.assistant-input {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--border);
}
.assistant-input textarea { resize: none; }
```

- [ ] **Step 5: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 6: 手工验证**

- 未登录：login/register/pay 页无 FAB；登录后所有页面（home/prepare/kb/live/admin…）右下角出现「AI」FAB。
- 点开浮层 → 首次发送消息自动创建会话（localStorage `assistant-session`），乐观插入用户消息后出现助手回复；「新会话」清空并新建。
- 后端为草案合同实现时：返回带 `toolCalls` 的消息 → 工具卡片按 status 渲染徽章；`PENDING_CONFIRM` 卡片点「确认执行」→ 追加执行结果消息；`EXECUTED` 的 `generate_question_set`（args.sessionId）显示「去刷题」→ 跳转后刷题页直接进入该会话。
- **计划④联调对齐点**（后端就绪后回归）：若实际字段名/端点与本草案不同，按计划④ Produces 修正 `lib/assistant.ts` 后重跑本 Step 5/6。
- 无 AI key 降级：助手返回规则式提示文案（纯文本消息），页面不报错。

- [ ] **Step 7: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 全局智能体悬浮入口工具卡片与确认流"
```

---

### Task 12: 现有页面小改（prepare 绑定申请 + live 关联轮次 + report 题目来源）

**Files:**
- Modify: `springcloud-v2/web/app/prepare/page.tsx`（追加绑定申请入口）
- Modify: `springcloud-v2/web/app/live/page.tsx`（start 消息携带 application_id/round_id）
- Modify: `springcloud-v2/web/app/report/[id]/page.tsx`（展示关联申请与题目来源/命中分析）

**Interfaces:**
- Consumes:
  - 计划① Task 5（确定合同）：`InterviewView` 新增可空 `applicationId/roundId`；WebSocket `start` 命令新增可选 `application_id/round_id`（camel/snake 双向）。
  - `GET /career/applications`、`GET /career/companies`、`GET /career/positions`（prepare 绑定选择器）。
  - 假设合同（Consumes 第 7 节）：`reportJson` 可选 `sources`/`jdHits` 字段——缺失即隐藏，report-service 定稿后对齐字段名。
- 兼容性硬约束：三处改动在字段缺失/未绑定时不渲染任何新 UI，行为与旧版完全一致（live 不带 query 时 start 消息与旧版逐字节一致——`application_id/round_id` 均为 undefined 时 JSON.stringify 会自动省略该字段）。

- [ ] **Step 1: prepare 页追加绑定申请入口**

修改 `springcloud-v2/web/app/prepare/page.tsx`：

1. import 区追加（放在既有 import 之后）：

```tsx
import { asRecord, get } from "@/lib/api";
import {
  APP_STATUS_LABEL, ApplicationView, CompanyView, PositionView,
  normalizeApplications, normalizeCompanies, normalizePositions,
} from "@/lib/career";
```

（`get` 若已从 `@/lib/api` 导入则合并进既有 import 行；`asRecord` 同理。）

2. 在 `PrepareContent` 函数体内、`return (` 之前追加状态与加载逻辑：

```tsx
  // ---- 求职申请绑定（计划⑤）：仅前端上下文，不改备考会话请求合同 ----
  const [careerApps, setCareerApps] = useState<ApplicationView[]>([]);
  const [careerCompanies, setCareerCompanies] = useState<CompanyView[]>([]);
  const [careerPositions, setCareerPositions] = useState<PositionView[]>([]);
  const [boundAppId, setBoundAppId] = useState("");

  useEffect(() => {
    try { setBoundAppId(window.localStorage.getItem("prepare-bound-application") ?? ""); } catch { /* ignore */ }
    get<unknown>("/career/applications").then((raw) => setCareerApps(normalizeApplications(raw))).catch(() => {});
    get<unknown>("/career/companies").then((raw) => setCareerCompanies(normalizeCompanies(raw))).catch(() => {});
    get<unknown>("/career/positions").then((raw) => setCareerPositions(normalizePositions(raw))).catch(() => {});
  }, []);

  const careerCompanyNames = new Map(careerCompanies.map((c) => [c.id, c.name]));
  const careerPositionTitles = new Map(careerPositions.map((p) => [p.id, p.title]));
  const boundApp = careerApps.find((a) => a.id === boundAppId) ?? null;

  function bindApplication(id: string) {
    setBoundAppId(id);
    try {
      if (id) window.localStorage.setItem("prepare-bound-application", id);
      else window.localStorage.removeItem("prepare-bound-application");
    } catch { /* ignore */ }
  }
```

3. 在 `<header className="prepare-intro page-heading">…</header>` 之后、`<div className="prepare-layout">` 之前插入绑定卡片：

```tsx
      <section className="card" style={{ padding: 14, marginBottom: 16 }} aria-label="绑定求职申请">
        <div className="toolbar" style={{ margin: 0 }}>
          <label className="hint" style={{ display: "grid", gap: 4, minWidth: 300 }}>
            绑定求职申请（备考上下文）
            <select value={boundAppId} onChange={(e) => bindApplication(e.target.value)}>
              <option value="">不绑定</option>
              {careerApps.map((a) => (
                <option key={a.id} value={a.id}>
                  {careerCompanyNames.get(a.companyId) || "未知公司"} · {careerPositionTitles.get(a.positionId) || "未知职位"}（{APP_STATUS_LABEL[a.status]}）
                </option>
              ))}
            </select>
          </label>
          {boundApp && (
            <span className="badge green">已绑定：{careerPositionTitles.get(boundApp.positionId) || "未知职位"}</span>
          )}
          <span style={{ flex: 1 }} />
          {boundApp && (
            <a className="ghost btn-sm" href={`/interview-prep?application=${encodeURIComponent(boundApp.id)}`}>去准备该申请的轮次 ↗</a>
          )}
        </div>
      </section>
```

- [ ] **Step 2: live 页 start 消息携带关联字段**

修改 `springcloud-v2/web/app/live/page.tsx`：

1. 在 `const isMock = Boolean(scenarioId);` 之后追加（对齐既有 scenarioId 的 useState 惰性初始化模式）：

```tsx
  // 计划⑤：从面试准备页/智能体跳入时携带申请与轮次关联（start 命令可选字段）
  const [linked] = useState(() => {
    if (typeof window === "undefined") return { applicationId: "", roundId: "" };
    const params = new URLSearchParams(window.location.search);
    return {
      applicationId: params.get("application") || "",
      roundId: params.get("round") || "",
    };
  });
```

2. 将 `start()` 内的发送块：

```tsx
        ws.send({
          type: "start",
          title: isMock ? `模拟面试 · ${live.scenarioTitle || scenario?.title || ""} ${ts}` : `面试 ${ts}`,
          scenario_id: scenarioId || undefined,
        });
```

替换为：

```tsx
        ws.send({
          type: "start",
          title: isMock ? `模拟面试 · ${live.scenarioTitle || scenario?.title || ""} ${ts}` : `面试 ${ts}`,
          scenario_id: scenarioId || undefined,
          application_id: linked.applicationId || undefined,
          round_id: linked.roundId || undefined,
        });
```

（两个字段为 undefined 时 `JSON.stringify` 自动省略，start 消息与旧版完全一致——向后兼容。）

3. 在开始按钮/提示区域（`isMock` 提示段所在容器内）追加关联提示：

```tsx
              {linked.applicationId && (
                <p className="hint">已关联求职申请的轮次：本场出题将注入该职位的 JD 考察点与简历风险点，报告会包含命中分析。</p>
              )}
```

- [ ] **Step 3: report 页展示关联与来源**

修改 `springcloud-v2/web/app/report/[id]/page.tsx`：

1. `interface Detail` 增加：

```tsx
interface Detail {
  title: string;
  duration_sec: number;
  status: string;
  applicationId: string;
  roundId: string;
}
```

2. `interface ReportBody` 增加可选字段（假设合同，缺失即隐藏）：

```tsx
interface ReportBody {
  dimensions?: Dimension[];
  strengths?: string[];
  improvements?: string[];
  errors?: { quote: string; problem: string; correction: string }[];
  ideal_answers?: { question: string; ideal_answer: string; kb_refs?: string[] }[];
  sources?: string[];
  jdHits?: { requirement: string; hit: boolean; comment: string }[];
}
```

3. `normalizeDetail` 返回值增加两个字段（`interview` 解析处，InterviewView 为 camelCase）：

```tsx
function normalizeDetail(raw: unknown): Detail {
  const body = asRecord(raw);
  const interview = asRecord(body.interview ?? body);
  return {
    title: String(interview.title ?? "面试复盘"),
    duration_sec: Number(interview.durationSec ?? interview.duration_sec ?? 0) || 0,
    status: String(interview.status ?? ""),
    applicationId: String(interview.applicationId ?? ""),
    roundId: String(interview.roundId ?? ""),
  };
}
```

4. 在 `rep?.status === "ready"` 分支内、`.report-head` 卡片之后（`<div className="grid-2" …>` 之前）插入来源区块：

```tsx
          {detail?.applicationId && (
            <p className="hint" style={{ marginTop: 10 }}>已关联求职申请：本场出题注入了职位 JD 考察点与简历风险点（可在求职管道回溯该申请）。</p>
          )}
          {r.sources && r.sources.length > 0 && (
            <div className="ai-chips" style={{ marginTop: 10 }}>
              {r.sources.map((item, i) => <span className="badge" key={i}>{item}</span>)}
              <span className="hint">本次题目来源</span>
            </div>
          )}
          {r.jdHits && r.jdHits.length > 0 && (
            <div className="card" style={{ marginTop: 12, padding: 16 }}>
              <div className="section-title" style={{ marginTop: 0 }}>对 JD 要求点的命中情况</div>
              <ul className="ai-list">
                {r.jdHits.map((item, i) => (
                  <li key={i}>
                    <span className={`badge ${item.hit ? "green" : "red"}`}>{item.hit ? "命中" : "未命中"}</span>
                    {" "}{item.requirement}
                    {item.comment && <div className="hint">{item.comment}</div>}
                  </li>
                ))}
              </ul>
            </div>
          )}
```

- [ ] **Step 4: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过。

- [ ] **Step 5: 手工验证**

- prepare：绑定申请下拉加载管道申请；绑定后显示绿徽章与「去准备该申请的轮次」链接；清空绑定后刷新仍不绑定；发送备考消息功能不受影响（SendRequest 未改）。
- live：直接从工作台开始 → 与旧版行为一致（start 消息无 application_id/round_id 字段）；从面试准备页「关联模拟面试」进入 → 顶部出现关联提示，后端 `Interview.applicationId/roundId` 落库（查库或经报告页关联提示回归）。
- report：旧面试（无关联）渲染与旧版一致（不出现关联提示/来源/命中区块）；关联申请的面试 → 提示行出现；report-service 实现 `sources/jdHits` 后对应区块渲染，字段名不一致时仅需调整 ReportBody。
- 回归：kb/billing/account/admin 页无回归问题（本次未触碰）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/web; git commit -m "feat(web): 备考绑定申请实时面试关联轮次与报告来源展示"
```

---

### Task 13: 全量构建回归与端到端手工冒烟

**Files:**
- 无新文件（验证 Task）。

**Interfaces:**
- Consumes: 全部前序 Task 输出；计划①③后端服务（已实现并启动）；计划② AI key（可选，缺失走降级断言）；计划④（可选）。

- [ ] **Step 1: 全量构建**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 成功，无 TS 错误；`.next` 产物包含全部新路由（pipeline/positions/resumes/interview-prep/offers/onboarding/practice/review）。

- [ ] **Step 2: 端到端冒烟（依赖后端就绪；后端未就绪时记录阻塞项并在报告中注明）**

1. 建公司 → 建职位（贴 JD）→ AI 解析 → 匹配度与差距清单渲染。
2. 上传简历 → READY → 档案渲染；建申请挂简历 → 看板「意向」列。
3. 看板流转 意向→已投递→面试中；面试准备页建 TECH1 轮次 → 生成前情提要 → 「关联模拟面试」→ live 开始（确认 start 携带关联字段）→ 结束 → 报告页出现关联提示。
4. 管道继续流转至 Offer → offers 页录入 2 个 → AI 对比 → 接受其一 → 看板「已接受」→ 入职计划生成 → onboarding 页编辑 30/60/90 目标并保存。
5. practice：题库推荐会话走完 2 题（提交/批改/自评）→ AI 生题（若有 key）→ 采纳入库；review 页统计、来源分布、重练跳转。
6. admin：题库 CRUD/发布/下架/统计；下架题不可被推荐（practice 侧回归）。
7. 智能体：发消息让 AI "针对 XX 职位生成 5 题"→ 工具卡片 → 确认/直接执行 → 「去刷题」跳转会话（计划④就绪时）。
8. 会员页/账号页回归：配额扣减后 quota-chip 数字变化（resumeParse/offerCompare/onboardingPlan/aiQuestionGen 各扣 1 credit）。

- [ ] **Step 3: 提交（如有零星修复）**

```powershell
git add springcloud-v2/web; git commit -m "chore(web): 前端全量回归冒烟修复"
```

---

## Produces（本计划输出）

### 1. 新增/修改文件清单

| 类型 | 文件 | 说明 |
|---|---|---|
| 新增 | `springcloud-v2/web/lib/career.ts` | career/question 共享类型、宽容归一化、状态机映射、工具函数（后续 Flutter 精简页可参考字段映射） |
| 新增 | `springcloud-v2/web/lib/assistant.ts` | 智能体 API 封装（草案合同，以计划④ Produces 为最终合同） |
| 新增 | `springcloud-v2/web/app/components/AssistantDock.tsx` | 全局智能体悬浮入口组件 |
| 新增 | `springcloud-v2/web/app/pipeline/page.tsx` | 路由 `/pipeline` 七列看板 + 按钮流转 + 申请详情 |
| 新增 | `springcloud-v2/web/app/positions/page.tsx` | 路由 `/positions` 公司字典 + 职位 CRUD + JD 解析渲染 |
| 新增 | `springcloud-v2/web/app/resumes/page.tsx` | 路由 `/resumes` 多版本上传/轮询/档案渲染/重解析/下载 |
| 新增 | `springcloud-v2/web/app/interview-prep/page.tsx` | 路由 `/interview-prep` 轮次日程 + 前情提要 + 关联模拟面试入口 |
| 新增 | `springcloud-v2/web/app/offers/page.tsx` | 路由 `/offers` Offer 录入/多选对比/接受联动 |
| 新增 | `springcloud-v2/web/app/onboarding/page.tsx` | 路由 `/onboarding` 入职清单 + 30/60/90 目标编辑保存 |
| 新增 | `springcloud-v2/web/app/practice/page.tsx` | 路由 `/practice` 推荐/AI 生题 + 逐题作答/批改/自评/采纳 |
| 新增 | `springcloud-v2/web/app/review/page.tsx` | 路由 `/review` 错题本 + 统计 + 溯源 + 重练 |
| 新增 | `springcloud-v2/web/app/admin/QuestionsSection.tsx` | 管理端题库管理 Section |
| 修改 | `springcloud-v2/web/app/components/Shell.tsx` | 导航三组（求职管道/刷题复盘分组标签 + 8 项） |
| 修改 | `springcloud-v2/web/app/components/Providers.tsx` | 全局挂载 `<AssistantDock />` |
| 修改 | `springcloud-v2/web/app/admin/page.tsx` | `questions` tab 接线 |
| 修改 | `springcloud-v2/web/app/prepare/page.tsx` | 绑定求职申请入口（localStorage，不改 SendRequest） |
| 修改 | `springcloud-v2/web/app/live/page.tsx` | start 消息携带 `application_id/round_id`（缺失时与旧版一致） |
| 修改 | `springcloud-v2/web/app/report/[id]/page.tsx` | 关联申请提示 + 可选 `sources/jdHits` 渲染（缺失即隐藏） |
| 修改 | `springcloud-v2/web/app/globals.css` | 追加导航分组/AI 卡片/表单栅格/看板/浮层样式（不改既有类） |

### 2. 路由与导航

新增 9 条路由：`/pipeline`、`/positions`、`/resumes`、`/interview-prep`、`/offers`、`/onboarding`、`/practice`、`/review`（用户侧）与 admin 内 tab `questions`（无独立路由，沿用 `/admin`）。侧边栏新增「求职管道」「刷题复盘」两个分组；全部登录态可见（admin tab 仅管理员）。

### 3. 依赖的 API 合同清单（按来源计划）

| 页面/组件 | 消费端点 | 合同来源 |
|---|---|---|
| positions / pipeline / interview-prep / offers / onboarding / resumes / practice（上下文）/ prepare | `/api/v2/career/**`（companies/positions/resumes/applications/rounds/offers/onboarding-plans + analyze/briefing/compare/accept） | **计划①** Produces 第 4 节 + Task 7–13 DTO |
| positions（analysis）/ resumes（profile）/ interview-prep（briefing）/ offers（compare analysis）/ onboarding（checklist/goals） | AI 产出 JSON 五类 schema | **计划②** Produces 第 2 节 §2.1–§2.5 |
| practice / review / admin QuestionsSection | `/api/v2/questions/**` 用户端 10 端点 + `/api/v2/admin/questions/**` 8 端点 | **计划③** Produces 第 4/6 节 |
| AssistantDock | `/api/v2/ai/assistant/sessions…` | 规格第 6 节草案 → **计划④ Produces 为最终合同** |
| live / report | WebSocket `start` 可选 `application_id/round_id`；`InterviewView.applicationId/roundId` | **计划①** Task 5 |
| report | `reportJson.sources/jdHits`（可选） | 假设合同 → **report-service 实施计划为最终合同** |

### 4. 智能体浮层组件的暴露方式

- `AssistantDock` 通过 `Providers.tsx` 全局挂载一次（`AuthContext` 之内），所有登录态页面自动获得 FAB 与浮层；**任何页面无需自行集成**。
- 跳转约定（工具执行完成后引导用户）：`generate_question_set` → `/practice?session={args.sessionId}`；`create_mock_interview` → `/live`；`generate_briefing` → `/interview-prep?application={args.applicationId}`；`recommend_questions` → `/practice`。practice 与 interview-prep 两页已支持对应 query 参数直达。
- 会话标识存 localStorage `assistant-session`；跨页面保持同一会话。

### 5. 跨页面跳转约定（供计划②④智能体与后续联调引用）

`/interview-prep?application={id}`、`/offers?application={id}`、`/onboarding?application={id}`、`/practice?session={sessionId}`、`/live?application={id}&round={roundId}`——query 参数缺失时页面回落到手动选择，行为不受影响。

## 最终验证（全部 Task 完成后）

- [ ] `npm run build`（cwd: `springcloud-v2/web`）成功，零 TS 错误；`package.json` 依赖与执行前逐字节一致（零新增依赖）。
- [ ] `npm run java:test`（cwd: `springcloud-v2`）全量回归通过（前端改动不触碰 Java 模块，跑一遍确认无意外影响）。
- [ ] Task 13 端到端冒烟 8 项全部通过（后端未就绪项如实记录为阻塞/待联调）。
- [ ] 兼容性回归：不携带关联字段时 live start 消息与旧版一致；report/prepare 旧数据渲染与改动前一致；admin 既有个 tab 功能不变。






