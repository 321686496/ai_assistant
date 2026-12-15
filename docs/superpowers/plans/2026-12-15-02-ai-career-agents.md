# 计划②：ai-service 求职管道 AI Agent 组（career 五端点）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 ai-service 新增 `com.aiinterview.v2.ai.career` 包，实现求职管道 5 个 AI Agent（ResumeParse/JdAnalysis/RoundBriefing/OfferCompare/OnboardingPlan）并暴露 `/internal/ai/career/*` 五个内部端点，严格对齐计划① Task 2 定义的 `AiCareerClient` 契约（命令 record 逐字复用、返回 `ApiResponse<JsonNode>`）；提示词模板外置 `resources/skills/`，模型产出经 `JsonExtract` 提取；任何 AI 失败（未配置密钥/调用失败/产出不可解析）一律 422 降级响应（`data=null` + error 信封，HTTP 永不 5xx），由 career-service 侧走 `generated=false` + 配额退款，为 AI 字段落库与计划⑤ Web 渲染提供稳定 JSON 合同。

**Architecture:** 完全复用 ai-service 现有分层与收口：`AiGateway.chat(...)` 统一模型调用（chat role 配置 + jsonMode + 失败抛 `AiUnavailableException`）、`AiConfigGroupService.modelConfig(ModelRole.chat)` 提供配置快照（apiKey 为空即降级）、`JsonExtract` 提取围栏/前后废话中的 JSON。新包 career 内三层：`CareerAgentSupport`（提示词加载 + 统一执行 + 降级异常翻译）→ 5 个 Agent（组装用户输入块、轻校验、透传产出）→ `InternalCareerController`（5 端点 + `respond` 统一降级包装）。Controller 入参直接复用 common-feign `AiCareerClient` 的 5 个命令 record——ai-service 增加 common-feign 依赖并在主类 `@EnableFeignClients` 追加 `com.aiinterview.v2.common.feign`（计划①回执明确要求），合同编译期双端锁定。失败语义：`CareerAgentException` 固定 422（extends `BusinessException`），经 common-web `GlobalExceptionHandler` 渲染为 `ApiResponse.failure`（data=null）；career 侧 `CareerAiGateway.call` 捕获 FeignException → `generated=false` + 退款，其退款路径以异常为触发条件，因此失败必须以非 2xx 报告而非 `data={"generated":false}`（详见 Produces 第 4 节的对齐说明）。

**Tech Stack:** Java 21 / Spring Boot 3.5.11 / Spring Cloud 2025.0.1 / OpenFeign / LangChain4j OpenAI（经 AiGateway）/ JUnit 5 + Mockito + AssertJ

**Spec:** `docs/superpowers/specs/2026-12-15-career-pipeline-design.md` 第 4、9 节；接口合同：`docs/superpowers/plans/2026-12-15-01-infra-career-service.md` Task 2（AiCareerClient）与文末「回执：对后续计划的接口约定确认」

**前置依赖：** 计划① Task 1/2 必须已完成（`AiCareerClient` 已存在于 common-feign）。提前实施本计划会在 Task 1 编译期失败，属于预期守护。

## Global Constraints

- **Java 21 必须**：所有构建/测试命令在 `springcloud-v2` 目录下执行；单模块 `mvn -q -f services/pom.xml -pl ai-service -am test`（`-am` 连带构建 common/common-web/common-feign，避免本地仓库缺 SNAPSHOT 时依赖解析失败；确认依赖已安装后可简写为 `-pl ai-service test`）；全量回归 `npm run java:test`（即 `mvn -B -f pom.xml test`）。Java 17 环境会因 `release version 21 not supported` 编译失败。
- **AiGateway 统一收口**：career 组所有模型调用必须经 `AiGateway.chat(system, user, jsonMode=true, maxTokens, temperature, model=null)`（chat role 配置、超时与 jsonMode 降级重试都在网关内）；禁止在 career 包内直连 `OpenAiChatModel`/RestClient。
- **AI 失败不抛 5xx**：`/internal/ai/career/*` 五个端点任何失败（未配置密钥/模型异常/产出不可解析/未预期异常）都以 `CareerAgentException`（固定 422，extends `BusinessException`）→ common-web `GlobalExceptionHandler` 渲染 HTTP 422 + `ApiResponse.failure(data=null, error.code/message)`；控制器 `respond` 包装器把未预期异常兜底转 `AI_GENERATION_FAILED`。选择 422 而非「200 + data 带 generated:false」的理由见 Produces 第 4 节（career 侧退款以异常为触发条件，`data={"generated":false}` 会污染落库 JSON 并跳过退款）。
- **JsonExtract 解析**：模型文本产出必须经 `JsonExtract.extract` 提取 JSON 再 `readTree`；提取失败/解析失败统一 `AI_PARSE_FAILED` 降级，不得把半截文本返回给调用方。
- **提示词外置 skills/**：5 个模板放 `services/ai-service/src/main/resources/skills/*.md`，运行期 classpath 加载（对齐 `PreparationAgent.loadSkill` 模式）；提示词主体禁止硬编码进 Java；输出 JSON 字段名在模板中逐字锁定（计划⑤渲染合同）。
- **无 AI_API_KEY 固定降级**：`CareerAgentSupport.run` 先查 `AiConfigGroupService.modelConfig(chat).apiKey()`，为空直接抛 `AI_NOT_CONFIGURED`（固定文案，不发起模型调用）——即确定性「固定占位」降级，对齐 AiGateway 现有「未配置模型密钥」语义与计划①冒烟预期（无 key 时 career 的 profile=null、error 有说明）。
- **命令 DTO 复用合同**：Controller 入参直接使用 `AiCareerClient` 的 5 个 record；主类 `@EnableFeignClients(basePackages = {"com.aiinterview.v2.ai", "com.aiinterview.v2.common.feign"})`（计划①回执要求）；不得另造同名 DTO。
- **输出 schema 稳定**：5 个产出 JSON 的字段名即计划⑤ Web 渲染与计划④智能体引用合同（见 Produces 第 2 节）；缺失信息输出空数组/空串/null，禁止编造；`onboarding-plan` 顶层键固定 `checklist`/`goals`（career 侧 `payloadField` 按此键取值落库）。
- 所有代码注释使用中文；PowerShell 5 下多条命令用分号分隔、不使用 `&&`；每个 Task 结束执行 git commit（中文提交信息），工作目录为仓库根 `D:\projects\ai_interview_assistant`。

## 跨计划接口合同

### Consumes（来自计划①，本计划不得改动）

- `com.aiinterview.v2.common.feign.client.AiCareerClient`（计划① Task 2，`@FeignClient(name = "ai-service", path = "/internal/ai/career")`）：
  - `parseResume(@RequestBody ResumeParseCommand)` / `analyzeJd(@RequestBody JdAnalysisCommand)` / `roundBriefing(@RequestBody BriefingCommand)` / `compareOffers(@RequestBody OfferCompareCommand)` / `onboardingPlan(@RequestBody OnboardingPlanCommand)`，全部返回 `ApiResponse<JsonNode>`。
  - 命令 record（本计划 Controller 入参逐字复用）：
    - `ResumeParseCommand(String userId, String resumeId, String rawText)`
    - `JdAnalysisCommand(String userId, String positionId, String jdText, JsonNode resumeProfile)`（resumeProfile 可空）
    - `BriefingCommand(String userId, String roundId, JsonNode positionAnalysis, JsonNode resumeProfile, List<JsonNode> previousSummaries, JsonNode companyInfo)`（后四项均可空；第一版 career 对 previousSummaries 传 `List.of()`）
    - `OfferCompareCommand(String userId, List<JsonNode> offers, JsonNode preference)`（preference 可空；offers 元素为 career `OfferView` JSON：`{"id","applicationId","baseSalary","bonus","equity","benefits","location","receivedAt","deadlineAt","status"}`，金额为用户自由填写的字符串）
    - `OnboardingPlanCommand(String userId, String offerId, JsonNode offer, JsonNode positionAnalysis)`（offer 同 OfferView 形状；positionAnalysis 可空）
  - 契约 javadoc（失败语义基准）："data 为各 Agent 产出的 JSON 对象（落库前由调用方序列化为字符串）；AI 不可用或降级时 data 返回 null 并由 error.code/message 说明（career 侧据此保持字段为空、不阻塞状态机）。"
- `AiGateway`：`String chat(String system, String user, boolean jsonMode, int maxTokens, double temperature, String model)`；未配置密钥或调用失败抛 `AiGateway.AiUnavailableException`。
- `AiConfigGroupService`：`ModelConfig modelConfig(ModelRole.chat)`（`ModelConfig(baseUrl, apiKey, model)`）。
- `JsonExtract.extract(String raw) -> String`（提取首个完整 JSON，失败返回 null）。
- `ApiResponse.ok(data)` / `ApiResponse.failure(ApiError)` / `ApiError(code, message)` / `BusinessException(status, code, message)`；common-web `GlobalExceptionHandler` 把 `BusinessException` 渲染为 HTTP `status` + failure 信封；`InternalAuthFilter` 保护 `/internal/**`（X-Internal-Token，Feign 拦截器自动携带）。

### Produces（本计划输出 = 计划⑤/④的引用基准）

#### 1. 内部端点（5 个，均在 `InternalCareerController`，类级 `@RequestMapping("/internal/ai/career")`）

| 端点 | Controller 方法 | 请求体（AiCareerClient record） | 成功响应 data |
|---|---|---|---|
| `POST /internal/ai/career/resume-parse` | `parseResume` | `ResumeParseCommand` | profileJson（§2.1） |
| `POST /internal/ai/career/jd-analysis` | `analyzeJd` | `JdAnalysisCommand` | analysisJson（§2.2） |
| `POST /internal/ai/career/round-briefing` | `roundBriefing` | `BriefingCommand` | briefingJson（§2.3） |
| `POST /internal/ai/career/offer-compare` | `compareOffers` | `OfferCompareCommand` | analysisJson（§2.4） |
| `POST /internal/ai/career/onboarding-plan` | `onboardingPlan` | `OnboardingPlanCommand` | `{"checklist":[...],"goals":{...}}`（§2.5） |

信封：成功 `{"success":true,"data":<产出 JSON>,"error":null}`（HTTP 200）；失败 `{"success":false,"data":null,"error":{"code":"...","message":"..."}}`（HTTP 422，恒不为 5xx）。全部由 `InternalAuthFilter` 保护，仅供 career-service 经 Feign 调用。

#### 2. 产出 JSON schema（字段名即落库值与计划⑤渲染合同；缺失信息 = 空数组/空串/null）

**§2.1 profileJson（ResumeParseAgent → career `Resume.profileJson`，字段为 career 数据库列 profileJson 的存储内容）**

```json
{
  "summary": "string，一句话画像（年限+方向+亮点），可空串",
  "education": [ { "school": "string", "major": "string", "degree": "string（专科/本科/硕士/博士/MBA 等）", "start": "string YYYY-MM 或空串", "end": "string YYYY-MM 或空串" } ],
  "experiences": [ { "company": "string", "title": "string", "start": "string", "end": "string（YYYY-MM 或「至今」）", "highlights": ["string 职责与业绩要点"] } ],
  "projects": [ { "name": "string", "role": "string", "description": "string", "techStack": ["string"], "metrics": ["string 可量化结果"] } ],
  "skills": [ { "name": "string", "level": "精通|熟练|了解", "evidence": "string 支撑评级的原文依据" } ],
  "highlights": ["string 简历亮点"],
  "riskPoints": ["string 风险点/疑点，面试可能被追问"]
}
```

**§2.2 analysisJson（JdAnalysisAgent → career `Position.analysisJson`；`BriefingCommand.positionAnalysis` 与 `OnboardingPlanCommand.positionAnalysis` 传入的也是本结构）**

```json
{
  "positionTitle": "string",
  "responsibilities": ["string 岗位职责逐条"],
  "requirements": [ { "text": "string 任职要求提炼", "priority": "必须|加分" } ],
  "techStack": [ { "name": "string", "mustHave": true } ],
  "focusPoints": ["string 面试大概率考察点（含依据）"],
  "salaryClues": { "range": "string 如 25k-35k，未提给 null", "months": "string 如 14薪，未提给 null", "note": "string 其他薪资福利线索，未提给 null" },
  "matchScore": "0-100 整数；无 resumeProfile 输入时为 null",
  "gaps": [ { "requirement": "string JD 要求", "status": "满足|部分满足|缺失", "suggestion": "string 补齐或扬长避短建议" } ],
  "summary": "string 3 句以内总体判断"
}
```

**§2.3 briefingJson（RoundBriefingAgent → career `InterviewRound.briefingJson`）**

```json
{
  "companyOverview": ["string 公司速览要点（仅来自输入 companyInfo，缺失给 []）"],
  "predictedQuestions": [ { "question": "string", "source": "JD|简历|复盘|通用", "tip": "string 回答要点 1-2 句" } ],
  "selfIntroPoints": ["string 一分钟自我介绍要点（按讲述顺序）"],
  "weaknessMitigation": [ { "weakness": "string 风险点/前轮短板", "strategy": "string 弱化或转化话术" } ],
  "questionsToAsk": ["string 反问建议"],
  "summary": "string 本轮准备重点 + 最大风险提示"
}
```

**§2.4 analysisJson（OfferCompareAgent → career `POST /offers/compare` 响应体 `analysis` 字段，即时返回不落库）**

```json
{
  "verdict": "string 建议倾向一句话（用 label A/B/C 指代 Offer）",
  "offers": [ { "offerId": "输入 offer.id 原样回填", "label": "A|B|C 按输入顺序", "total": 0, "compensation": 0, "growth": 0, "stability": 0, "workLifeBalance": 0, "risk": 0 } ],
  "comparison": [ { "dimension": "string 对比维度", "values": [ { "offerId": "string", "value": "string 量化描述" } ], "best": "string 最优 offerId" } ],
  "risks": [ { "offerId": "string", "risk": "string", "severity": "高|中|低" } ],
  "advice": ["string 行动建议：谈薪空间/向 HR 确认的问题/决策时间点"]
}
```
说明：total/compensation/growth/stability/workLifeBalance/risk 均为 0-100 整数；risk 分数越高风险越大。计划⑤注意：career 侧 `OfferService.compare` 返回体为 `{"generated":bool,"analysis":<本结构或null>,"error":string|null}`，`analysis=null` 即生成失败。

**§2.5 onboarding-plan data（OnboardingPlanAgent → career 拆分为 `OnboardingPlan.checklistJson` 与 `goalsJson` 两列；顶层键 `checklist`/`goals` 为 career `payloadField` 硬合同，不可改）**

```json
{
  "checklist": [ { "phase": "入职前|第一周|第一个月", "item": "string 待办一句话", "detail": "string 怎么做/材料/验收标准", "priority": "必须|建议" } ],
  "goals": {
    "30": { "theme": "string 阶段主题", "items": ["string 目标项"], "successCriteria": ["string 可验收标准"] },
    "60": { "theme": "string", "items": ["string"], "successCriteria": ["string"] },
    "90": { "theme": "string", "items": ["string"], "successCriteria": ["string"] }
  }
}
```

#### 3. 提示词模板（`services/ai-service/src/main/resources/skills/`，运行期加载）

| 文件 | 消费者 | 产出 |
|---|---|---|
| `resume-parse.md` | ResumeParseAgent | §2.1 |
| `jd-analysis.md` | JdAnalysisAgent | §2.2 |
| `round-briefing.md` | RoundBriefingAgent | §2.3 |
| `offer-compare.md` | OfferCompareAgent | §2.4 |
| `onboarding-plan.md` | OnboardingPlanAgent | §2.5 |

#### 4. 失败响应语义（合同对齐说明，实现者必读）

1. **成功**：`ApiResponse.ok(产出 JSON)`，data = 纯产出对象（不带任何 `generated` 包装字段）。career 侧以 `payload != null && !payload.isNull()` 判定成功并整体落库/返回。
2. **失败**：HTTP 422 + `ApiResponse.failure(new ApiError(code, message))`，`data=null`、`error.code/message` 说明原因——与 `AiCareerClient` javadoc「AI 不可用或降级时 data 返回 null 并由 error.code/message 说明」逐字一致。
3. **为什么不在 data 里返回 `{"generated":false,"error":"..."}`**：career 侧 `ResumeParseService.runProfileAgent`/`RoundService.briefing`/`OnboardingPlanService.generate`/`OfferService.compare` 把 data 整体当作产出落库或返回；若 data 携带 generated:false 信封，会被写进 `profileJson`/`briefingJson` 污染用户数据，且简历解析的退款分支（else 分支）不会触发。`{"generated":false,"error":"..."}` 形状由 career-service 在**自己的对外 API 层**组装（计划① Task 8/9/11/12/13 已实现该组装），不是本端点的 data 形状。
4. **为什么 422 而非 200 + data=null**：career 侧 `CareerAiGateway.call` 只在 aiCall Supplier 抛异常时退款（其测试「ai失败时退款并返回generatedFalse」以 `FeignException` 模拟 AI 失败）。422 使 Feign 抛 `FeignException(status=422)` → career 走 catch → `generated=false` + 配额退款；若返回 200 + data=null，supplier 不抛异常，offerCompare/onboardingPlan 两个扣配额动作将无法退款。422 非 5xx，满足「AI 失败不抛 5xx」。
5. **无 AI_API_KEY 的固定占位**：`AI_NOT_CONFIGURED` + 固定文案（见 CareerAgentSupport），确定性失败信封；career 侧呈现为字段空 + error 说明，可重试。
6. **错误码表**（计划⑤/运维可按 code 区分展示）：

| code | 触发条件 | message 要点 |
|---|---|---|
| `AI_NOT_CONFIGURED` | chat role apiKey 为空 | 固定文案：未配置模型密钥，请配置后重试 |
| `AI_UNAVAILABLE` | 模型调用失败/超时 | 透传 AiGateway 消息 |
| `AI_PARSE_FAILED` | 模型输出无 JSON / 非法 JSON | 说明产出不可解析 |
| `AI_PROMPT_MISSING` | skills 模板缺失/读取失败 | 部署错误提示 |
| `AI_GENERATION_FAILED` | 端点内未预期异常兜底 | AI 生成失败，请稍后重试 |
| `EMPTY_RESUME_TEXT` / `EMPTY_JD_TEXT` | rawText/jdText 为空白 | 输入校验（保护模型调用预算） |

#### 5. career 包公共类签名（计划③/④可复用）

- `CareerAgentException extends BusinessException`：构造 `CareerAgentException(String code, String message)`，状态固定 422。
- `CareerAgentSupport`：`JsonNode run(String skillName, String userBlock, int maxTokens)`；`String compact(JsonNode)`（空缺输出「（无）」）；`String compactList(List<JsonNode>)`；`static String truncate(String text, int maxChars)`；常量 `TEMPERATURE=0.2`、`NO_INPUT="（无）"`。
- 5 个 Agent：`ResumeParseAgent.parse(ResumeParseCommand)`、`JdAnalysisAgent.analyze(JdAnalysisCommand)`、`RoundBriefingAgent.roundBriefing(BriefingCommand)`、`OfferCompareAgent.compareOffers(OfferCompareCommand)`、`OnboardingPlanAgent.onboardingPlan(OnboardingPlanCommand)`，均返回 `JsonNode`、失败抛 `CareerAgentException`。

---

### Task 1: career 包骨架——common-feign 依赖、主类 Feign 扫描、降级异常基类

**Files:**
- Modify: `springcloud-v2/services/ai-service/pom.xml`
- Modify: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/AiServiceApplication.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/CareerAgentException.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerAgentExceptionTest.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerFeignWiringTest.java`

**Interfaces:**
- Consumes: common `BusinessException(status, code, message)`；common-feign `AiCareerClient`（编译期引用，本 Task 只建立依赖，不注入 bean）。
- Produces（后续 Task 全部消费）: `CareerAgentException(code, message)` 固定 422；主类 `@EnableFeignClients(basePackages = {"com.aiinterview.v2.ai", "com.aiinterview.v2.common.feign"})`（计划①回执要求）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerAgentExceptionTest.java`：

```java
package com.aiinterview.v2.ai.career;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 降级异常语义锁定：内部 AI 端点失败固定 422（非 5xx），
 * career 侧 CareerAiGateway 捕获 FeignException 后统一走 generated=false + 配额退款。
 */
class CareerAgentExceptionTest {

    @Test
    void 降级异常固定映射422并携带错误码() {
        CareerAgentException e = new CareerAgentException("AI_NOT_CONFIGURED", "未配置模型密钥");
        assertThat(e.getStatus()).isEqualTo(422);
        assertThat(e.getCode()).isEqualTo("AI_NOT_CONFIGURED");
        assertThat(e.getMessage()).isEqualTo("未配置模型密钥");
    }
}
```

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerFeignWiringTest.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.ai.AiServiceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.EnableFeignClients;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 计划①回执要求：ai-service 主类必须把 com.aiinterview.v2.common.feign 加入
 * @EnableFeignClients basePackages（career 命令 DTO 复用该包的 record，
 * 计划④全局智能体还需 CareerInternalClient/UserAiQuotaClient）。
 */
class CareerFeignWiringTest {

    @Test
    void 主类启用Feign扫描且包含commonFeign包() {
        EnableFeignClients annotation = AiServiceApplication.class.getAnnotation(EnableFeignClients.class);
        assertThat(annotation).as("主类缺少 @EnableFeignClients").isNotNull();
        assertThat(annotation.basePackages()).contains("com.aiinterview.v2.common.feign");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=CareerAgentExceptionTest,CareerFeignWiringTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 编译失败——`CareerAgentException` 不存在；`CareerFeignWiringTest` 断言失败（主类无 `@EnableFeignClients`）。

- [ ] **Step 3: 修改 ai-service pom.xml 增加 common-feign 依赖**

在 `springcloud-v2/services/ai-service/pom.xml` 的 `<dependencies>` 中、`common-web` 依赖之后追加：

```xml
    <dependency><groupId>com.aiinterview.v2</groupId><artifactId>common-feign</artifactId><version>${project.version}</version></dependency>
```

- [ ] **Step 4: 主类启用 Feign 扫描**

将 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/AiServiceApplication.java` 改为：

```java
package com.aiinterview.v2.ai;

import com.aiinterview.v2.ai.config.AiProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

@SpringBootApplication
@EnableDiscoveryClient
@EnableConfigurationProperties(AiProperties.class)
// career 命令 DTO 复用 common-feign 中 AiCareerClient 的 record；扫描 common 包以注册
// 计划①定义的内部客户端（当前未注入则不实例化，计划④按需注入）
@EnableFeignClients(basePackages = {"com.aiinterview.v2.ai", "com.aiinterview.v2.common.feign"})
public class AiServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(AiServiceApplication.class, args);
    }
}
```

- [ ] **Step 5: 实现降级异常基类**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/CareerAgentException.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.error.BusinessException;

/**
 * career 组 Agent 执行失败（未配置密钥/模型不可用/产出不可解析/输入为空）。
 * 状态固定 422：内部 AI 端点永不 5xx；422 使调用方（career-service CareerAiGateway）
 * 的 Feign 抛 FeignException，从而走 generated=false + 配额退款降级路径
 * （career 侧退款以异常为触发条件，200 + data=null 不会退款）。
 * 经 common-web GlobalExceptionHandler 渲染为
 * {"success":false,"data":null,"error":{"code":...,"message":...}}，
 * 与计划① AiCareerClient javadoc「data 返回 null 并由 error.code/message 说明」逐字一致。
 */
public class CareerAgentException extends BusinessException {

    public CareerAgentException(String code, String message) {
        super(422, code, message);
    }
}
```

- [ ] **Step 6: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=CareerAgentExceptionTest,CareerFeignWiringTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 2 个测试类全部通过。

- [ ] **Step 7: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): career 包骨架启用 Feign 扫描并新增 422 降级异常基类"
```

---

### Task 2: 5 个提示词模板落盘（resources/skills/）

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/resources/skills/resume-parse.md`
- Create: `springcloud-v2/services/ai-service/src/main/resources/skills/jd-analysis.md`
- Create: `springcloud-v2/services/ai-service/src/main/resources/skills/round-briefing.md`
- Create: `springcloud-v2/services/ai-service/src/main/resources/skills/offer-compare.md`
- Create: `springcloud-v2/services/ai-service/src/main/resources/skills/onboarding-plan.md`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerPromptsTest.java`

**Interfaces:**
- Consumes: 无（纯资源 + classpath 读取）。
- Produces: 5 个运行期提示词模板（Produces 第 3 节）；模板中的输出 JSON 字段名逐字锁定 Produces 第 2 节 schema——这是计划⑤ Web 渲染合同，`onboarding-plan.md` 的顶层键 `checklist`/`goals` 是 career `payloadField` 的硬合同。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerPromptsTest.java`：

```java
package com.aiinterview.v2.ai.career;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 5 个提示词模板的存在性与 schema 关键字校验：输出 JSON 字段名是
 * 计划⑤ Web 渲染与 career 落库的合同，模板丢失或字段漂移立即失败。
 */
class CareerPromptsTest {

    @Test
    void resumeParse模板存在且包含profileSchema关键字() {
        String prompt = load("resume-parse");
        assertThat(prompt).contains("summary", "education", "experiences", "projects", "skills",
                "highlights", "riskPoints");
    }

    @Test
    void jdAnalysis模板存在且包含analysisSchema关键字() {
        String prompt = load("jd-analysis");
        assertThat(prompt).contains("positionTitle", "responsibilities", "requirements", "techStack",
                "focusPoints", "salaryClues", "matchScore", "gaps");
    }

    @Test
    void roundBriefing模板存在且包含briefingSchema关键字() {
        String prompt = load("round-briefing");
        assertThat(prompt).contains("companyOverview", "predictedQuestions", "selfIntroPoints",
                "weaknessMitigation", "questionsToAsk");
    }

    @Test
    void offerCompare模板存在且包含对比Schema关键字() {
        String prompt = load("offer-compare");
        assertThat(prompt).contains("verdict", "offers", "offerId", "comparison", "risks", "advice");
    }

    @Test
    void onboardingPlan模板存在且锁定checklist与goals顶层键() {
        String prompt = load("onboarding-plan");
        assertThat(prompt).contains("checklist", "goals", "\"30\"", "\"60\"", "\"90\"", "successCriteria");
    }

    private String load(String skillName) {
        try (InputStream stream = CareerPromptsTest.class.getResourceAsStream("/skills/" + skillName + ".md")) {
            assertThat(stream).as("缺少提示词模板 /skills/%s.md", skillName).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("读取提示词模板失败：" + skillName, e);
        }
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=CareerPromptsTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 5 个用例全部失败（断言消息「缺少提示词模板」）。

- [ ] **Step 3: 创建 resume-parse.md**

创建 `springcloud-v2/services/ai-service/src/main/resources/skills/resume-parse.md`：

```markdown
# 简历解析 Agent（profileJson 生成）

## 角色

你是资深技术招聘顾问，把候选人的简历原文整理成结构化档案，供后续 JD 匹配、
轮次前情提纲与 Offer 决策使用。输出会被程序直接读取，必须严格遵守字段合同。

## 输出要求

只输出一个 JSON 对象，不要任何解释、前后缀或 Markdown 围栏。字段固定为以下 7 个，
缺失信息输出空数组 [] 或空字符串 ""，禁止编造简历中没有的事实：

{
  "summary": "一句话画像：年限 + 方向 + 亮点",
  "education": [{"school": "学校名", "major": "专业", "degree": "学历（专科/本科/硕士/博士/MBA 等）", "start": "YYYY-MM 或空串", "end": "YYYY-MM 或空串"}],
  "experiences": [{"company": "公司名", "title": "职位", "start": "YYYY-MM 或空串", "end": "YYYY-MM 或 至今", "highlights": ["职责与业绩要点"]}],
  "projects": [{"name": "项目名", "role": "担任角色", "description": "做了什么、怎么做的", "techStack": ["技术栈"], "metrics": ["可量化结果"]}],
  "skills": [{"name": "技能名", "level": "精通/熟练/了解 三选一", "evidence": "支撑该评级的一句原文依据"}],
  "highlights": ["简历亮点：差异化优势、含金量高的经历"],
  "riskPoints": ["风险点：空窗期、频繁跳槽、职级断层、描述含糊、技术栈过时等，面试可能被追问的疑点"]
}

## 解析规则

1. 时间缺失时 start/end 输出空串，不要猜测。
2. 技术栈与技能去重合并；同一技能以简历中证据最强的评级为准。
3. riskPoints 描述要具体到可以被面试官追问；确实无风险时输出 []。
4. metrics 只保留简历原文可验证的数字，没有就输出空数组。
5. 原文乱码或无法解析的段落跳过，不要臆造内容补位。
```

- [ ] **Step 4: 创建 jd-analysis.md**

创建 `springcloud-v2/services/ai-service/src/main/resources/skills/jd-analysis.md`：

```markdown
# JD 分析 Agent（analysisJson 生成）

## 角色

你是资深技术招聘顾问，把职位 JD 解析成结构化画像；若提供了候选人简历档案，
同时给出匹配度评分与差距清单。输出会被程序直接读取，必须严格遵守字段合同。

## 输出要求

只输出一个 JSON 对象，不要任何解释、前后缀或 Markdown 围栏。字段固定为以下 9 个：

{
  "positionTitle": "岗位名称（从 JD 提取，缺失给空串）",
  "responsibilities": ["岗位职责，逐条提炼"],
  "requirements": [{"text": "任职要求原文提炼", "priority": "必须/加分 二选一"}],
  "techStack": [{"name": "技术或工具名", "mustHave": true 或 false}],
  "focusPoints": ["面试大概率考察的点：JD 中反复强调或带限定词的要求，注明依据短语"],
  "salaryClues": {"range": "如 25k-35k，JD 未提给 null", "months": "如 14薪，未提给 null", "note": "其他薪资福利线索，未提给 null"},
  "matchScore": "0-100 的整数；未提供简历档案时输出 null",
  "gaps": [{"requirement": "JD 要求", "status": "满足/部分满足/缺失 三选一", "suggestion": "补齐或扬长避短建议"}],
  "summary": "3 句以内总体判断：岗位画像 + 匹配结论（无档案时只给岗位画像）"
}

## 分析规则

1. 无简历档案（输入为「（无）」）时：matchScore=null、gaps=[]，summary 只评岗位。
2. matchScore 口径：必须项满足度 70% 权重 + 加分项 20% + 经验年限与职级 10%；宁低勿高。
3. requirements 按 JD 原文顺序；「优先/加分/熟悉即可」类归加分，其余归必须。
4. focusPoints 是面试官视角的考察预测，不是要求的复述。
5. 薪资信息只从 JD 原文提取，禁止按市场行情编造。
```

- [ ] **Step 5: 创建 round-briefing.md**

创建 `springcloud-v2/services/ai-service/src/main/resources/skills/round-briefing.md`：

```markdown
# 轮次前情提纲 Agent（briefingJson 生成）

## 角色

你是候选人的面试教练。综合 JD 分析、简历档案、前几轮复盘摘要与公司信息，
为即将到来的面试轮次生成一份可直接照着准备的提纲。输出会被程序直接读取，
必须严格遵守字段合同。

## 输出要求

只输出一个 JSON 对象，不要任何解释、前后缀或 Markdown 围栏。字段固定为以下 6 个：

{
  "companyOverview": ["公司速览要点：行业地位/业务/技术氛围/口碑，来源仅限输入的公司信息，缺失时输出 []"],
  "predictedQuestions": [{"question": "预测的高频问题", "source": "JD/简历/复盘/通用 四选一", "tip": "回答要点，1-2 句"}],
  "selfIntroPoints": ["一分钟自我介绍应包含的要点，按讲述顺序"],
  "weaknessMitigation": [{"weakness": "简历风险点或前轮暴露的短板", "strategy": "弱化或转化话术"}],
  "questionsToAsk": ["反问建议：体现思考深度且不越界的问题"],
  "summary": "3 句以内：本轮准备重点 + 最大风险提示"
}

## 编写规则

1. predictedQuestions 给 6-10 条：必须覆盖简历 riskPoints 对应的追问与 JD focusPoints；
   有前几轮复盘摘要时，优先针对复盘暴露的薄弱点出题。
2. 每条 predictedQuestion 的 source 必须与依据一致：来自 JD 分析用 JD，来自简历档案用简历，
   来自复盘摘要用复盘，通用经验用通用。
3. selfIntroPoints 基于简历 highlights 组织，引导候选人在 60 秒内讲完。
4. weaknessMitigation 逐条对应输入中的风险点；无风险点时输出 []。
5. 输入某块为「（无）」时对应输出给安全默认值（空数组或通用建议），禁止编造公司信息。
```

- [ ] **Step 6: 创建 offer-compare.md**

创建 `springcloud-v2/services/ai-service/src/main/resources/skills/offer-compare.md`：

```markdown
# 多 Offer 对比 Agent（analysisJson 生成）

## 角色

你是职业规划顾问，基于结构化 Offer 数据与用户偏好做量化对比，给出可执行的建议倾向。
输出会被程序直接读取，必须严格遵守字段合同。

## 输出要求

只输出一个 JSON 对象，不要任何解释、前后缀或 Markdown 围栏。字段固定为以下 5 个：

{
  "verdict": "建议倾向一句话：明确倾向哪个 Offer（用 label 指代）并给核心理由",
  "offers": [{"offerId": "输入 offer 的 id 原样回填", "label": "A/B/C 按输入顺序", "total": "0-100 综合分", "compensation": "0-100", "growth": "0-100", "stability": "0-100", "workLifeBalance": "0-100", "risk": "0-100，分数越高风险越大"}],
  "comparison": [{"dimension": "对比维度（现金总包/长期激励/团队与业务/通勤与地点/稳定性/工作强度等）", "values": [{"offerId": "...", "value": "该 Offer 在此维度的量化描述"}], "best": "最优的 offerId"}],
  "risks": [{"offerId": "...", "risk": "风险描述（如薪资结构占比、deadline 压力、业务不确定性）", "severity": "高/中/低"}],
  "advice": ["3-5 条行动建议：谈薪空间、需要向 HR 确认的问题、决策时间点"]
}

## 对比规则

1. baseSalary/bonus/equity 是用户自由填写的字符串，先规整成可比数值（如 "28k"、"28000"、"2w"）；
   无法解析的项按未知处理并在 risks 中提示，不要臆造数值。
2. 用户偏好（priority 字段）作为首要权重：明确提到「薪资」时 compensation 权重上调，以此类推；
   无偏好（输入为「（无）」）时按通用平衡权重。
3. 每个维度的分数必须能从 comparison/risks 中找到依据；禁止所有 Offer 同分。
4. deadlineAt 距今 30 天内的 Offer 在 advice 中提示决策时限。
5. verdict 只用 label 指代 Offer，最终决定权交给用户。
```

- [ ] **Step 7: 创建 onboarding-plan.md**

创建 `springcloud-v2/services/ai-service/src/main/resources/skills/onboarding-plan.md`：

```markdown
# 入职计划 Agent（checklistJson + goalsJson 生成）

## 角色

你是入职辅导教练，为已接受的 Offer 生成入职准备清单与 30/60/90 天目标草案，
帮新人平稳度过试用期。输出会被程序直接读取，必须严格遵守字段合同。

## 输出要求

只输出一个 JSON 对象，不要任何解释、前后缀或 Markdown 围栏。顶层固定为 2 个字段
（下游按 checklist 与 goals 两个键分别落库，键名不可改）：

{
  "checklist": [{"phase": "入职前/第一周/第一个月 三选一", "item": "待办事项（一句话）", "detail": "怎么做：材料、联系人、验收标准", "priority": "必须/建议 二选一"}],
  "goals": {
    "30": {"theme": "阶段主题", "items": ["目标项"], "successCriteria": ["可验收标准"]},
    "60": {"theme": "...", "items": ["..."], "successCriteria": ["..."]},
    "90": {"theme": "...", "items": ["..."], "successCriteria": ["..."]}
  }
}

## 编写规则

1. checklist 10-16 条：入职前（材料/协议/环境）→ 第一周（账号权限/认识团队/跑通环境）
   → 第一个月（接手模块/第一次交付）。
2. goals 的 30/60/90 主题递进：30 天熟悉与上手、60 天独立交付、90 天创造可见价值；
   successCriteria 必须可验证（上线某模块、通过某评审、指标达到某值）。
3. 所有目标结合 JD 分析中的 responsibilities 与 focusPoints 制定；
   JD 分析为「（无）」时按通用后端工程师岗位制定并保守表述。
4. Offer 数据中的地点、薪资结构只用于个性化 checklist（如异地搬家、薪资确认），
   不得在 goals 中复述。
5. 键名 "30"/"60"/"90" 为字符串键，固定不可改。
```

- [ ] **Step 8: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=CareerPromptsTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 5 个用例全部通过。

- [ ] **Step 9: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): career 五个 Agent 提示词模板外置 skills 目录"
```

---

### Task 3: CareerAgentSupport——提示词加载 + 统一执行 + 降级异常翻译

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/CareerAgentSupport.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerAgentSupportTest.java`

**Interfaces:**
- Consumes: `AiGateway.chat(system, user, jsonMode, maxTokens, temperature, model)`、`AiGateway.AiUnavailableException`、`AiConfigGroupService.modelConfig(ModelRole.chat)`、`JsonExtract.extract`、Task 1 `CareerAgentException`、Task 2 模板。
- Produces: `JsonNode run(String skillName, String userBlock, int maxTokens)`；`String compact(JsonNode)`；`String compactList(List<JsonNode>)`；`static String truncate(String, int)`；常量 `TEMPERATURE=0.2`、`NO_INPUT="（无）"`——5 个 Agent 与 Task 3+ 全部消费。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerAgentSupportTest.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CareerAgentSupportTest {

    private AiConfigGroupService configService;
    private AiGateway gateway;
    private CareerAgentSupport support;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        configService = mock(AiConfigGroupService.class);
        gateway = mock(AiGateway.class);
        support = new CareerAgentSupport(configService, gateway, mapper);
    }

    private void givenKey(String apiKey) {
        when(configService.modelConfig(ModelRole.chat))
                .thenReturn(new ModelConfig("https://example.com/v1", apiKey, "gpt-test"));
    }

    @Test
    void 未配置密钥时抛AI_NOT_CONFIGURED且不调用模型() {
        givenKey("");
        assertThatThrownBy(() -> support.run("resume-parse", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("AI_NOT_CONFIGURED");
                    assertThat(e.getStatus()).isEqualTo(422);
                });
        verifyNoInteractions(gateway);
    }

    @Test
    void 成功时提取围栏内JSON并以jsonMode调用chat角色() {
        givenKey("configured-key");
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), anyDouble(), isNull()))
                .thenReturn("好的，结果如下：\n```json\n{\"summary\":\"5 年 Java\"}\n```");

        JsonNode node = support.run("resume-parse", "输入块", 2000);

        assertThat(node.path("summary").asText()).isEqualTo("5 年 Java");
        org.mockito.ArgumentCaptor<String> system = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(gateway).chat(system.capture(), eq("输入块"),
                eq(true), eq(2000), eq(CareerAgentSupport.TEMPERATURE), isNull());
        assertThat(system.getValue()).contains("简历解析 Agent");
    }

    @Test
    void 模型调用失败时抛AI_UNAVAILABLE() {
        givenKey("configured-key");
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), anyDouble(), isNull()))
                .thenThrow(new AiGateway.AiUnavailableException("模型调用失败：超时"));
        assertThatThrownBy(() -> support.run("jd-analysis", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("AI_UNAVAILABLE"));
    }

    @Test
    void 无JSON输出时抛AI_PARSE_FAILED() {
        givenKey("configured-key");
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), anyDouble(), isNull()))
                .thenReturn("抱歉，我无法解析这份简历。");
        assertThatThrownBy(() -> support.run("resume-parse", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("AI_PARSE_FAILED"));
    }

    @Test
    void 非法JSON结构时抛AI_PARSE_FAILED() {
        givenKey("configured-key");
        // JsonExtract 能截出 {"education": }，但 readTree 失败 → 同样按解析失败降级
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), anyDouble(), isNull()))
                .thenReturn("{\"education\": }");
        assertThatThrownBy(() -> support.run("resume-parse", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("AI_PARSE_FAILED"));
    }

    @Test
    void 提示词模板缺失时抛AI_PROMPT_MISSING() {
        givenKey("configured-key");
        assertThatThrownBy(() -> support.run("no-such-skill", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("AI_PROMPT_MISSING"));
    }

    @Test
    void compact把空输入转为占位说明() {
        assertThat(support.compact(null)).isEqualTo(CareerAgentSupport.NO_INPUT);
        assertThat(support.compact(mapper.nullNode())).isEqualTo(CareerAgentSupport.NO_INPUT);
        assertThat(support.compact(mapper.createObjectNode().put("name", "字节"))).contains("字节");
        assertThat(support.compactList(null)).isEqualTo(CareerAgentSupport.NO_INPUT);
        assertThat(support.compactList(java.util.List.of())).isEqualTo(CareerAgentSupport.NO_INPUT);
        assertThat(support.compactList(java.util.List.of(mapper.createObjectNode().put("id", "of-1"))))
                .contains("of-1");
        assertThat(CareerAgentSupport.truncate("abcdef", 3)).isEqualTo("abc");
        assertThat(CareerAgentSupport.truncate(null, 3)).isEmpty();
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=CareerAgentSupportTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 CareerAgentSupport`。

- [ ] **Step 3: 实现 CareerAgentSupport**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/CareerAgentSupport.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.ai.service.JsonExtract;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * career 组 Agent 统一执行器：加载 resources/skills/ 提示词 → AiGateway chat(jsonMode)
 * → JsonExtract 提取 JSON。任何失败统一抛 CareerAgentException（422），由内部端点降级
 * 响应，永不 5xx。无密钥时直接给出固定文案降级（不发起模型调用）。
 */
@Component
public class CareerAgentSupport {

    private static final Logger log = LoggerFactory.getLogger(CareerAgentSupport.class);
    /** 结构化抽取类任务低温输出，保证 JSON 稳定。 */
    static final double TEMPERATURE = 0.2;
    /** 空缺输入的占位说明，提示词据此给安全默认值。 */
    static final String NO_INPUT = "（无）";

    private final AiConfigGroupService configService;
    private final AiGateway gateway;
    private final ObjectMapper mapper;

    public CareerAgentSupport(AiConfigGroupService configService, AiGateway gateway, ObjectMapper mapper) {
        this.configService = configService;
        this.gateway = gateway;
        this.mapper = mapper;
    }

    /**
     * 执行一个 career Agent。
     *
     * @param skillName resources/skills/ 下的模板名（不含 .md）
     * @param userBlock 已组装的用户输入文本块
     * @param maxTokens 输出 token 上限
     */
    public JsonNode run(String skillName, String userBlock, int maxTokens) {
        try {
            if (configService.modelConfig(AiConfigGroupService.ModelRole.chat).apiKey().isBlank()) {
                throw new CareerAgentException("AI_NOT_CONFIGURED",
                        "未配置模型密钥：请在「AI 配置管理」启用配置组并填写 API Key 后重试");
            }
            String content = gateway.chat(loadSkill(skillName), userBlock, true, maxTokens, TEMPERATURE, null);
            String json = JsonExtract.extract(content);
            if (json == null || json.isBlank()) {
                throw new CareerAgentException("AI_PARSE_FAILED", "AI 返回内容中未找到 JSON 对象");
            }
            return mapper.readTree(json);
        } catch (CareerAgentException e) {
            throw e;
        } catch (AiGateway.AiUnavailableException e) {
            log.warn("career Agent 模型调用失败 skill={}: {}", skillName, e.getMessage());
            throw new CareerAgentException("AI_UNAVAILABLE", e.getMessage());
        } catch (JsonProcessingException e) {
            throw new CareerAgentException("AI_PARSE_FAILED", "AI 产出不是合法 JSON：" + e.getOriginalMessage());
        } catch (Exception e) {
            log.warn("career Agent 执行异常 skill={}", skillName, e);
            throw new CareerAgentException("AI_UNAVAILABLE", "模型调用失败：" + e.getMessage());
        }
    }

    /** 读取提示词模板；模板缺失属于部署错误，按 422 降级而非 5xx。 */
    String loadSkill(String skillName) {
        try (InputStream stream = CareerAgentSupport.class.getResourceAsStream("/skills/" + skillName + ".md")) {
            if (stream == null) {
                throw new CareerAgentException("AI_PROMPT_MISSING", "提示词模板缺失：" + skillName);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (CareerAgentException e) {
            throw e;
        } catch (IOException e) {
            throw new CareerAgentException("AI_PROMPT_MISSING", "提示词模板读取失败：" + skillName);
        }
    }

    /** 单个 JSON 输入的紧凑文本；空缺统一输出「（无）」供提示词识别。 */
    public String compact(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode() ? NO_INPUT : node.toString();
    }

    /** 列表输入（前几轮复盘摘要 / Offer 列表）的紧凑文本。 */
    public String compactList(List<JsonNode> nodes) {
        return nodes == null || nodes.isEmpty() ? NO_INPUT : nodes.toString();
    }

    /** 输入文本截断，保护模型上下文。 */
    static String truncate(String text, int maxChars) {
        String value = text == null ? "" : text;
        return value.length() <= maxChars ? value : value.substring(0, maxChars);
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test`（cwd: `springcloud-v2`）
Expected: ai-service 全部用例通过（含 Task 1/2 与本 Task 新增 7 例）。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): CareerAgentSupport 统一提示词加载与 JsonExtract 降级执行"
```

---

### Task 4: ResumeParseAgent + InternalCareerController（/resume-parse）

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/ResumeParseAgent.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/InternalCareerController.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/ResumeParseAgentTest.java`
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/InternalCareerControllerTest.java`

**Interfaces:**
- Consumes: Task 3 `CareerAgentSupport`、Task 1 `CareerAgentException`、common `ApiResponse`、common-feign `AiCareerClient.ResumeParseCommand`。
- Produces: `POST /internal/ai/career/resume-parse`（`parseResume(ResumeParseCommand) -> ApiResponse<JsonNode>`，data=profileJson §2.1）；`InternalCareerController.respond` 降级包装器（后续 4 个端点复用）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/ResumeParseAgentTest.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ResumeParseAgentTest {

    private CareerAgentSupport support;
    private ResumeParseAgent agent;

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new ResumeParseAgent(support);
    }

    @Test
    void 空简历原文直接拒绝不消耗模型调用() {
        assertThatThrownBy(() -> agent.parse(new AiCareerClient.ResumeParseCommand("u-1", "r-1", "   ")))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("EMPTY_RESUME_TEXT"));
        verifyNoInteractions(support);
    }

    @Test
    void 组装提示词并透传模型产出() {
        JsonNode payload = new ObjectMapper().createObjectNode().put("summary", "5 年 Java 后端");
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        when(support.run(eq(ResumeParseAgent.SKILL), block.capture(), eq(ResumeParseAgent.MAX_TOKENS)))
                .thenReturn(payload);

        JsonNode result = agent.parse(new AiCareerClient.ResumeParseCommand("u-1", "r-1",
                "张三，5 年 Java 经验，负责订单系统"));

        assertThat(result).isSameAs(payload);
        assertThat(block.getValue()).contains("张三").contains("简历原文");
    }

    @Test
    void 超长简历原文被截断保护上下文() {
        when(support.run(anyString(), anyString(), anyInt()))
                .thenReturn(new ObjectMapper().createObjectNode());
        agent.parse(new AiCareerClient.ResumeParseCommand("u-1", "r-1", "字".repeat(40000)));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(ResumeParseAgent.SKILL), block.capture(), eq(ResumeParseAgent.MAX_TOKENS));
        assertThat(block.getValue().length()).isLessThan(40000);
    }
}
```

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/InternalCareerControllerTest.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 内部端点降级语义：成功 ApiResponse.ok(data=产出)；CareerAgentException 原样透传
 * （由 common-web GlobalExceptionHandler 渲染 422 + failure 信封）；未预期异常兜底转
 * AI_GENERATION_FAILED——内部端点永不 5xx。
 */
class InternalCareerControllerTest {

    // Task 4 形态：仅 mock ResumeParseAgent；Task 5-8 逐个追加 mock 与构造参数
    private ResumeParseAgent resumeParseAgent;
    private InternalCareerController controller;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        resumeParseAgent = mock(ResumeParseAgent.class);
        controller = new InternalCareerController(resumeParseAgent);
    }

    @Test
    void 简历解析成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().put("summary", "5 年 Java");
        when(resumeParseAgent.parse(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.parseResume(
                new AiCareerClient.ResumeParseCommand("u-1", "r-1", "张三的简历"));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
        assertThat(response.error()).isNull();
    }

    @Test
    void 降级异常原样透传由GlobalExceptionHandler渲染422() {
        when(resumeParseAgent.parse(any()))
                .thenThrow(new CareerAgentException("AI_NOT_CONFIGURED", "未配置模型密钥"));

        assertThatThrownBy(() -> controller.parseResume(
                new AiCareerClient.ResumeParseCommand("u-1", "r-1", "张三的简历")))
                .isInstanceOfSatisfying(CareerAgentException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(422);
                    assertThat(e.getCode()).isEqualTo("AI_NOT_CONFIGURED");
                });
    }

    @Test
    void 未预期异常统一转为AI_GENERATION_FAILED() {
        when(resumeParseAgent.parse(any())).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> controller.parseResume(
                new AiCareerClient.ResumeParseCommand("u-1", "r-1", "张三的简历")))
                .isInstanceOfSatisfying(CareerAgentException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(422);
                    assertThat(e.getCode()).isEqualTo("AI_GENERATION_FAILED");
                });
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=ResumeParseAgentTest,InternalCareerControllerTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 ResumeParseAgent / InternalCareerController`。

- [ ] **Step 3: 实现 ResumeParseAgent**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/ResumeParseAgent.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * 简历解析 Agent：简历原文 → profileJson（教育/经历/项目/技能/亮点/风险点）。
 * 输出 schema 见本计划 Produces 第 2.1 节；career 侧把 data 整体落库为 Resume.profileJson。
 */
@Service
public class ResumeParseAgent {

    static final String SKILL = "resume-parse";
    static final int MAX_TOKENS = 2000;
    /** 简历原文进入提示词的最大字符数，超出部分截断。 */
    static final int MAX_RAW_TEXT_CHARS = 30_000;

    private final CareerAgentSupport support;

    public ResumeParseAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode parse(AiCareerClient.ResumeParseCommand command) {
        if (command == null || command.rawText() == null || command.rawText().isBlank()) {
            throw new CareerAgentException("EMPTY_RESUME_TEXT", "简历原文为空，无法解析档案");
        }
        String userBlock = """
                请解析以下简历原文，输出 profileJson。

                简历原文：
                %s""".formatted(CareerAgentSupport.truncate(command.rawText(), MAX_RAW_TEXT_CHARS));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
```

- [ ] **Step 4: 实现 InternalCareerController（首个端点）**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/InternalCareerController.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.function.Supplier;

/**
 * career-service 专用内部 AI 端点（计划① AiCareerClient 契约的服务端实现，
 * /internal/** 由 InternalAuthFilter 的 X-Internal-Token 保护）。
 * 成功：HTTP 200 + ApiResponse.ok(data=Agent 产出 JSON 对象，不带 generated 包装)；
 * 失败：CareerAgentException（固定 422）经 GlobalExceptionHandler 渲染为
 * ApiResponse.failure（data=null，error.code/message）——HTTP 恒不为 5xx，
 * career 侧 CareerAiGateway 捕获 FeignException 后统一走 generated=false + 配额退款。
 */
@RestController
@RequestMapping("/internal/ai/career")
public class InternalCareerController {

    private static final Logger log = LoggerFactory.getLogger(InternalCareerController.class);

    // Task 4 形态：仅注入 ResumeParseAgent；Task 5-8 逐个追加依赖，Task 8 达到最终 5 参构造器
    private final ResumeParseAgent resumeParseAgent;

    public InternalCareerController(ResumeParseAgent resumeParseAgent) {
        this.resumeParseAgent = resumeParseAgent;
    }

    /** 简历解析 → profileJson（Produces §2.1）。 */
    @PostMapping("/resume-parse")
    public ApiResponse<JsonNode> parseResume(@RequestBody AiCareerClient.ResumeParseCommand command) {
        return respond("resume-parse", () -> resumeParseAgent.parse(command));
    }

    /** 统一降级包装：未预期异常一律转 422 降级信封，内部端点永不 5xx。 */
    private ApiResponse<JsonNode> respond(String action, Supplier<JsonNode> call) {
        try {
            return ApiResponse.ok(call.get());
        } catch (CareerAgentException e) {
            log.warn("career Agent 降级 action={} code={}: {}", action, e.getCode(), e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("career Agent 未预期异常 action={}", action, e);
            throw new CareerAgentException("AI_GENERATION_FAILED", "AI 生成失败，请稍后重试");
        }
    }
}
```

> Task 5-8 将按同样节奏为 Controller 追加依赖与端点方法（每步均有测试守护）；构造器最终在 Task 8 达到 5 参形态，与 Produces 第 1 节的 5 个端点一一对应。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test`（cwd: `springcloud-v2`）
Expected: 全部通过（此前 Task 回归 + 本 Task 新增 6 例：ResumeParseAgentTest 3 例、InternalCareerControllerTest 3 例）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): ResumeParseAgent 与内部端点骨架（resume-parse）"
```

---

### Task 5: JdAnalysisAgent + /jd-analysis

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/JdAnalysisAgent.java`
- Modify: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/InternalCareerController.java`（追加依赖与方法）
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/JdAnalysisAgentTest.java`
- Modify: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/InternalCareerControllerTest.java`（追加用例）

**Interfaces:**
- Consumes: Task 3 `CareerAgentSupport`、Task 2 `jd-analysis.md`、`AiCareerClient.JdAnalysisCommand`。
- Produces: `POST /internal/ai/career/jd-analysis`（`analyzeJd(JdAnalysisCommand) -> ApiResponse<JsonNode>`，data=analysisJson §2.2；career 侧 `PositionService.attachAnalysis` 落库 `Position.analysisJson`）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/JdAnalysisAgentTest.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JdAnalysisAgentTest {

    private CareerAgentSupport support;
    private JdAnalysisAgent agent;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new JdAnalysisAgent(support);
    }

    @Test
    void 空JD原文直接拒绝不消耗模型调用() {
        assertThatThrownBy(() -> agent.analyze(
                new AiCareerClient.JdAnalysisCommand("u-1", "p-1", "  ", null)))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("EMPTY_JD_TEXT"));
        verifyNoInteractions(support);
    }

    @Test
    void 无简历档案时提示词标注占位并透传产出() {
        JsonNode payload = mapper.createObjectNode().put("positionTitle", "Java 后端");
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        when(support.run(eq(JdAnalysisAgent.SKILL), block.capture(), eq(JdAnalysisAgent.MAX_TOKENS)))
                .thenReturn(payload);

        JsonNode result = agent.analyze(new AiCareerClient.JdAnalysisCommand("u-1", "p-1",
                "负责订单系统研发，要求熟悉 Java 与 Kafka", null));

        assertThat(result).isSameAs(payload);
        assertThat(block.getValue()).contains("订单系统").contains(CareerAgentSupport.NO_INPUT);
    }

    @Test
    void 有简历档案时档案JSON进入提示词() {
        when(support.run(anyString(), anyString(), anyInt())).thenReturn(mapper.createObjectNode());
        JsonNode profile = mapper.createObjectNode().putArray("riskPoints").add("近半年空窗期");

        agent.analyze(new AiCareerClient.JdAnalysisCommand("u-1", "p-1", "负责订单系统研发", profile));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(JdAnalysisAgent.SKILL), block.capture(), eq(JdAnalysisAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("空窗期");
    }
}
```

在 `InternalCareerControllerTest` 追加（同时把 setUp 改为 Task 5 形态）：

```java
    // setUp 追加（放在 resumeParseAgent 之后）：
    //   jdAnalysisAgent = mock(JdAnalysisAgent.class);
    //   controller = new InternalCareerController(resumeParseAgent, jdAnalysisAgent);

    @Test
    void jd分析成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().put("matchScore", 78);
        when(jdAnalysisAgent.analyze(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.analyzeJd(
                new AiCareerClient.JdAnalysisCommand("u-1", "p-1", "负责订单系统研发", null));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
    }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=JdAnalysisAgentTest,InternalCareerControllerTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 JdAnalysisAgent`（Controller 测试因双参构造器不存在同样编译失败）。

- [ ] **Step 3: 实现 JdAnalysisAgent**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/JdAnalysisAgent.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * JD 分析 Agent：JD 原文 + 可选简历档案 → analysisJson
 * （职责/要求/技术栈/考察点/薪资线索 + 匹配度评分、差距清单）。
 * 输出 schema 见本计划 Produces 第 2.2 节；该结构同时是
 * BriefingCommand.positionAnalysis 与 OnboardingPlanCommand.positionAnalysis 的输入形状。
 */
@Service
public class JdAnalysisAgent {

    static final String SKILL = "jd-analysis";
    static final int MAX_TOKENS = 1800;
    /** JD 原文进入提示词的最大字符数。 */
    static final int MAX_JD_TEXT_CHARS = 20_000;

    private final CareerAgentSupport support;

    public JdAnalysisAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode analyze(AiCareerClient.JdAnalysisCommand command) {
        if (command == null || command.jdText() == null || command.jdText().isBlank()) {
            throw new CareerAgentException("EMPTY_JD_TEXT", "JD 原文为空，无法分析");
        }
        String userBlock = """
                请分析以下 JD，输出 analysisJson。

                JD 原文：
                %s

                简历档案（为「%s」时 matchScore 输出 null、gaps 输出 []）：
                %s""".formatted(
                CareerAgentSupport.truncate(command.jdText(), MAX_JD_TEXT_CHARS),
                CareerAgentSupport.NO_INPUT,
                support.compact(command.resumeProfile()));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
```

- [ ] **Step 4: Controller 追加端点**

`InternalCareerController` 增加字段、构造参数与方法（构造器变为双参）：

```java
    private final JdAnalysisAgent jdAnalysisAgent;

    public InternalCareerController(ResumeParseAgent resumeParseAgent, JdAnalysisAgent jdAnalysisAgent) {
        this.resumeParseAgent = resumeParseAgent;
        this.jdAnalysisAgent = jdAnalysisAgent;
    }

    /** JD 分析 → analysisJson（Produces §2.2）。 */
    @PostMapping("/jd-analysis")
    public ApiResponse<JsonNode> analyzeJd(@RequestBody AiCareerClient.JdAnalysisCommand command) {
        return respond("jd-analysis", () -> jdAnalysisAgent.analyze(command));
    }
```

（`import com.aiinterview.v2.common.feign.client.AiCareerClient;` 已存在。）

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test`（cwd: `springcloud-v2`）
Expected: 全部通过（新增 JdAnalysisAgentTest 3 例 + Controller 1 例）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): JdAnalysisAgent 与 jd-analysis 内部端点"
```

---

### Task 6: RoundBriefingAgent + /round-briefing

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/RoundBriefingAgent.java`
- Modify: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/InternalCareerController.java`（追加）
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/RoundBriefingAgentTest.java`
- Modify: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/InternalCareerControllerTest.java`（追加）

**Interfaces:**
- Consumes: Task 3 `CareerAgentSupport`、Task 2 `round-briefing.md`、`AiCareerClient.BriefingCommand`。
- Produces: `POST /internal/ai/career/round-briefing`（`roundBriefing(BriefingCommand) -> ApiResponse<JsonNode>`，data=briefingJson §2.3；career 侧 `RoundService.briefing` 落库 `InterviewRound.briefingJson`）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/RoundBriefingAgentTest.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoundBriefingAgentTest {

    private CareerAgentSupport support;
    private RoundBriefingAgent agent;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new RoundBriefingAgent(support);
    }

    @Test
    void 全空输入时四个数据块均标注占位说明() {
        when(support.run(anyString(), anyString(), anyInt())).thenReturn(mapper.createObjectNode());

        agent.roundBriefing(new AiCareerClient.BriefingCommand("u-1", "rd-1", null, null, null, null));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(RoundBriefingAgent.SKILL), block.capture(), eq(RoundBriefingAgent.MAX_TOKENS));
        // JD 分析 / 简历档案 / 复盘摘要 / 公司信息 共 4 处「（无）」
        assertThat(block.getValue().split(CareerAgentSupport.NO_INPUT, -1).length - 1).isEqualTo(4);
    }

    @Test
    void 复盘摘要与公司信息进入提示词并透传产出() {
        JsonNode payload = mapper.createObjectNode().put("summary", "重点准备消息队列");
        when(support.run(eq(RoundBriefingAgent.SKILL), anyString(), eq(RoundBriefingAgent.MAX_TOKENS)))
                .thenReturn(payload);
        JsonNode analysis = mapper.createObjectNode().putArray("focusPoints").add("Kafka 消息可靠性");
        JsonNode company = mapper.createObjectNode().put("name", "字节跳动").put("industry", "互联网");
        JsonNode summary = mapper.createObjectNode().put("weak", "消息队列掌握不牢");

        JsonNode result = agent.roundBriefing(new AiCareerClient.BriefingCommand("u-1", "rd-1",
                analysis, null, List.of(summary), company));

        assertThat(result).isSameAs(payload);
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(RoundBriefingAgent.SKILL), block.capture(), eq(RoundBriefingAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("Kafka 消息可靠性").contains("字节跳动").contains("消息队列掌握不牢");
    }
}
```

在 `InternalCareerControllerTest` 追加（setUp 追加 `roundBriefingAgent = mock(RoundBriefingAgent.class);`，构造器追加第三参）：

```java
    @Test
    void 轮次提纲成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().putArray("predictedQuestions").addObject()
                .put("question", "讲讲 Kafka 消息丢失场景");
        when(roundBriefingAgent.roundBriefing(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.roundBriefing(
                new AiCareerClient.BriefingCommand("u-1", "rd-1", null, null, null, null));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
    }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=RoundBriefingAgentTest,InternalCareerControllerTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 RoundBriefingAgent`。

- [ ] **Step 3: 实现 RoundBriefingAgent**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/RoundBriefingAgent.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * 轮次前情提纲 Agent：JD 分析 + 简历档案 + 前几轮复盘摘要 + 公司信息 → briefingJson
 * （公司速览/高频问题预测/自我介绍要点/弱化点/反问建议）。
 * 输出 schema 见本计划 Produces 第 2.3 节；career 侧把 data 整体落库为 InterviewRound.briefingJson。
 * 注意：career 第一版对 previousSummaries 传 List.of()，Agent 必须容忍空列表。
 */
@Service
public class RoundBriefingAgent {

    static final String SKILL = "round-briefing";
    static final int MAX_TOKENS = 2200;

    private final CareerAgentSupport support;

    public RoundBriefingAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode roundBriefing(AiCareerClient.BriefingCommand command) {
        String userBlock = """
                请为即将到来的面试轮次生成前情提纲，输出 briefingJson。

                职位 JD 分析：
                %s

                简历档案：
                %s

                前几轮复盘摘要（数组）：
                %s

                公司信息：
                %s""".formatted(
                support.compact(command.positionAnalysis()),
                support.compact(command.resumeProfile()),
                support.compactList(command.previousSummaries()),
                support.compact(command.companyInfo()));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
```

- [ ] **Step 4: Controller 追加端点**

`InternalCareerController` 构造器追加第三参并增加方法：

```java
    private final RoundBriefingAgent roundBriefingAgent;

    // 构造器签名（Task 6 形态）：
    // public InternalCareerController(ResumeParseAgent resumeParseAgent, JdAnalysisAgent jdAnalysisAgent,
    //                                 RoundBriefingAgent roundBriefingAgent) { ... }

    /** 轮次前情提纲 → briefingJson（Produces §2.3）。 */
    @PostMapping("/round-briefing")
    public ApiResponse<JsonNode> roundBriefing(@RequestBody AiCareerClient.BriefingCommand command) {
        return respond("round-briefing", () -> roundBriefingAgent.roundBriefing(command));
    }
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test`（cwd: `springcloud-v2`）
Expected: 全部通过（新增 RoundBriefingAgentTest 2 例 + Controller 1 例）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): RoundBriefingAgent 与 round-briefing 内部端点"
```

---

### Task 7: OfferCompareAgent + /offer-compare

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/OfferCompareAgent.java`
- Modify: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/InternalCareerController.java`（追加）
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/OfferCompareAgentTest.java`
- Modify: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/InternalCareerControllerTest.java`（追加）

**Interfaces:**
- Consumes: Task 3 `CareerAgentSupport`、Task 2 `offer-compare.md`、`AiCareerClient.OfferCompareCommand`（offers ≥ 2 由 career `OfferService.compare` 保证，Agent 不重复校验）。
- Produces: `POST /internal/ai/career/offer-compare`（`compareOffers(OfferCompareCommand) -> ApiResponse<JsonNode>`，data=analysisJson §2.4；career 侧即时返回于 `POST /offers/compare` 响应体 `analysis` 字段，不落库）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/OfferCompareAgentTest.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferCompareAgentTest {

    private CareerAgentSupport support;
    private OfferCompareAgent agent;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new OfferCompareAgent(support);
    }

    @Test
    void offer列表与偏好进入提示词并透传产出() {
        JsonNode payload = mapper.createObjectNode().put("verdict", "倾向 Offer A");
        when(support.run(eq(OfferCompareAgent.SKILL), anyString(), eq(OfferCompareAgent.MAX_TOKENS)))
                .thenReturn(payload);
        JsonNode offerA = mapper.createObjectNode().put("id", "of-1").put("baseSalary", "28k");
        JsonNode offerB = mapper.createObjectNode().put("id", "of-2").put("baseSalary", "30000");

        JsonNode result = agent.compareOffers(new AiCareerClient.OfferCompareCommand("u-1",
                List.of(offerA, offerB), null));

        assertThat(result).isSameAs(payload);
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(OfferCompareAgent.SKILL), block.capture(), eq(OfferCompareAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("of-1").contains("28k").contains("30000")
                .contains(CareerAgentSupport.NO_INPUT);
    }

    @Test
    void 用户偏好进入提示词() {
        when(support.run(anyString(), anyString(), anyInt())).thenReturn(mapper.createObjectNode());
        JsonNode preference = mapper.createObjectNode().put("priority", "薪资").put("notes", "希望通勤 40 分钟内");

        agent.compareOffers(new AiCareerClient.OfferCompareCommand("u-1",
                List.of(mapper.createObjectNode().put("id", "of-1"),
                        mapper.createObjectNode().put("id", "of-2")), preference));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(OfferCompareAgent.SKILL), block.capture(), eq(OfferCompareAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("薪资").contains("通勤 40 分钟内");
    }
}
```

在 `InternalCareerControllerTest` 追加（setUp 追加 `offerCompareAgent = mock(OfferCompareAgent.class);`，构造器追加第四参）：

```java
    @Test
    void offer对比成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().put("verdict", "倾向 Offer A");
        when(offerCompareAgent.compareOffers(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.compareOffers(new AiCareerClient.OfferCompareCommand(
                "u-1", List.of(mapper.createObjectNode().put("id", "of-1"),
                mapper.createObjectNode().put("id", "of-2")), null));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
    }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=OfferCompareAgentTest,InternalCareerControllerTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 OfferCompareAgent`。

- [ ] **Step 3: 实现 OfferCompareAgent**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/OfferCompareAgent.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * 多 Offer 对比 Agent：2~N 个 Offer 结构化数据 + 用户偏好 → analysisJson
 * （量化对比/维度评分/风险提示/建议倾向）。输出 schema 见本计划 Produces 第 2.4 节；
 * career 侧即时返回不落库。金额字段为用户自由填写的字符串，数值规整由提示词约束。
 */
@Service
public class OfferCompareAgent {

    static final String SKILL = "offer-compare";
    static final int MAX_TOKENS = 2200;

    private final CareerAgentSupport support;

    public OfferCompareAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode compareOffers(AiCareerClient.OfferCompareCommand command) {
        String userBlock = """
                请对比以下 Offer 并输出 analysisJson。

                Offer 列表（每个对象的 id 需原样回填到输出的 offerId）：
                %s

                用户偏好（为「%s」时按通用平衡权重）：
                %s""".formatted(
                support.compactList(command.offers()),
                CareerAgentSupport.NO_INPUT,
                support.compact(command.preference()));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
```

- [ ] **Step 4: Controller 追加端点**

`InternalCareerController` 构造器追加第四参并增加方法：

```java
    private final OfferCompareAgent offerCompareAgent;

    // 构造器签名（Task 7 形态）：
    // public InternalCareerController(ResumeParseAgent resumeParseAgent, JdAnalysisAgent jdAnalysisAgent,
    //                                 RoundBriefingAgent roundBriefingAgent, OfferCompareAgent offerCompareAgent) { ... }

    /** 多 Offer 对比 → analysisJson（Produces §2.4）。 */
    @PostMapping("/offer-compare")
    public ApiResponse<JsonNode> compareOffers(@RequestBody AiCareerClient.OfferCompareCommand command) {
        return respond("offer-compare", () -> offerCompareAgent.compareOffers(command));
    }
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test`（cwd: `springcloud-v2`）
Expected: 全部通过（新增 OfferCompareAgentTest 2 例 + Controller 1 例）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): OfferCompareAgent 与 offer-compare 内部端点"
```

---

### Task 8: OnboardingPlanAgent + /onboarding-plan

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/OnboardingPlanAgent.java`
- Modify: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/InternalCareerController.java`（追加第五个依赖与方法，构造器达到最终 5 参形态）
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/OnboardingPlanAgentTest.java`
- Modify: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/InternalCareerControllerTest.java`（追加）

**Interfaces:**
- Consumes: Task 3 `CareerAgentSupport`、Task 2 `onboarding-plan.md`、`AiCareerClient.OnboardingPlanCommand`。
- Produces: `POST /internal/ai/career/onboarding-plan`（`onboardingPlan(OnboardingPlanCommand) -> ApiResponse<JsonNode>`，data=`{"checklist":[...],"goals":{...}}` §2.5；career 侧 `OnboardingPlanService.generate` 按顶层键拆分落库为 `OnboardingPlan.checklistJson` 与 `goalsJson`）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/OnboardingPlanAgentTest.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OnboardingPlanAgentTest {

    private CareerAgentSupport support;
    private OnboardingPlanAgent agent;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new OnboardingPlanAgent(support);
    }

    @Test
    void offer与JD分析进入提示词并透传产出() {
        JsonNode payload = mapper.createObjectNode().putArray("checklist").addObject()
                .put("item", "与 HR 确认报到时间").put("priority", "必须");
        when(support.run(eq(OnboardingPlanAgent.SKILL), anyString(), eq(OnboardingPlanAgent.MAX_TOKENS)))
                .thenReturn(payload);
        JsonNode offer = mapper.createObjectNode().put("id", "of-1").put("location", "北京");
        JsonNode analysis = mapper.createObjectNode().putArray("responsibilities").add("负责订单服务");

        JsonNode result = agent.onboardingPlan(
                new AiCareerClient.OnboardingPlanCommand("u-1", "of-1", offer, analysis));

        assertThat(result).isSameAs(payload);
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(OnboardingPlanAgent.SKILL), block.capture(), eq(OnboardingPlanAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("of-1").contains("北京").contains("订单服务");
    }

    @Test
    void 无JD分析时提示词标注占位按通用岗位制定() {
        when(support.run(anyString(), anyString(), anyInt())).thenReturn(mapper.createObjectNode());
        JsonNode offer = mapper.createObjectNode().put("id", "of-1");

        agent.onboardingPlan(new AiCareerClient.OnboardingPlanCommand("u-1", "of-1", offer, null));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(OnboardingPlanAgent.SKILL), block.capture(), eq(OnboardingPlanAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains(CareerAgentSupport.NO_INPUT);
    }
}
```

在 `InternalCareerControllerTest` 追加（setUp 恢复为最终形态：5 个 mock + 5 参构造器）：

```java
    @Test
    void 入职计划成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().putArray("checklist").addObject()
                .put("item", "与 HR 确认报到时间");
        when(onboardingPlanAgent.onboardingPlan(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.onboardingPlan(new AiCareerClient.OnboardingPlanCommand(
                "u-1", "of-1", mapper.createObjectNode().put("id", "of-1"), null));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
    }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test -Dtest=OnboardingPlanAgentTest,InternalCareerControllerTest -Dsurefire.failIfNoSpecifiedTests=false`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 OnboardingPlanAgent`。

- [ ] **Step 3: 实现 OnboardingPlanAgent**

创建 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/career/OnboardingPlanAgent.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * 入职计划 Agent：Offer 数据 + 入职职位 JD 分析 → data：{"checklist":[...],"goals":{...}}。
 * 顶层键 checklist/goals 是 career 侧 OnboardingPlanService.payloadField 的硬合同
 * （拆分落库为 OnboardingPlan.checklistJson 与 goalsJson），schema 见 Produces 第 2.5 节。
 */
@Service
public class OnboardingPlanAgent {

    static final String SKILL = "onboarding-plan";
    static final int MAX_TOKENS = 2400;

    private final CareerAgentSupport support;

    public OnboardingPlanAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode onboardingPlan(AiCareerClient.OnboardingPlanCommand command) {
        String userBlock = """
                请为已接受的 Offer 生成入职计划，输出 data（顶层键固定为 checklist 与 goals）。

                Offer 数据：
                %s

                入职职位 JD 分析（为「%s」时按通用岗位保守制定）：
                %s""".formatted(
                support.compact(command.offer()),
                CareerAgentSupport.NO_INPUT,
                support.compact(command.positionAnalysis()));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
```

- [ ] **Step 4: Controller 追加端点（最终形态）**

`InternalCareerController` 追加第五个依赖，构造器达到最终 5 参形态，并增加方法：

```java
    private final OnboardingPlanAgent onboardingPlanAgent;

    // 构造器最终形态（与 Task 4 展示的完整类一致）：
    // public InternalCareerController(ResumeParseAgent resumeParseAgent, JdAnalysisAgent jdAnalysisAgent,
    //                                 RoundBriefingAgent roundBriefingAgent, OfferCompareAgent offerCompareAgent,
    //                                 OnboardingPlanAgent onboardingPlanAgent) { ... }

    /** 入职计划 → data：{"checklist":[...],"goals":{...}}（Produces §2.5）。 */
    @PostMapping("/onboarding-plan")
    public ApiResponse<JsonNode> onboardingPlan(@RequestBody AiCareerClient.OnboardingPlanCommand command) {
        return respond("onboarding-plan", () -> onboardingPlanAgent.onboardingPlan(command));
    }
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test`（cwd: `springcloud-v2`）
Expected: 全部通过（新增 OnboardingPlanAgentTest 2 例 + Controller 1 例）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "feat(ai): OnboardingPlanAgent 与 onboarding-plan 内部端点"
```

---

### Task 9: 端点契约锁定 + 全量回归

**Files:**
- Create: `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerEndpointsContractTest.java`

**Interfaces:**
- Consumes: 全部已实现类；`AiServiceApplication`（Task 1 注解）。
- Produces: 契约守护测试——5 个端点路径、命令参数类型、端点前缀一旦漂移立即失败（对齐计划① `InternalClientsContractTest` 的守护风格）。

- [ ] **Step 1: 编写契约测试（本测试应直接通过，作为回归守护）**

创建 `springcloud-v2/services/ai-service/src/test/java/com/aiinterview/v2/ai/career/CareerEndpointsContractTest.java`：

```java
package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 锁定计划②对计划① AiCareerClient 契约的服务端实现：
 * 路径前缀、5 个端点子路径与命令参数类型一旦变化，此测试立即失败。
 */
class CareerEndpointsContractTest {

    @Test
    void 端点前缀与计划①合同一致() {
        RequestMapping mapping = InternalCareerController.class.getAnnotation(RequestMapping.class);
        assertThat(mapping).isNotNull();
        assertThat(mapping.value()).containsExactly("/internal/ai/career");
    }

    @Test
    void 五个端点子路径与计划①逐字一致() {
        assertThat(postPaths("parseResume")).containsExactly("/resume-parse");
        assertThat(postPaths("analyzeJd")).containsExactly("/jd-analysis");
        assertThat(postPaths("roundBriefing")).containsExactly("/round-briefing");
        assertThat(postPaths("compareOffers")).containsExactly("/offer-compare");
        assertThat(postPaths("onboardingPlan")).containsExactly("/onboarding-plan");
    }

    @Test
    void 命令DTO复用AiCareerClient的记录类() throws Exception {
        Method parse = InternalCareerController.class.getMethod("parseResume", AiCareerClient.ResumeParseCommand.class);
        assertThat(parse.getReturnType()).isEqualTo(com.aiinterview.v2.common.api.ApiResponse.class);
        assertThat(InternalCareerController.class.getMethod("analyzeJd", AiCareerClient.JdAnalysisCommand.class)).isNotNull();
        assertThat(InternalCareerController.class.getMethod("roundBriefing", AiCareerClient.BriefingCommand.class)).isNotNull();
        assertThat(InternalCareerController.class.getMethod("compareOffers", AiCareerClient.OfferCompareCommand.class)).isNotNull();
        assertThat(InternalCareerController.class.getMethod("onboardingPlan", AiCareerClient.OnboardingPlanCommand.class)).isNotNull();
    }

    private List<String> postPaths(String methodName) {
        return Arrays.stream(InternalCareerController.class.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName))
                .filter(m -> m.isAnnotationPresent(PostMapping.class))
                .map(m -> m.getAnnotation(PostMapping.class).value()[0])
                .toList();
    }
}
```

- [ ] **Step 2: 运行 ai-service 全模块测试**

Run: `mvn -q -f services/pom.xml -pl ai-service -am test`（cwd: `springcloud-v2`）
Expected: 全部通过（契约测试 3 例 + 此前累计约 36 例：异常 1、Feign 装配 1、模板 5、执行器 7、简历 3+3、JD 3+1、提纲 2+1、对比 2+1、入职 2+1）。

- [ ] **Step 3: 全量回归**

Run: `npm run java:test`（cwd: `springcloud-v2`）
Expected: 全部 Java 模块测试通过；`CareerAgentSupportTest` 对 `resources/skills/` 模板的依赖在打包含资源的模块内自洽（ai-service 单模块与全量均通过）。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/services/ai-service; git commit -m "test(ai): career 五端点契约锁定测试与全量回归"
```

---

## 验证清单（全部 Task 完成后）

- [ ] `mvn -q -f services/pom.xml -pl ai-service -am test`（cwd: `springcloud-v2`）通过。
- [ ] `npm run java:test`（cwd: `springcloud-v2`）全量回归通过。
- [ ] 手工冒烟（可选，需本地 Nacos + PostgreSQL + 有效 AI_API_KEY）：
  1. 启动 ai-service，向 `POST /internal/ai/career/resume-parse` 携带 X-Internal-Token 与 `{"userId":"u-1","resumeId":"r-1","rawText":"张三，5 年 Java…"}` 发请求 → HTTP 200，`data.education/experiences/skills` 为非空结构。
  2. 不配置 AI_API_KEY 重启后重发 → HTTP 422，body 为 `{"success":false,"data":null,"error":{"code":"AI_NOT_CONFIGURED",...}}`（永不 5xx）。
- [ ] career-service 联调（依赖计划①完成）：上传简历 → `profileJson` 落库；`POST /offers/compare` AI 失败时返回 `{"generated":false,...}` 且配额退款（FeignException 422 路径）。

## 实施者备注（Implementer Notes）

- 失败信封 **不要** 改为 `data={"generated":false,...}`：career 侧以 payload 非空判定成功并整体落库，那样会污染 `profileJson/briefingJson` 并跳过退款（依据见 Produces 第 4 节与计划① Task 9/11/12/13 消费代码）。
- `onboarding-plan` 的 data 顶层键 `checklist`/`goals` 与计划① `OnboardingPlanService.payloadField` 取值逻辑硬耦合，字段名不可调整；`goals` 的 `30/60/90` 为字符串键。
- 提示词模板与 Produces §2 schema 是同一合同的两面：改 schema 必须同步改模板，`CareerPromptsTest` 的关键字断言会拦截遗漏。
- 计划④（全局智能体）若复用 `CareerAgentSupport`，其 `run(skillName, userBlock, maxTokens)` 对任意 skills/ 模板可用，无需为 assistant 另建执行器。
- 若后续给 Agent 输出加质量归一化（如 Offer 金额解析），只允许在 Agent 类内、`support.run` 返回之后做纯 JSON 变换，不得引入第二次模型调用。
