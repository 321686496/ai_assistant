# 计划①：基础设施 + career-service 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 新增第 10 个微服务 `career-service`，承载求职管道 7 实体（Company/Position/Resume/Application/InterviewRound/Offer/OnboardingPlan）的全生命周期 API、状态机与异步简历解析；同步落地 common 常量与内部 Feign 客户端、knowledge-service 文本抽取内部接口、user-service AI 配额项、interview-service 申请关联字段、api-gateway 路由、deploy compose 与 admin-service 管道统计，为后续 5 个计划（AI Agent 组、question-service、全局智能体、Web、Flutter）提供数据与接口底座。

**Architecture:** career-service 完全对齐 interview-service / knowledge-service 的既有模式：Spring Boot 3.5 + Nacos 注册 + PostgreSQL 独立 schema（`career`）+ Flyway + common-web 鉴权（IdentityFilter/InternalAuthFilter/GlobalExceptionHandler）+ common-feign 内部调用。简历文件存 MinIO，解析用 `@Async` 状态机（PROCESSING/READY/FAILED，与 knowledge-service 文档状态机同构）。AI 产出字段（`analysisJson/profileJson/briefingJson/checklistJson/goalsJson`）一律可空，career-service 经 common-feign 调 ai-service（计划②实现），ai-service 未就绪或失败时降级：状态机不阻塞、字段保持空、可凭 `requestId` 重试。`Interview` 增加可选 `applicationId/roundId`，不填时行为完全不变。

**Tech Stack:** Java 21 / Spring Boot 3.5.11 / Spring Cloud 2025.0.1 / Nacos / PostgreSQL + Flyway / MinIO Java SDK 8.5.12 / OpenFeign / JUnit 5 + Mockito + AssertJ / Docker Compose

**Spec:** `docs/superpowers/specs/2026-12-15-career-pipeline-design.md` 第 2、3、7、8、9 节

## Global Constraints

- **Java 21 必须**：所有构建/测试命令在 `springcloud-v2` 目录下执行；全量回归 `npm run java:test`（即 `mvn -B -f pom.xml test`），单模块 `mvn -q -f services/pom.xml -pl <module> test`。Java 17 环境会因 `release version 21 not supported` 编译失败。
- **Nacos 注册**：career-service 的 `spring.application.name=career-service`，主类 `@EnableDiscoveryClient`；服务发现与 Feign 均依赖注册中心。
- **UserContext 鉴权**：对外接口一律 `UserContext.requireUserId()` 取用户；资源归属校验失败（访问他人资源）一律返回 404（`*_NOT_FOUND`），不暴露资源存在性。`/internal/**` 路径由 common-web `InternalAuthFilter`（X-Internal-Token）保护，不经网关签名。
- **AI 字段可空可重试**：`analysisJson/profileJson/briefingJson/checklistJson/goalsJson` 数据库列允许 NULL；AI 调用失败不抛 5xx（返回 `{"generated":false,"error":...}` 并退回配额），状态机永不因 AI 失败卡住；FAILED 的简历解析可通过重新上传（多版本）恢复，AI 档案可通过 `POST /resumes/{id}/analyze` 重触发。
- **requestId 幂等**：AI 生成类 POST 均接受可选 `requestId`（query param 或 body 字段），配额 operationId 统一为 `career:{action}:{entityId}:{requestId}`，复用 user-service `quota_operation` 幂等表去重；同 requestId 重试不会重复扣费。
- **删除级联规则**：删 Company/Position/Resume 前校验无未删除申请引用，否则 409；删申请级联**软删**其轮次与 Offer（`deleted=true`），并调用 interview-service 内部接口解除 Interview 的 `applicationId/roundId` 关联（Interview 记录保留）。
- **409 状态机错误**：非法状态流转抛 `BusinessException.conflict`，code 使用 `ILLEGAL_TRANSITION`，message 带当前状态说明（如"申请当前状态为 WISHLIST，不允许流转到 CLOSED 之外的目标"——实际 message 见 Task 10）；terminal 状态（ACCEPTED/REJECTED/CLOSED 等）不可再流转。
- **向后兼容**：`Interview` 不携带 `applicationId/roundId` 时所有现有行为不变（含 WebSocket start 不传新字段、报告生成、列表展示）；user-service 现有 `minutes/credits` 扣减接口签名与语义不变；api-gateway 本计划**只加** `/api/v2/career/**` 路由，`QUESTIONS` 前缀仅加常量、路由留给计划③。
- 所有代码注释使用中文；JPA `ddl-auto: validate`，schema 变更必须走 Flyway 迁移文件；career 数据独立在 PostgreSQL `career` schema。
- 每个 Task 结束执行 git commit（中文提交信息），commit 命令的工作目录为仓库根 `D:\projects\ai_interview_assistant`（PowerShell 5 下多条命令用分号分隔，不使用 `&&`）。

## 跨计划接口合同（Produces 汇总）

> 本节是计划②③④⑤⑥的引用基准。实现完成后以下签名即为稳定契约，后续计划按此消费，不得在本计划内随意改名。

### 1. common 常量（Task 1）

- `com.aiinterview.v2.common.api.ApiPaths` 新增：
  - `public static final String CAREER = "/api/v2/career";`
  - `public static final String QUESTIONS = "/api/v2/questions";`（仅常量；网关路由在计划③加）
- `com.aiinterview.v2.common.quota.QuotaKeys` 新增（key 值即 JSON/DB 记录值）：
  - `public static final String RESUME_PARSE = "resumeParse";`
  - `public static final String OFFER_COMPARE = "offerCompare";`
  - `public static final String ONBOARDING_PLAN = "onboardingPlan";`
  - `public static final java.util.Set<String> ALL = Set.of(RESUME_PARSE, OFFER_COMPARE, ONBOARDING_PLAN);`
  - 计划③的 AI 生题 key（建议 `aiQuestionGen`）由计划③自行追加到此类。

### 2. common-feign 内部 Feign 客户端（Task 2，包 `com.aiinterview.v2.common.feign.client`）

使用方必须在主类声明 `@EnableFeignClients(basePackages = {"<自身包>", "com.aiinterview.v2.common.feign"})`（默认扫描不含 common 包）。

| 客户端 | 注解 | 方法签名 |
|---|---|---|
| `KnowledgeExtractClient` | `@FeignClient(name = "knowledge-service", path = "/internal/knowledge")` | `ApiResponse<ExtractPayload> extract(@RequestBody ExtractCommand command)`，其中 `ExtractCommand(String filename, String contentBase64)`、`ExtractPayload(String fileType, String text)` |
| `UserAiQuotaClient` | `@FeignClient(name = "user-service", path = "/internal/users")` | `ApiResponse<AiQuotaPayload> aiDebit(@PathVariable("id") String userId, @RequestBody AiDebitCommand command)`；`ApiResponse<java.util.Map<String, Long>> aiUsageStats()`；其中 `AiDebitCommand(String operationId, String quotaKey, String note)`、`AiQuotaPayload(int credits, String quotaKey)` |
| `CareerInternalClient` | `@FeignClient(name = "career-service", path = "/internal/career")` | `position(positionId, userId)` / `resumeProfile(resumeId, userId)` / `applicationStatus(applicationId, userId)` / `stats()`（签名详见 Task 2） |
| `AiCareerClient` | `@FeignClient(name = "ai-service", path = "/internal/ai/career")` | `parseResume` / `analyzeJd` / `roundBriefing` / `compareOffers` / `onboardingPlan`，返回 `ApiResponse<JsonNode>`（计划②必须按 Task 2 的命令记录类实现这 5 个内部端点） |

### 3. 内部 REST 接口

- knowledge-service（Task 3）：`POST /internal/knowledge/extract`，body `{"filename":"简历.pdf","contentBase64":"..."}`，data `{"fileType":"pdf","text":"..."}`；不支持类型 400 `UNSUPPORTED_TYPE`、空内容 400 `EMPTY_CONTENT`。
- user-service（Task 4）：
  - `POST /internal/users/{id}/quota/ai-debit`，body `{"operationId":"...","quotaKey":"resumeParse","note":"..."}`，data `{"credits":<剩余credits>,"quotaKey":"resumeParse"}`；每次固定扣 1 credit；幂等表主键为 operationId；未知 key 400 `UNKNOWN_QUOTA_KEY`；额度不足 402 `INSUFFICIENT_QUOTA`。
  - `GET /internal/users/ai-usage-stats`，data 为 `{"resumeParse":3,"offerCompare":1,...}`（按 quotaKey 聚合的调用次数）。
- interview-service（Task 5）：
  - `GET /internal/interviews/by-application/{applicationId}` → `ApiResponse<List<InterviewView>>`（InterviewView 新增 `applicationId`、`roundId` 可空字段）。
  - `POST /internal/interviews/detach-application`，body `{"applicationId":"..."}`，data `{"detached":<条数>}`。
- career-service（Task 14，供计划②智能体工具与 admin 消费）：
  - `GET /internal/career/positions/{positionId}?userId=...`
  - `GET /internal/career/resumes/{resumeId}/profile?userId=...`
  - `GET /internal/career/applications/{applicationId}/status?userId=...`
  - `GET /internal/career/stats`（无 userId，admin 只读统计）
  - payload 结构见 Task 14 的 record 定义（与 `CareerInternalClient` 中的记录类字段一一对应）。

### 4. career-service 对外 API（前缀 `/api/v2/career`，Task 7/9/10/11/12/13/14）

```
GET/POST   /companies                      DELETE /companies/{id}
GET/POST   /positions                      GET/PATCH/DELETE /positions/{id}
           POST /positions/{id}/analyze
GET/POST   /resumes（POST 为 multipart：file + requestId?）
GET/DELETE /resumes/{id}
           GET  /resumes/{id}/file
           POST /resumes/{id}/analyze      ← 规格第 9 节"AI 失败可重试"的落地端点（规格清单补充项）
GET/POST   /applications                   GET/PATCH/DELETE /applications/{id}
           POST /applications/{id}/rounds
GET/PATCH/DELETE /applications/{id}/rounds/{roundId}
           POST /rounds/{roundId}/briefing
           POST /applications/{id}/offers
GET/PATCH  /offers/{id}
           POST /offers/compare
           POST /offers/{id}/accept
GET/PATCH  /onboarding-plans/{applicationId}
```

请求/响应 JSON 字段名采用 camelCase（`companyId`、`jdText`、`analysisJson` 不直接外发——AI 产出字段以 `analysis`、`profile`、`briefing`、`checklist`、`goals` 名义以 JSON 对象形式返回，落库仍为字符串列）。状态枚举值（JSON 中出现的值）：Application `WISHLIST/APPLIED/INTERVIEWING/OFFER/ACCEPTED/REJECTED/CLOSED`，Position `OPEN/CLOSED`，Resume `PROCESSING/READY/FAILED`，Round `PLANNED/COMPLETED/CANCELLED`，Offer `RECEIVED/ACCEPTED/DECLINED/EXPIRED`。

### 5. 命名约定（跨计划合同）

- 包：`com.aiinterview.v2.career`，子包 `entity/repository/service/web/dto/config/client/storage`。
- 实体类名即规格表名：`Company/Position/Resume/Application/InterviewRound/Offer/OnboardingPlan`（表 `companies/positions/resumes/applications/interview_rounds/offers/onboarding_plans`）。
- 状态枚举类（`com.aiinterview.v2.career.entity` 包）：`ApplicationStatus`（`WISHLIST/APPLIED/INTERVIEWING/OFFER/ACCEPTED/REJECTED/CLOSED`，含 `canTransitionTo`）、`PositionStatus`、`ResumeStatus`、`RoundStatus`、`OfferStatus`；`roundType` 为可扩展字符串（`WRITTEN/TECH1/TECH2/CROSS/HR/FINAL` 为建议值，不设封闭枚举）。
- 配额 key 使用矩阵：上传/重解析简历 → `resumeParse`；`POST /offers/compare` → `offerCompare`；`POST /offers/{id}/accept` 触发入职计划 → `onboardingPlan`；JD 分析与轮次 briefing 规格未列 key，第一版**不扣减**（仅 requestId 幂等）。

### 6. 部署与路由（Task 15）

- api-gateway 新增路由 `career-service`：`Path=/api/v2/career/**` → `lb://career-service`。
- compose 新增服务名 `career-service`，端口 `8089`（8080-8088 已占用），对象存储指向 compose 内 `minio:9000`。
- admin-service 新增 `GET /api/v2/admin/career/stats`（管理员只读：申请状态分布等）。

---

### Task 1: common 模块新增 ApiPaths.CAREER/QUESTIONS 与 QuotaKeys 配额 key 常量

**Files:**
- Modify: `springcloud-v2/services/common/src/main/java/com/aiinterview/v2/common/api/ApiPaths.java`
- Create: `springcloud-v2/services/common/src/main/java/com/aiinterview/v2/common/quota/QuotaKeys.java`
- Create: `springcloud-v2/services/common/src/test/java/com/aiinterview/v2/common/api/ApiPathsTest.java`
- Create: `springcloud-v2/services/common/src/test/java/com/aiinterview/v2/common/quota/QuotaKeysTest.java`

**Interfaces:**
- Consumes: 现有 `ApiPaths.API_V2`。
- Produces（跨计划合同）:
  - `ApiPaths.CAREER = "/api/v2/career"`、`ApiPaths.QUESTIONS = "/api/v2/questions"`（career-service 所有 Controller 的 `@RequestMapping` 基址；计划③ question-service 基址）。
  - `QuotaKeys.RESUME_PARSE / OFFER_COMPARE / ONBOARDING_PLAN / ALL`（Task 4 user-service 校验、Task 8 CareerAiGateway、计划②④引用）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/common/src/test/java/com/aiinterview/v2/common/api/ApiPathsTest.java`：

```java
package com.aiinterview.v2.common.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApiPathsTest {

    @Test
    void career与questions前缀符合设计规格() {
        assertThat(ApiPaths.CAREER).isEqualTo("/api/v2/career");
        assertThat(ApiPaths.QUESTIONS).isEqualTo("/api/v2/questions");
        assertThat(ApiPaths.CAREER).startsWith(ApiPaths.API_V2);
    }

    @Test
    void 既有前缀不受影响() {
        assertThat(ApiPaths.KNOWLEDGE).isEqualTo("/api/v2/knowledge");
        assertThat(ApiPaths.INTERVIEWS).isEqualTo("/api/v2/interviews");
    }
}
```

创建 `springcloud-v2/services/common/src/test/java/com/aiinterview/v2/common/quota/QuotaKeysTest.java`：

```java
package com.aiinterview.v2.common.quota;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QuotaKeysTest {

    @Test
    void 三个配额key的值与规格一致() {
        assertThat(QuotaKeys.RESUME_PARSE).isEqualTo("resumeParse");
        assertThat(QuotaKeys.OFFER_COMPARE).isEqualTo("offerCompare");
        assertThat(QuotaKeys.ONBOARDING_PLAN).isEqualTo("onboardingPlan");
    }

    @Test
    void all集合恰好包含三个key() {
        assertThat(QuotaKeys.ALL).containsExactlyInAnyOrder(
                "resumeParse", "offerCompare", "onboardingPlan");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl common test`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 变量 CAREER`（ApiPathsTest）与 `找不到符号: 变量 RESUME_PARSE`（QuotaKeysTest）。

- [ ] **Step 3: 实现 ApiPaths 修改**

在 `ApiPaths.java` 的 `public static final String ADMIN = ...` 行之后追加两行（保持既有行不动）：

```java
    public static final String CAREER = API_V2 + "/career";
    public static final String QUESTIONS = API_V2 + "/questions";
```

- [ ] **Step 4: 实现 QuotaKeys**

创建 `springcloud-v2/services/common/src/main/java/com/aiinterview/v2/common/quota/QuotaKeys.java`：

```java
package com.aiinterview.v2.common.quota;

import java.util.Set;

/**
 * AI 动作配额项 key（跨服务合同）：career-service 等服务经 user-service 幂等扣减时携带。
 * 语义为"每次 AI 动作扣 1 次 credit"，key 仅用于流水记录与后台统计，不设独立余额池。
 * 计划③的 AI 生题 key（aiQuestionGen）由 question-service 计划追加。
 */
public final class QuotaKeys {

    /** 简历 AI 解析（上传触发 / 手动重试）。 */
    public static final String RESUME_PARSE = "resumeParse";
    /** 多 Offer 对比。 */
    public static final String OFFER_COMPARE = "offerCompare";
    /** Offer 接受后自动生成入职计划。 */
    public static final String ONBOARDING_PLAN = "onboardingPlan";

    /** 全部合法 key；服务端据此校验未知 key。 */
    public static final Set<String> ALL = Set.of(RESUME_PARSE, OFFER_COMPARE, ONBOARDING_PLAN);

    private QuotaKeys() {
    }
}
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl common test`（cwd: `springcloud-v2`）
Expected: `Tests run: 4, Failures: 0, Errors: 0`（含原有 common 测试）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/common; git commit -m "feat(common): 新增 career/questions API 前缀与 AI 配额 key 常量"
```

---

### Task 2: common-feign 新增 4 个内部 Feign 客户端

**Files:**
- Create: `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/KnowledgeExtractClient.java`
- Create: `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/UserAiQuotaClient.java`
- Create: `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/CareerInternalClient.java`
- Create: `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/AiCareerClient.java`
- Create: `springcloud-v2/services/common-feign/src/test/java/com/aiinterview/v2/common/feign/client/InternalClientsContractTest.java`

**Interfaces:**
- Consumes: common 模块 `ApiResponse`、`QuotaKeys`（注释引用）；common-feign 现有 `InternalFeignAutoConfiguration`（RequestInterceptor 自动携带 X-Internal-Token）。
- Produces（跨计划合同）:
  - `KnowledgeExtractClient.extract(ExtractCommand)` → Task 9 career 异步解析消费、Task 3 knowledge 实现。
  - `UserAiQuotaClient.aiDebit(userId, AiDebitCommand)` / `aiUsageStats()` → Task 8 CareerAiGateway 消费、Task 4 user-service 实现、Task 15 admin 消费。
  - `CareerInternalClient.position/resumeProfile/applicationStatus/stats` → 计划②智能体工具（get_position/get_resume_profile/get_application_status）与 Task 15 admin 消费、Task 14 career 实现。
  - `AiCareerClient.parseResume/analyzeJd/roundBriefing/compareOffers/onboardingPlan` → **计划②必须实现的 ai-service 内部契约**（`/internal/ai/career/*`，返回 `ApiResponse<JsonNode>`，data 为可空 JSON 对象）；Task 8/9/11/12 career 侧消费。
- 关键约定：career-service 主类将使用 `@EnableFeignClients(basePackages = {"com.aiinterview.v2.career", "com.aiinterview.v2.common.feign"})`（Task 6），计划②的 ai-service 主类同样需要追加 `com.aiinterview.v2.common.feign` 到 basePackages。

- [ ] **Step 1: 编写失败测试（契约存在性测试）**

创建 `springcloud-v2/services/common-feign/src/test/java/com/aiinterview/v2/common/feign/client/InternalClientsContractTest.java`：

```java
package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.quota.QuotaKeys;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.FeignClient;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 锁定内部客户端契约：服务名、路径前缀与方法名一旦变化，此测试立即失败，
 * 防止计划②③④⑤⑥依赖的跨服务合同被无意破坏。
 */
class InternalClientsContractTest {

    @Test
    void knowledgeExtractClient契约() {
        FeignClient annotation = KnowledgeExtractClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("knowledge-service");
        assertThat(annotation.path()).isEqualTo("/internal/knowledge");
        assertThat(methodNames(KnowledgeExtractClient.class)).containsExactly("extract");
    }

    @Test
    void userAiQuotaClient契约() {
        FeignClient annotation = UserAiQuotaClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("user-service");
        assertThat(annotation.path()).isEqualTo("/internal/users");
        assertThat(methodNames(UserAiQuotaClient.class)).containsExactly("aiDebit", "aiUsageStats");
    }

    @Test
    void careerInternalClient契约() {
        FeignClient annotation = CareerInternalClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("career-service");
        assertThat(annotation.path()).isEqualTo("/internal/career");
        assertThat(methodNames(CareerInternalClient.class))
                .containsExactly("position", "resumeProfile", "applicationStatus", "stats");
    }

    @Test
    void aiCareerClient契约() {
        FeignClient annotation = AiCareerClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("ai-service");
        assertThat(annotation.path()).isEqualTo("/internal/ai/career");
        assertThat(methodNames(AiCareerClient.class))
                .containsExactly("parseResume", "analyzeJd", "roundBriefing", "compareOffers", "onboardingPlan");
    }

    @Test
    void 配额key常量可被客户端注释引用() {
        assertThat(QuotaKeys.ALL).isNotEmpty();
    }

    private List<String> methodNames(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods()).map(Method::getName).toList();
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl common-feign test`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: KnowledgeExtractClient`（4 个客户端类均不存在）。

- [ ] **Step 3: 实现 KnowledgeExtractClient**

创建 `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/KnowledgeExtractClient.java`：

```java
package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * knowledge-service 文本抽取契约：career-service 异步解析简历时复用文档解析能力
 * （txt/md/pdf/docx → 纯文本），文件字节以 base64 传输避免 multipart 组装。
 */
@FeignClient(name = "knowledge-service", path = "/internal/knowledge")
public interface KnowledgeExtractClient {

    @PostMapping("/extract")
    ApiResponse<ExtractPayload> extract(@RequestBody ExtractCommand command);

    /** filename 用于识别扩展名；contentBase64 为文件字节流的 base64 编码。 */
    record ExtractCommand(String filename, String contentBase64) {
    }

    /** fileType 为小写扩展名；text 为抽取出的纯文本。 */
    record ExtractPayload(String fileType, String text) {
    }
}
```

- [ ] **Step 4: 实现 UserAiQuotaClient**

创建 `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/UserAiQuotaClient.java`：

```java
package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Map;

/**
 * user-service AI 动作配额契约：每次 AI 动作固定扣 1 次 credit（reportCredits 池），
 * quotaKey 见 common 模块 QuotaKeys；operationId 幂等，重复请求返回首次结果。
 */
@FeignClient(name = "user-service", path = "/internal/users")
public interface UserAiQuotaClient {

    @PostMapping("/{id}/quota/ai-debit")
    ApiResponse<AiQuotaPayload> aiDebit(@PathVariable("id") String userId,
                                        @RequestBody AiDebitCommand command);

    /** 按 quotaKey 聚合的 AI 动作调用量（后台统计用）。 */
    @GetMapping("/ai-usage-stats")
    ApiResponse<Map<String, Long>> aiUsageStats();

    /** operationId 幂等键；quotaKey 必须属于 QuotaKeys.ALL。 */
    record AiDebitCommand(String operationId, String quotaKey, String note) {
    }

    /** credits 为扣减后的剩余 credit 余额；quotaKey 回显本次扣减项。 */
    record AiQuotaPayload(int credits, String quotaKey) {
    }
}
```

- [ ] **Step 5: 实现 CareerInternalClient**

创建 `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/CareerInternalClient.java`：

```java
package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * career-service 对内只读契约：全局智能体工具（get_position / get_resume_profile /
 * get_application_status）与后台管道统计消费。userId 为必传查询参数——内部调用不经过
 * 网关身份链路，必须显式指定数据归属用户，越权或不存在一律 404。
 */
@FeignClient(name = "career-service", path = "/internal/career")
public interface CareerInternalClient {

    @GetMapping("/positions/{positionId}")
    ApiResponse<CareerPositionPayload> position(@PathVariable("positionId") String positionId,
                                                @RequestParam("userId") String userId);

    @GetMapping("/resumes/{resumeId}/profile")
    ApiResponse<CareerResumeProfilePayload> resumeProfile(@PathVariable("resumeId") String resumeId,
                                                          @RequestParam("userId") String userId);

    @GetMapping("/applications/{applicationId}/status")
    ApiResponse<CareerApplicationStatusPayload> applicationStatus(@PathVariable("applicationId") String applicationId,
                                                                  @RequestParam("userId") String userId);

    /** 管道只读统计（申请状态分布等），admin 后台消费，无需 userId。 */
    @GetMapping("/stats")
    ApiResponse<Map<String, Object>> stats();

    /** analysis 为 AI 解析 JSON（可空节点）。 */
    record CareerPositionPayload(String id, String userId, String companyId, String companyName,
                                 String title, String jdText, JsonNode analysis, String status) {
    }

    /** profile 为 AI 解析档案 JSON（可空节点，未解析完成时为 null）。 */
    record CareerResumeProfilePayload(String id, String userId, int version, String filename,
                                      String status, JsonNode profile) {
    }

    /** 申请进度聚合：申请 + 所属职位 + 轮次 + Offer，供智能体回答"申请进展到哪一步"。 */
    record CareerApplicationStatusPayload(String id, String status, String expectedSalary, Instant appliedAt,
                                          CareerPositionPayload position,
                                          List<CareerRoundPayload> rounds,
                                          List<CareerOfferPayload> offers) {
    }

    record CareerRoundPayload(String id, String roundType, String status, Instant scheduledAt,
                              String locationOrLink, JsonNode briefing) {
    }

    record CareerOfferPayload(String id, String status, String baseSalary, String bonus, String equity,
                              String location, Instant receivedAt, Instant deadlineAt) {
    }
}
```

- [ ] **Step 6: 实现 AiCareerClient（计划②实现契约）**

创建 `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/AiCareerClient.java`：

```java
package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/**
 * ai-service career 组 Agent 的内部契约（计划②实现 /internal/ai/career/* 五个端点）。
 * data 为各 Agent 产出的 JSON 对象（落库前由调用方序列化为字符串）；AI 不可用或降级时
 * data 返回 null 并由 error.code/message 说明（career 侧据此保持字段为空、不阻塞状态机）。
 */
@FeignClient(name = "ai-service", path = "/internal/ai/career")
public interface AiCareerClient {

    /** 简历解析：输出 profileJson（教育/经历/项目/技能/亮点/风险点）。 */
    @PostMapping("/resume-parse")
    ApiResponse<JsonNode> parseResume(@RequestBody ResumeParseCommand command);

    /** JD 分析：输出 analysisJson（职责/要求/技术栈/考察点/薪资线索 + 匹配度、差距清单）。 */
    @PostMapping("/jd-analysis")
    ApiResponse<JsonNode> analyzeJd(@RequestBody JdAnalysisCommand command);

    /** 轮次前情提要：输出 briefingJson（公司速览/高频问题预测/自我介绍要点/弱化点/反问建议）。 */
    @PostMapping("/round-briefing")
    ApiResponse<JsonNode> roundBriefing(@RequestBody BriefingCommand command);

    /** 多 Offer 对比：输出量化对比/维度评分/风险提示/建议倾向。 */
    @PostMapping("/offer-compare")
    ApiResponse<JsonNode> compareOffers(@RequestBody OfferCompareCommand command);

    /** 入职计划：输出 checklistJson（入职清单）+ goalsJson（30/60/90 天草案）。 */
    @PostMapping("/onboarding-plan")
    ApiResponse<JsonNode> onboardingPlan(@RequestBody OnboardingPlanCommand command);

    record ResumeParseCommand(String userId, String resumeId, String rawText) {
    }

    /** resumeProfile 为调用方传入的简历档案 JSON，可空（无简历时只解析 JD）。 */
    record JdAnalysisCommand(String userId, String positionId, String jdText, JsonNode resumeProfile) {
    }

    /** previousSummaries 为前几轮复盘摘要数组（可空）；companyInfo 为公司信息对象（可空）。 */
    record BriefingCommand(String userId, String roundId, JsonNode positionAnalysis,
                           JsonNode resumeProfile, List<JsonNode> previousSummaries, JsonNode companyInfo) {
    }

    /** preference 为用户偏好对象（可空，首版为简单表单输入）。 */
    record OfferCompareCommand(String userId, List<JsonNode> offers, JsonNode preference) {
    }

    record OnboardingPlanCommand(String userId, String offerId, JsonNode offer, JsonNode positionAnalysis) {
    }
}
```

- [ ] **Step 7: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl common-feign test`（cwd: `springcloud-v2`）
Expected: `Tests run: 5, Failures: 0, Errors: 0`。

- [ ] **Step 8: 提交**

```powershell
git add springcloud-v2/services/common-feign; git commit -m "feat(common-feign): 新增 career/knowledge/user/ai 四个内部 Feign 客户端契约"
```

---

### Task 3: knowledge-service 暴露文本抽取内部接口

**Files:**
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/service/KnowledgeService.java`
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/web/InternalKnowledgeController.java`
- Create: `springcloud-v2/services/knowledge-service/src/test/java/com/aiinterview/v2/knowledge/web/InternalExtractHttpTest.java`

**Interfaces:**
- Consumes: 现有 `DocumentParser.extract(filename, bytes)`、`DocumentParser.fileType(filename)`、`DocumentParser.supported(type)`、`InternalAuthFilter`（X-Internal-Token 保护 `/internal/**`）。
- Produces（跨计划合同）:
  - REST：`POST /internal/knowledge/extract`，body `{"filename":"resume.pdf","contentBase64":"<base64>"}`，data `{"fileType":"pdf","text":"..."}`。
  - 错误码：缺文件名 400 `EMPTY_FILENAME`、缺内容 400 `EMPTY_CONTENT`、非法 base64 400 `INVALID_BASE64`、类型不支持 400 `UNSUPPORTED_TYPE`、解析失败 400 `PARSE_FAILED`、解析出空文本 400 `EMPTY_CONTENT`。
  - 供 Task 2 的 `KnowledgeExtractClient`（career-service Task 9 消费）。

- [ ] **Step 1: 编写失败测试（HTTP 集成测试，真实 DocumentParser + 内部令牌）**

创建 `springcloud-v2/services/knowledge-service/src/test/java/com/aiinterview/v2/knowledge/web/InternalExtractHttpTest.java`：

```java
package com.aiinterview.v2.knowledge.web;

import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.aiinterview.v2.knowledge.service.DocumentParser;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = InternalExtractHttpTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalExtractHttpTest {

    private static final String TOKEN = "extract-test-token";

    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired DocumentParser parser;

    @Test
    void 抽取txt文件文本() throws Exception {
        String body = command("简历.txt", "姓名：张三\n技能：Java");
        HttpResponse<String> response = post(body, TOKEN);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"success\":true");
        assertThat(response.body()).contains("\"fileType\":\"txt\"");
        assertThat(response.body()).contains("技能：Java");
    }

    @Test
    void 缺少base64内容返回400() throws Exception {
        HttpResponse<String> response = post("{\"filename\":\"resume.pdf\",\"contentBase64\":\"\"}", TOKEN);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("EMPTY_CONTENT");
    }

    @Test
    void 不支持的类型返回400() throws Exception {
        HttpResponse<String> response = post(command("photo.jpg", "aGk="), TOKEN);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("UNSUPPORTED_TYPE");
    }

    @Test
    void 缺少内部令牌返回401() throws Exception {
        HttpResponse<String> response = post(command("简历.txt", "hello"), null);
        assertThat(response.statusCode()).isEqualTo(401);
    }

    private String command(String filename, String content) {
        return "{\"filename\":\"" + filename + "\",\"contentBase64\":\""
                + Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)) + "\"}";
    }

    private HttpResponse<String> post(String body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/knowledge/extract"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header("X-Internal-Token", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    @ComponentScan(basePackageClasses = {InternalKnowledgeController.class, DocumentParser.class})
    static class TestApp {
        @Bean InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl knowledge-service test -Dtest=InternalExtractHttpTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 方法 extractInternal`（KnowledgeService 尚无该方法）。

- [ ] **Step 3: KnowledgeService 增加 extractInternal**

在 `KnowledgeService.java` 的 `reindexOne(String documentId)` 方法之后追加（同文件需新增 imports：`java.util.Base64`）：

```java
    /**
     * 内部文本抽取（career-service 简历解析复用）：与上传解析同源，但不落库、不索引。
     */
    public ExtractView extractInternal(String filename, String contentBase64) {
        if (filename == null || filename.isBlank()) {
            throw BusinessException.badRequest("EMPTY_FILENAME", "文件名不能为空");
        }
        if (contentBase64 == null || contentBase64.isBlank()) {
            throw BusinessException.badRequest("EMPTY_CONTENT", "文件内容不能为空");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(contentBase64);
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_BASE64", "文件内容不是合法的 base64");
        }
        String type = DocumentParser.fileType(filename);
        if (!DocumentParser.supported(type)) {
            throw BusinessException.badRequest("UNSUPPORTED_TYPE", "仅支持 txt、md、pdf、docx 文件");
        }
        String text;
        try {
            text = parser.extract(filename, bytes);
        } catch (Exception e) {
            log.warn("内部文本抽取失败 filename={}: {}", filename, e.getMessage());
            throw BusinessException.badRequest("PARSE_FAILED", "文档解析失败，请确认文件格式完整");
        }
        if (text == null || text.isBlank()) {
            throw BusinessException.badRequest("EMPTY_CONTENT", "文档没有可解析的文本内容");
        }
        return new ExtractView(type, text);
    }

    public record ExtractView(String fileType, String text) {
    }
```

- [ ] **Step 4: InternalKnowledgeController 增加 extract 端点**

在 `InternalKnowledgeController.java` 的 `stats()` 方法之后追加：

```java
    /**
     * 文本抽取内部接口：career-service 简历解析复用（文件字节以 base64 传输）。
     */
    @PostMapping("/extract")
    public ApiResponse<KnowledgeService.ExtractView> extract(@RequestBody ExtractCommand command) {
        return ApiResponse.ok(knowledgeService.extractInternal(command.filename(), command.contentBase64()));
    }

    public record ExtractCommand(String filename, String contentBase64) {
    }
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl knowledge-service test`（cwd: `springcloud-v2`）
Expected: `InternalExtractHttpTest` 4 个用例全部通过，knowledge-service 既有测试不回归。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/knowledge-service; git commit -m "feat(knowledge): 新增内部文本抽取接口供简历解析复用"
```

---

### Task 4: user-service 注册 AI 配额项扣减与调用量统计

**Files:**
- Create: `springcloud-v2/services/user-service/src/main/java/com/aiinterview/v2/user/dto/AiDebitRequest.java`
- Create: `springcloud-v2/services/user-service/src/main/java/com/aiinterview/v2/user/dto/AiQuotaView.java`
- Modify: `springcloud-v2/services/user-service/src/main/java/com/aiinterview/v2/user/service/QuotaService.java`
- Modify: `springcloud-v2/services/user-service/src/main/java/com/aiinterview/v2/user/repository/UsageLogRepository.java`
- Modify: `springcloud-v2/services/user-service/src/main/java/com/aiinterview/v2/user/controller/InternalUserController.java`
- Create: `springcloud-v2/services/user-service/src/test/java/com/aiinterview/v2/user/service/QuotaServiceAiDebitTest.java`

**Interfaces:**
- Consumes: 现有 `QuotaService.lockOrCreate/applyDebit`、`QuotaOperation(operationId, userId, kind, minutes, credits, balanceMinutes, balanceCredits)`、`UsageLog(userId, kind, minutes, credits, balanceMinutes, balanceCredits, refId, note)`、common 模块 `QuotaKeys`（user-service 经 common-web 传递依赖 common）。
- Produces（跨计划合同）:
  - REST：`POST /internal/users/{id}/quota/ai-debit`（data `{"credits":<剩余>,"quotaKey":"resumeParse"}`）；`GET /internal/users/ai-usage-stats`（data `{"resumeParse":3,...}`）。
  - `QuotaService.aiDebit(String userId, AiDebitRequest request) -> AiQuotaView`、`QuotaService.aiUsageStats() -> Map<String, Long>`。
  - 流水约定：`UsageLog.kind="AI_DEBIT"`、`UsageLog.refId=<quotaKey>`（后台按此统计"AI 动作调用量"）；`QuotaOperation.kind="AI_DEBIT"`（不混入现有 DEBIT 统计）。
  - 供 Task 2 `UserAiQuotaClient`、Task 8 `CareerAiGateway`、计划③（AI 生题）与计划④消费。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/user-service/src/test/java/com/aiinterview/v2/user/service/QuotaServiceAiDebitTest.java`：

```java
package com.aiinterview.v2.user.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.aiinterview.v2.user.dto.AiDebitRequest;
import com.aiinterview.v2.user.dto.AiQuotaView;
import com.aiinterview.v2.user.entity.QuotaOperation;
import com.aiinterview.v2.user.entity.UsageLog;
import com.aiinterview.v2.user.entity.UserProfile;
import com.aiinterview.v2.user.repository.QuotaOperationRepository;
import com.aiinterview.v2.user.repository.UsageLogRepository;
import com.aiinterview.v2.user.repository.UserProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuotaServiceAiDebitTest {

    private static final String USER_ID = "user-1";

    private UserProfileRepository profiles;
    private QuotaOperationRepository operations;
    private UsageLogRepository usageLogs;
    private QuotaService quotaService;

    @BeforeEach
    void setUp() {
        profiles = mock(UserProfileRepository.class);
        operations = mock(QuotaOperationRepository.class);
        usageLogs = mock(UsageLogRepository.class);
        quotaService = new QuotaService(profiles, operations, usageLogs);
    }

    @Test
    void 正常扣减1次credit并记录流水() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.empty());

        AiQuotaView view = quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.RESUME_PARSE, "上传简历"));

        assertThat(view.credits()).isEqualTo(4);
        assertThat(view.quotaKey()).isEqualTo(QuotaKeys.RESUME_PARSE);
        ArgumentCaptor<QuotaOperation> opCaptor = ArgumentCaptor.forClass(QuotaOperation.class);
        verify(operations).save(opCaptor.capture());
        assertThat(opCaptor.getValue().getKind()).isEqualTo("AI_DEBIT");
        ArgumentCaptor<UsageLog> logCaptor = ArgumentCaptor.forClass(UsageLog.class);
        verify(usageLogs).save(logCaptor.capture());
        assertThat(logCaptor.getValue().getRefId()).isEqualTo(QuotaKeys.RESUME_PARSE);
    }

    @Test
    void 相同operationId幂等返回首次结果() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.of(new QuotaOperation("op-1", USER_ID,
                "AI_DEBIT", 0, 1, 30, 4)));

        AiQuotaView view = quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.OFFER_COMPARE, "对比"));

        assertThat(view.credits()).isEqualTo(4);
        verify(operations, never()).save(any());
        verify(usageLogs, never()).save(any());
    }

    @Test
    void credit不足返回402() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 0);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.ONBOARDING_PLAN, "生成计划")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(402);
                    assertThat(e.getCode()).isEqualTo("INSUFFICIENT_QUOTA");
                });
    }

    @Test
    void 未知quotaKey返回400() {
        assertThatThrownBy(() -> quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", "unknownKey", "备注")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("UNKNOWN_QUOTA_KEY");
                });
        verify(profiles, never()).findForUpdate(any());
    }

    @Test
    void 调用量统计按quotaKey聚合() {
        when(usageLogs.countGroupedByRefId("AI_DEBIT")).thenReturn(List.of(
                new Object[]{"resumeParse", 3L},
                new Object[]{"offerCompare", 1L}));

        Map<String, Long> stats = quotaService.aiUsageStats();

        assertThat(stats).containsEntry("resumeParse", 3L).containsEntry("offerCompare", 1L);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl user-service test -Dtest=QuotaServiceAiDebitTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 AiDebitRequest`。

- [ ] **Step 3: 实现 DTO**

创建 `springcloud-v2/services/user-service/src/main/java/com/aiinterview/v2/user/dto/AiDebitRequest.java`：

```java
package com.aiinterview.v2.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * AI 动作幂等扣减请求：quotaKey 必须属于 common 模块 QuotaKeys.ALL，每次固定扣 1 credit。
 */
public record AiDebitRequest(
        @NotBlank @Size(max = 96) String operationId,
        @NotBlank String quotaKey,
        @Size(max = 255) String note) {
}
```

创建 `springcloud-v2/services/user-service/src/main/java/com/aiinterview/v2/user/dto/AiQuotaView.java`：

```java
package com.aiinterview.v2.user.dto;

import com.aiinterview.v2.user.entity.QuotaOperation;

/**
 * AI 动作扣减结果：credits 为扣减后剩余 credit 余额。
 */
public record AiQuotaView(int credits, String quotaKey) {

    public static AiQuotaView of(QuotaOperation operation, String quotaKey) {
        return new AiQuotaView(operation.getBalanceCredits(), quotaKey);
    }
}
```

- [ ] **Step 4: UsageLogRepository 增加聚合查询**

在 `UsageLogRepository.java` 的 `sumDebitedCredits()` 之后追加：

```java
    /** 按 refId 聚合计数（AI 动作调用量：kind=AI_DEBIT，refId=quotaKey）。 */
    @Query("select l.refId, count(l) from UsageLog l where l.kind = :kind and l.refId is not null group by l.refId")
    List<Object[]> countGroupedByRefId(@Param("kind") String kind);
```

同文件 imports 需新增：`org.springframework.data.repository.query.Param`（`Query` 已有）。

- [ ] **Step 5: QuotaService 增加 aiDebit 与 aiUsageStats**

在 `QuotaService.java` 顶部常量区追加：

```java
    /** 每次 AI 动作固定扣减的 credit 数。 */
    public static final int AI_ACTION_CREDIT = 1;
```

imports 新增：`com.aiinterview.v2.common.quota.QuotaKeys`、`com.aiinterview.v2.user.dto.AiDebitRequest`、`com.aiinterview.v2.user.dto.AiQuotaView`、`java.util.LinkedHashMap`、`java.util.TreeMap`（TreeMap 用于 stats 输出排序，可省略则只留 LinkedHashMap）。

在 `refund(...)` 方法之后追加：

```java
    /**
     * AI 动作幂等扣减：固定扣 1 credit，流水 kind=AI_DEBIT、refId=quotaKey 供后台统计。
     */
    @Transactional
    public AiQuotaView aiDebit(String userId, AiDebitRequest request) {
        if (!QuotaKeys.ALL.contains(request.quotaKey())) {
            throw BusinessException.badRequest("UNKNOWN_QUOTA_KEY", "未知的配额项：" + request.quotaKey());
        }
        UserProfile profile = lockOrCreate(userId);
        Optional<QuotaOperation> previous = operations.findById(request.operationId());
        if (previous.isPresent()) {
            return AiQuotaView.of(previous.get(), request.quotaKey());
        }
        if (!profile.isActive()) {
            throw BusinessException.forbidden("账号已被停用");
        }
        if (profile.getReportCredits() < AI_ACTION_CREDIT) {
            throw BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足");
        }
        profile.applyDebit(0, AI_ACTION_CREDIT);
        QuotaOperation operation = new QuotaOperation(request.operationId(), userId, "AI_DEBIT",
                0, AI_ACTION_CREDIT, profile.getQuotaMinutes(), profile.getReportCredits());
        operations.save(operation);
        usageLogs.save(new UsageLog(userId, "AI_DEBIT", 0, AI_ACTION_CREDIT,
                profile.getQuotaMinutes(), profile.getReportCredits(), request.quotaKey(), request.note()));
        return AiQuotaView.of(operation, request.quotaKey());
    }

    /**
     * AI 动作调用量统计：按 quotaKey 聚合（后台管道统计消费）。
     */
    @Transactional(readOnly = true)
    public Map<String, Long> aiUsageStats() {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Object[] row : usageLogs.countGroupedByRefId("AI_DEBIT")) {
            result.put((String) row[0], ((Number) row[1]).longValue());
        }
        return result;
    }
```

- [ ] **Step 6: InternalUserController 暴露端点**

在 `InternalUserController.java` 的 `refund(...)` 方法之后追加：

```java
    /**
     * AI 动作幂等扣减：quotaKey 见 QuotaKeys，每次扣 1 credit。
     */
    @PostMapping("/{id}/quota/ai-debit")
    public ApiResponse<AiQuotaView> aiDebit(@PathVariable String id, @Valid @RequestBody AiDebitRequest request) {
        return ApiResponse.ok(quotaService.aiDebit(id, request));
    }

    /**
     * AI 动作调用量统计（按 quotaKey 聚合），后台管道统计消费。
     */
    @GetMapping("/ai-usage-stats")
    public ApiResponse<Map<String, Long>> aiUsageStats() {
        return ApiResponse.ok(quotaService.aiUsageStats());
    }
```

imports 新增：`com.aiinterview.v2.user.dto.AiDebitRequest`、`com.aiinterview.v2.user.dto.AiQuotaView`、`java.util.Map`（`Map` 已存在则跳过）。

- [ ] **Step 7: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl user-service test`（cwd: `springcloud-v2`）
Expected: `Tests run: 5, Failures: 0, Errors: 0`。

- [ ] **Step 8: 提交**

```powershell
git add springcloud-v2/services/user-service; git commit -m "feat(user): 新增 AI 动作配额项幂等扣减与调用量统计接口"
```

---

### Task 5: interview-service 面试可选关联申请与轮次

**Files:**
- Create: `springcloud-v2/services/interview-service/src/main/resources/db/migration/V2__interview_application_link.sql`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/entity/Interview.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/dto/InterviewView.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/ws/InterviewCommand.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/ws/InterviewWebSocketHandler.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/repository/InterviewRepository.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/service/InterviewService.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/web/InternalInterviewController.java`
- Create: `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/entity/InterviewLinkTest.java`
- Create: `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/web/InternalInterviewLinkHttpTest.java`

**Interfaces:**
- Consumes: 现有 `Interview.start(id, userId, title, scenarioId)`、`InterviewView.of(...)`、`InternalAuthFilter`。
- Produces（跨计划合同）:
  - `Interview` 实体新增可空列 `application_id`、`round_id`（varchar(36)，NULL=未关联，行为与旧版完全一致）；实体方法 `start(id, userId, title, scenarioId, applicationId, roundId)` 重载、`detachApplication()`、getter `getApplicationId()/getRoundId()`。
  - `InterviewView` JSON 新增可空字段 `applicationId`、`roundId`（新增字段向后兼容；计划⑤⑥前端读取）。
  - WebSocket `start` 命令新增可选 `application_id`、`round_id` 字段（camel/snake 双向由 Jackson 注解处理）。
  - REST（内部）：`GET /internal/interviews/by-application/{applicationId}`、`POST /internal/interviews/detach-application`（body `{"applicationId":"..."}`，data `{"detached":<n>}`）。
  - 供 Task 10（career 删除级联 detach）与计划②④（智能体 `create_mock_interview`、报告反查申请）消费。

- [ ] **Step 1: 编写失败测试（实体回归 + HTTP 契约）**

创建 `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/entity/InterviewLinkTest.java`：

```java
package com.aiinterview.v2.interview.entity;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class InterviewLinkTest {

    @Test
    void 不传关联字段时保持旧版行为() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        assertThat(interview.getApplicationId()).isNull();
        assertThat(interview.getRoundId()).isNull();
        assertThat(interview.getStatus()).isEqualTo("LIVE");
        assertThat(interview.getScenarioId()).isEqualTo("s-1");
    }

    @Test
    void start重载携带申请与轮次关联() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        assertThat(interview.getApplicationId()).isEqualTo("app-1");
        assertThat(interview.getRoundId()).isEqualTo("round-1");
    }

    @Test
    void 空白关联值归一化为null() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "  ", "");
        assertThat(interview.getApplicationId()).isNull();
        assertThat(interview.getRoundId()).isNull();
    }

    @Test
    void detach解除关联后字段为null() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        interview.finish("FINISHED", Instant.now(), 120, 1024);
        interview.detachApplication();
        assertThat(interview.getApplicationId()).isNull();
        assertThat(interview.getRoundId()).isNull();
        // 已结束状态与计费不受影响（向后兼容回归）
        assertThat(interview.getStatus()).isEqualTo("FINISHED");
        assertThat(interview.getMinutesBilled()).isEqualTo(2);
    }
}
```

创建 `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/web/InternalInterviewLinkHttpTest.java`：

```java
package com.aiinterview.v2.interview.web;

import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.aiinterview.v2.interview.dto.InterviewView;
import com.aiinterview.v2.interview.service.InterviewService;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = InternalInterviewLinkHttpTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalInterviewLinkHttpTest {

    private static final String TOKEN = "link-test-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean InterviewService interviewService;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void 按申请查询面试列表() throws Exception {
        InterviewView view = new InterviewView("i-1", "面试", "FINISHED", "s-1", null,
                null, 60, 0, 1, null, 0, false, "app-1", "round-1");
        when(interviewService.listByApplication("app-1")).thenReturn(List.of(view));

        HttpResponse<String> response = get("/internal/interviews/by-application/app-1");
        assertThat(response.statusCode()).isEqualTo(200);
        var json = mapper.readTree(response.body());
        assertThat(json.at("/data/0/applicationId").asText()).isEqualTo("app-1");
        assertThat(json.at("/data/0/roundId").asText()).isEqualTo("round-1");
    }

    @Test
    void 解除申请关联返回解除条数() throws Exception {
        when(interviewService.detachApplication("app-1")).thenReturn(3);

        HttpResponse<String> response = post("/internal/interviews/detach-application",
                "{\"applicationId\":\"app-1\"}");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(response.body()).at("/data/detached").asInt()).isEqualTo(3);
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .header("X-Internal-Token", TOKEN)
                .GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .header("X-Internal-Token", TOKEN)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    @ComponentScan(basePackageClasses = InternalInterviewController.class)
    static class TestApp {
        @Bean InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }
    }
}
```

> 注意：`InterviewView` 构造参数在 Step 3 中追加 `applicationId`、`roundId` 后，此测试才能编译——这正是"失败测试"的失败形态。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl interview-service test -Dtest="InterviewLinkTest,InternalInterviewLinkHttpTest"`（cwd: `springcloud-v2`）
Expected: 编译错误——`Interview.start` 无 6 参重载、`InterviewView` 构造参数不匹配、`InterviewService` 无 `listByApplication/detachApplication`。

- [ ] **Step 3: Flyway 迁移与实体/DTO/WS 改造**

创建 `springcloud-v2/services/interview-service/src/main/resources/db/migration/V2__interview_application_link.sql`：

```sql
-- 面试可选关联求职申请与轮次：NULL 表示未关联（旧数据与旧调用方行为完全不变）
alter table interviews add column application_id varchar(36);
alter table interviews add column round_id varchar(36);
create index idx_interviews_application on interviews (application_id);
```

修改 `Interview.java`：在 `minutesBilled` 字段声明之后、`createdAt` 之前插入两个字段：

```java
    /** 可选：关联的求职申请 id（career-service），NULL=未关联，行为与旧版一致 */
    @Column(name = "application_id", length = 36)
    private String applicationId;

    /** 可选：关联的求职轮次 id（career-service），与 applicationId 同时设置/解除 */
    @Column(name = "round_id", length = 36)
    private String roundId;
```

将现有 `start` 工厂替换为两个方法（原 4 参签名保留并委托，调用点无需改动）：

```java
    public static Interview start(String id, String userId, String title, String scenarioId) {
        return start(id, userId, title, scenarioId, null, null);
    }

    public static Interview start(String id, String userId, String title, String scenarioId,
                                  String applicationId, String roundId) {
        Interview interview = new Interview();
        Instant now = Instant.now();
        interview.id = id;
        interview.userId = userId;
        interview.title = title == null ? "" : title;
        interview.scenarioId = scenarioId == null ? "" : scenarioId;
        interview.applicationId = normalizeLink(applicationId);
        interview.roundId = normalizeLink(roundId);
        interview.status = "LIVE";
        interview.startedAt = now;
        interview.createdAt = now;
        return interview;
    }

    private static String normalizeLink(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
```

在 `finish` 方法之后追加：

```java
    /**
     * 申请被删除时由内部接口调用：仅解除关联，面试记录本身保留。
     */
    public void detachApplication() {
        this.applicationId = null;
        this.roundId = null;
    }
```

在 getter 区（`getMinutesBilled()` 之前）追加：

```java
    public String getApplicationId() {
        return applicationId;
    }

    public String getRoundId() {
        return roundId;
    }
```

修改 `InterviewView.java`：record 追加两个可空字段并更新 `of` 工厂（JSON 新增字段向后兼容）：

```java
public record InterviewView(String id, String title, String status, String scenarioId, Instant startedAt,
                            Instant endedAt, double durationSec, long audioBytes, int minutesBilled,
                            Instant createdAt, long utteranceCount, boolean hasReport,
                            String applicationId, String roundId) {

    public static InterviewView of(Interview interview, long utteranceCount, boolean hasReport) {
        return new InterviewView(interview.getId(), interview.getTitle(), interview.getStatus(),
                interview.getScenarioId(), interview.getStartedAt(), interview.getEndedAt(),
                interview.getDurationSec(), interview.getAudioBytes(), interview.getMinutesBilled(),
                interview.getCreatedAt(), utteranceCount, hasReport,
                interview.getApplicationId(), interview.getRoundId());
    }
}
```

修改 `InterviewCommand.java`：record 追加两个字段（`speaker` 之前）：

```java
        @JsonProperty("application_id") String applicationId,
        @JsonProperty("round_id") String roundId,
```

修改 `InterviewWebSocketHandler.java` 的 `start` 方法：将

```java
        Interview interview = Interview.start(interviewId, userId, title, scenarioId);
```

替换为：

```java
        Interview interview = Interview.start(interviewId, userId, title, scenarioId,
                command.applicationId(), command.roundId());
```

- [ ] **Step 4: Repository/Service/内部 Controller**

修改 `InterviewRepository.java`，追加（imports 新增 `org.springframework.data.jpa.repository.Modifying`）：

```java
    List<Interview> findByApplicationId(String applicationId);

    /** 申请删除时批量解除关联，返回解除条数。 */
    @Modifying
    @Query("update Interview i set i.applicationId = null, i.roundId = null where i.applicationId = :applicationId")
    int clearApplicationLink(@Param("applicationId") String applicationId);
```

imports 另需新增 `org.springframework.data.repository.query.Param`（`Query` 已有）。

修改 `InterviewService.java`：

1. 将 `list` 方法体中从 `List<String> ids = ...` 到 `return rows.stream()...` 的聚合逻辑抽为私有方法，`list` 与新方法共用：

```java
    @Transactional(readOnly = true)
    public List<InterviewView> list(String userId) {
        return toViews(interviews.findByUserIdOrderByStartedAtDesc(userId));
    }

    /**
     * 内部接口：按求职申请查询关联的全部面试（智能体工具 / 管道回溯）。
     */
    @Transactional(readOnly = true)
    public List<InterviewView> listByApplication(String applicationId) {
        return toViews(interviews.findByApplicationId(applicationId));
    }

    /**
     * 内部接口：申请删除时批量解除面试关联，返回解除条数。
     */
    @Transactional
    public int detachApplication(String applicationId) {
        return interviews.clearApplicationLink(applicationId);
    }

    private List<InterviewView> toViews(List<Interview> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> ids = rows.stream().map(Interview::getId).toList();
        Map<String, Long> counts = new HashMap<>();
        for (Object[] row : utterances.countGrouped(ids)) {
            counts.put((String) row[0], ((Number) row[1]).longValue());
        }
        Set<String> reported = reportGateway.exists(ids);
        return rows.stream()
                .map(row -> InterviewView.of(row, counts.getOrDefault(row.getId(), 0L), reported.contains(row.getId())))
                .toList();
    }
```

2. 修改 `InternalInterviewController.java`，在 `stats()` 之后追加：

```java
    @GetMapping("/interviews/by-application/{applicationId}")
    public ApiResponse<List<InterviewView>> byApplication(@PathVariable String applicationId) {
        return ApiResponse.ok(interviewService.listByApplication(applicationId));
    }

    /**
     * 申请删除时解除面试关联（面试记录保留，仅置空 applicationId/roundId）。
     */
    @PostMapping("/interviews/detach-application")
    public ApiResponse<Map<String, Object>> detachApplication(@Valid @RequestBody DetachCommand command) {
        int detached = interviewService.detachApplication(command.applicationId());
        return ApiResponse.ok(Map.of("detached", detached));
    }

    public record DetachCommand(@NotBlank String applicationId) {
    }
```

imports 新增：`com.aiinterview.v2.interview.dto.InterviewView`、`jakarta.validation.constraints.NotBlank`（`Valid`、`List`、`Map` 已有）。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl interview-service test`（cwd: `springcloud-v2`）
Expected: `InterviewLinkTest` 4 用例、`InternalInterviewLinkHttpTest` 2 用例、既有 `WavWriterTest` 全部通过。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/interview-service; git commit -m "feat(interview): 面试可选关联求职申请与轮次并提供内部查询/解除关联接口"
```

---

### Task 6: career-service 骨架与领域模型（7 实体 + 状态机枚举 + Repository + 聚合注册）

**Files:**
- Create: `springcloud-v2/services/career-service/pom.xml`
- Create: `springcloud-v2/services/career-service/src/main/resources/application.yml`
- Create: `springcloud-v2/services/career-service/src/main/resources/db/migration/V1__init_career.sql`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/CareerServiceApplication.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/ApplicationStatus.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/PositionStatus.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/ResumeStatus.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/RoundStatus.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/OfferStatus.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/Company.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/Position.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/Resume.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/Application.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/InterviewRound.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/Offer.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/entity/OnboardingPlan.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/repository/CompanyRepository.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/repository/PositionRepository.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/repository/ResumeRepository.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/repository/ApplicationRepository.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/repository/InterviewRoundRepository.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/repository/OfferRepository.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/repository/OnboardingPlanRepository.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/entity/StateMachineTest.java`
- Modify: `springcloud-v2/services/pom.xml`（modules 追加 career-service）

**Interfaces:**
- Consumes: 父 POM `v2-services`（Spring Boot 3.5.11 / Java 21 / loadbalancer / surefire）；common-web 自动装配（TraceId/InternalAuth/Identity 过滤器 + GlobalExceptionHandler）。
- Produces（跨计划合同）:
  - 服务名 `career-service`、端口 `8089`、schema `career`（Task 15 gateway/compose 引用）。
  - 5 个状态枚举（含 `ApplicationStatus.canTransitionTo(ApplicationStatus)` 流转规则）与 7 个实体（Task 7-13 的 Service/Controller、计划②④⑤⑥消费其 View）。
  - 7 个 Repository 及查询方法（Task 7-13 消费）。
  - 主类 `@EnableFeignClients(basePackages = {"com.aiinterview.v2.career", "com.aiinterview.v2.common.feign"})` —— common-feign 客户端在 career-service 生效的唯一注册点。
- 状态机规则（写死，前端与智能体依赖）：
  - `ApplicationStatus`：主链 `WISHLIST(0) → APPLIED(1) → INTERVIEWING(2) → OFFER(3) → ACCEPTED(4)` 允许向前跳级；`REJECTED/CLOSED` 可从任意非 terminal 状态进入；`ACCEPTED/REJECTED/CLOSED` 为 terminal 不可再流转；相同状态视为 no-op 由 Service 层处理（不算非法）。
  - `RoundStatus`：仅 `PLANNED→COMPLETED`、`PLANNED→CANCELLED`。
  - `OfferStatus`：仅 `RECEIVED→ACCEPTED/DECLINED/EXPIRED`。

- [ ] **Step 1: 创建 pom.xml 并注册聚合模块**

创建 `springcloud-v2/services/career-service/pom.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>com.aiinterview.v2</groupId>
    <artifactId>v2-services</artifactId>
    <version>2.0.0-SNAPSHOT</version>
  </parent>

  <artifactId>career-service</artifactId>
  <name>career-service</name>
  <description>求职管道中枢：公司/职位/简历/申请/轮次/Offer/入职计划与异步简历解析</description>

  <dependencies>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-validation</artifactId>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-actuator</artifactId>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-data-jpa</artifactId>
    </dependency>
    <dependency>
      <groupId>org.springframework.cloud</groupId>
      <artifactId>spring-cloud-starter-openfeign</artifactId>
    </dependency>
    <dependency>
      <groupId>com.alibaba.cloud</groupId>
      <artifactId>spring-cloud-starter-alibaba-nacos-discovery</artifactId>
    </dependency>
    <dependency>
      <groupId>org.flywaydb</groupId>
      <artifactId>flyway-core</artifactId>
    </dependency>
    <dependency>
      <groupId>org.flywaydb</groupId>
      <artifactId>flyway-database-postgresql</artifactId>
    </dependency>
    <dependency>
      <groupId>org.postgresql</groupId>
      <artifactId>postgresql</artifactId>
      <scope>runtime</scope>
    </dependency>
    <!-- 简历文件对象存储 -->
    <dependency>
      <groupId>io.minio</groupId>
      <artifactId>minio</artifactId>
      <version>8.5.12</version>
    </dependency>
    <dependency>
      <groupId>com.aiinterview.v2</groupId>
      <artifactId>common</artifactId>
    </dependency>
    <dependency>
      <groupId>com.aiinterview.v2</groupId>
      <artifactId>common-web</artifactId>
    </dependency>
    <dependency>
      <groupId>com.aiinterview.v2</groupId>
      <artifactId>common-feign</artifactId>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-test</artifactId>
      <scope>test</scope>
    </dependency>
    <dependency>
      <groupId>com.h2database</groupId>
      <artifactId>h2</artifactId>
      <scope>test</scope>
    </dependency>
  </dependencies>

  <build>
    <plugins>
      <plugin>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-maven-plugin</artifactId>
      </plugin>
    </plugins>
  </build>
</project>
```

修改 `springcloud-v2/services/pom.xml`：`<modules>` 中 `<module>admin-service</module>` 之后追加一行：

```xml
    <module>career-service</module>
```

- [ ] **Step 2: 编写失败测试（状态机）**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/entity/StateMachineTest.java`：

```java
package com.aiinterview.v2.career.entity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StateMachineTest {

    // ---------- ApplicationStatus：主链向前跳级 + REJECTED/CLOSED 任意可进 + terminal 封闭 ----------

    @Test
    void 申请主链允许向前跳级() {
        assertThat(ApplicationStatus.WISHLIST.canTransitionTo(ApplicationStatus.APPLIED)).isTrue();
        assertThat(ApplicationStatus.WISHLIST.canTransitionTo(ApplicationStatus.INTERVIEWING)).isTrue();
        assertThat(ApplicationStatus.APPLIED.canTransitionTo(ApplicationStatus.OFFER)).isTrue();
        assertThat(ApplicationStatus.INTERVIEWING.canTransitionTo(ApplicationStatus.ACCEPTED)).isTrue();
    }

    @Test
    void 申请拒绝与关闭可从任意非terminal状态进入() {
        for (ApplicationStatus current : ApplicationStatus.values()) {
            if (current.isTerminal()) {
                continue;
            }
            assertThat(current.canTransitionTo(ApplicationStatus.REJECTED)).as("REJECTED from " + current).isTrue();
            assertThat(current.canTransitionTo(ApplicationStatus.CLOSED)).as("CLOSED from " + current).isTrue();
        }
    }

    @Test
    void 申请terminal状态不可再流转() {
        for (ApplicationStatus target : ApplicationStatus.values()) {
            assertThat(ApplicationStatus.ACCEPTED.canTransitionTo(target))
                    .as("ACCEPTED -> " + target).isFalse();
            assertThat(ApplicationStatus.REJECTED.canTransitionTo(target))
                    .as("REJECTED -> " + target).isFalse();
            assertThat(ApplicationStatus.CLOSED.canTransitionTo(target))
                    .as("CLOSED -> " + target).isFalse();
        }
    }

    @Test
    void 申请不允许回退与原位流转() {
        assertThat(ApplicationStatus.APPLIED.canTransitionTo(ApplicationStatus.WISHLIST)).isFalse();
        assertThat(ApplicationStatus.WISHLIST.canTransitionTo(ApplicationStatus.WISHLIST)).isFalse();
        assertThat(ApplicationStatus.INTERVIEWING.canTransitionTo(ApplicationStatus.APPLIED)).isFalse();
    }

    // ---------- RoundStatus / OfferStatus ----------

    @Test
    void 轮次仅允许计划到完成或取消() {
        assertThat(RoundStatus.PLANNED.canTransitionTo(RoundStatus.COMPLETED)).isTrue();
        assertThat(RoundStatus.PLANNED.canTransitionTo(RoundStatus.CANCELLED)).isTrue();
        assertThat(RoundStatus.PLANNED.canTransitionTo(RoundStatus.PLANNED)).isFalse();
        assertThat(RoundStatus.COMPLETED.canTransitionTo(RoundStatus.CANCELLED)).isFalse();
        assertThat(RoundStatus.CANCELLED.canTransitionTo(RoundStatus.PLANNED)).isFalse();
    }

    @Test
    void offer仅允许已收到到接受拒绝或过期() {
        assertThat(OfferStatus.RECEIVED.canTransitionTo(OfferStatus.ACCEPTED)).isTrue();
        assertThat(OfferStatus.RECEIVED.canTransitionTo(OfferStatus.DECLINED)).isTrue();
        assertThat(OfferStatus.RECEIVED.canTransitionTo(OfferStatus.EXPIRED)).isTrue();
        assertThat(OfferStatus.RECEIVED.canTransitionTo(OfferStatus.RECEIVED)).isFalse();
        assertThat(OfferStatus.ACCEPTED.canTransitionTo(OfferStatus.DECLINED)).isFalse();
        assertThat(OfferStatus.DECLINED.canTransitionTo(OfferStatus.ACCEPTED)).isFalse();
    }
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest=StateMachineTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 ApplicationStatus`（聚合模块已注册，模块可解析）。

- [ ] **Step 4: 实现 application.yml 与主类**

创建 `springcloud-v2/services/career-service/src/main/resources/application.yml`：

```yaml
spring:
  application:
    name: career-service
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
        default_schema: career
        jdbc:
          time_zone: Asia/Shanghai
  flyway:
    enabled: true
    create-schemas: true
    schemas: career
    locations: classpath:db/migration
  servlet:
    multipart:
      max-file-size: 20MB
      max-request-size: 20MB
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
  port: ${SERVER_PORT:8089}
ai:
  security:
    jwt-secret: ${JWT_SECRET:dev-only-secret-change-me-please}
    jwt-ttl: ${JWT_TTL:12h}
    gateway-secret: ${GATEWAY_SECRET:dev-only-secret-change-me-please}
    internal-token: ${INTERNAL_TOKEN:dev-only-secret-change-me-please}
  storage:
    minio:
      endpoint: ${MINIO_ENDPOINT:http://localhost:9000}
      access-key: ${MINIO_ACCESS_KEY:minioadmin}
      secret-key: ${MINIO_SECRET_KEY:change-me-minio}
      bucket: ${MINIO_BUCKET:career}
  career:
    parse:
      max-file-size-bytes: ${CAREER_RESUME_MAX_BYTES:20971520}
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

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/CareerServiceApplication.java`：

```java
package com.aiinterview.v2.career;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 求职管道中枢。common-feign 的内部客户端位于 com.aiinterview.v2.common.feign 包，
 * 默认组件扫描覆盖不到，必须显式加入 basePackages。
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableFeignClients(basePackages = {"com.aiinterview.v2.career", "com.aiinterview.v2.common.feign"})
public class CareerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(CareerServiceApplication.class, args);
    }
}
```

- [ ] **Step 5: 实现 Flyway 迁移 V1__init_career.sql**

创建 `springcloud-v2/services/career-service/src/main/resources/db/migration/V1__init_career.sql`：

```sql
-- 求职管道领域模型（schema: career，由 flyway.create-schemas 自动创建）

create table companies (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    name varchar(255) not null,
    industry varchar(64) not null default '',
    size varchar(32) not null default '',
    website varchar(512) not null default '',
    notes text not null default '',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_companies_user_created on companies (user_id, created_at desc);

create table positions (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    company_id varchar(36),
    title varchar(255) not null,
    jd_text text not null default '',
    analysis_json text,
    source_url varchar(512),
    status varchar(16) not null default 'OPEN',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_positions_user_created on positions (user_id, created_at desc);
create index idx_positions_company on positions (company_id);

create table resumes (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    version integer not null default 1,
    filename varchar(255) not null,
    file_type varchar(16) not null,
    file_path varchar(512) not null default '',
    raw_text text,
    profile_json text,
    status varchar(16) not null default 'PROCESSING',
    error varchar(500) not null default '',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_resumes_user_version on resumes (user_id, version desc);

create table applications (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    company_id varchar(36) not null,
    position_id varchar(36) not null,
    resume_id varchar(36),
    status varchar(16) not null default 'WISHLIST',
    expected_salary varchar(64),
    notes text not null default '',
    applied_at timestamp with time zone,
    deleted boolean not null default false,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_applications_user_updated on applications (user_id, updated_at desc);
create index idx_applications_company on applications (company_id);
create index idx_applications_position on applications (position_id);
create index idx_applications_resume on applications (resume_id);
create index idx_applications_status on applications (status);

create table interview_rounds (
    id varchar(36) primary key,
    application_id varchar(36) not null,
    round_type varchar(32) not null default 'TECH1',
    scheduled_at timestamp with time zone,
    location_or_link varchar(512) not null default '',
    status varchar(16) not null default 'PLANNED',
    briefing_json text,
    notes text not null default '',
    deleted boolean not null default false,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_rounds_application_sched on interview_rounds (application_id, scheduled_at);

create table offers (
    id varchar(36) primary key,
    application_id varchar(36) not null,
    base_salary varchar(64) not null default '',
    bonus varchar(64) not null default '',
    equity varchar(255) not null default '',
    benefits text not null default '',
    location varchar(128) not null default '',
    received_at timestamp with time zone not null,
    deadline_at timestamp with time zone,
    status varchar(16) not null default 'RECEIVED',
    analysis_json text,
    deleted boolean not null default false,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
create index idx_offers_application on offers (application_id, received_at desc);

create table onboarding_plans (
    id varchar(36) primary key,
    application_id varchar(36) not null unique,
    checklist_json text not null default '[]',
    goals_json text not null default '{}',
    generated_at timestamp with time zone,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
```

- [ ] **Step 6: 实现 5 个状态枚举**

创建 `ApplicationStatus.java`：

```java
package com.aiinterview.v2.career.entity;

/**
 * 申请状态机：主链 WISHLIST→APPLIED→INTERVIEWING→OFFER→ACCEPTED 允许向前跳级；
 * REJECTED/CLOSED 可从任意非 terminal 状态进入；三个 terminal 状态不可再流转。
 */
public enum ApplicationStatus {

    WISHLIST, APPLIED, INTERVIEWING, OFFER, ACCEPTED, REJECTED, CLOSED;

    /** 主链推进顺序，REJECTED/CLOSED 不参与排序。 */
    private static final int CHAIN_STEPS = 4; // WISHLIST..ACCEPTED 共 5 个状态，索引 0-4

    public boolean isTerminal() {
        return this == ACCEPTED || this == REJECTED || this == CLOSED;
    }

    public boolean canTransitionTo(ApplicationStatus target) {
        if (target == null || target == this || isTerminal()) {
            return false;
        }
        if (target == REJECTED || target == CLOSED) {
            return true;
        }
        if (target == WISHLIST) {
            return false;
        }
        return ordinal() < target.ordinal() && target.ordinal() <= CHAIN_STEPS;
    }
}
```

创建 `PositionStatus.java`：

```java
package com.aiinterview.v2.career.entity;

/** 职位状态：OPEN 招聘中 / CLOSED 已关闭（不招了），允许双向切换。 */
public enum PositionStatus {

    OPEN, CLOSED;
}
```

创建 `ResumeStatus.java`：

```java
package com.aiinterview.v2.career.entity;

/**
 * 简历解析状态机（对齐 knowledge-service 文档状态机）：
 * PROCESSING → READY（文本+AI 档案完成；AI 失败也 READY，profile 为空可重试）
 * PROCESSING → FAILED（文本抽取失败；重新上传新版本恢复）。
 */
public enum ResumeStatus {

    PROCESSING, READY, FAILED;
}
```

创建 `RoundStatus.java`：

```java
package com.aiinterview.v2.career.entity;

/** 轮次状态机：仅 PLANNED→COMPLETED、PLANNED→CANCELLED。 */
public enum RoundStatus {

    PLANNED, COMPLETED, CANCELLED;

    public boolean canTransitionTo(RoundStatus target) {
        if (target == null || target == this || this != PLANNED) {
            return false;
        }
        return target == COMPLETED || target == CANCELLED;
    }
}
```

创建 `OfferStatus.java`：

```java
package com.aiinterview.v2.career.entity;

/** Offer 状态机：仅 RECEIVED→ACCEPTED/DECLINED/EXPIRED，terminal 不可再流转。 */
public enum OfferStatus {

    RECEIVED, ACCEPTED, DECLINED, EXPIRED;

    public boolean isTerminal() {
        return this != RECEIVED;
    }

    public boolean canTransitionTo(OfferStatus target) {
        if (target == null || target == this || isTerminal()) {
            return false;
        }
        return target == ACCEPTED || target == DECLINED || target == EXPIRED;
    }
}
```

- [ ] **Step 7: 实现 7 个实体**

创建 `Company.java`：

```java
package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 用户自维护公司字典，不做企业数据集成。 */
@Entity
@Table(name = "companies")
public class Company {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, length = 64)
    private String industry = "";

    @Column(nullable = false, length = 32)
    private String size = "";

    @Column(nullable = false, length = 512)
    private String website = "";

    @Column(nullable = false, columnDefinition = "text")
    private String notes = "";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Company() {
    }

    public static Company create(String id, String userId, String name, String industry,
                                 String size, String website, String notes) {
        Company company = new Company();
        Instant now = Instant.now();
        company.id = id;
        company.userId = userId;
        company.name = name;
        company.industry = orEmpty(industry);
        company.size = orEmpty(size);
        company.website = orEmpty(website);
        company.notes = orEmpty(notes);
        company.createdAt = now;
        company.updatedAt = now;
        return company;
    }

    public void update(String name, String industry, String size, String website, String notes) {
        if (name != null && !name.isBlank()) {
            this.name = name.trim();
        }
        if (industry != null) {
            this.industry = industry;
        }
        if (size != null) {
            this.size = size;
        }
        if (website != null) {
            this.website = website;
        }
        if (notes != null) {
            this.notes = notes;
        }
        this.updatedAt = Instant.now();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getName() {
        return name;
    }

    public String getIndustry() {
        return industry;
    }

    public String getSize() {
        return size;
    }

    public String getWebsite() {
        return website;
    }

    public String getNotes() {
        return notes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
```

创建 `Position.java`：

```java
package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 职位：可独立存在（companyId 可空），analysisJson 为 AI 解析产出（可空可人工覆盖）。 */
@Entity
@Table(name = "positions")
public class Position {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "company_id", length = 36)
    private String companyId;

    @Column(nullable = false)
    private String title;

    @Column(name = "jd_text", nullable = false, columnDefinition = "text")
    private String jdText = "";

    @Column(name = "analysis_json", columnDefinition = "text")
    private String analysisJson;

    @Column(name = "source_url", length = 512)
    private String sourceUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PositionStatus status = PositionStatus.OPEN;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Position() {
    }

    public static Position create(String id, String userId, String companyId, String title,
                                  String jdText, String sourceUrl) {
        Position position = new Position();
        Instant now = Instant.now();
        position.id = id;
        position.userId = userId;
        position.companyId = companyId == null || companyId.isBlank() ? null : companyId;
        position.title = title;
        position.jdText = jdText == null ? "" : jdText;
        position.sourceUrl = sourceUrl == null || sourceUrl.isBlank() ? null : sourceUrl;
        position.createdAt = now;
        position.updatedAt = now;
        return position;
    }

    public void update(String title, String jdText, String sourceUrl, String companyId) {
        if (title != null && !title.isBlank()) {
            this.title = title.trim();
        }
        if (jdText != null) {
            this.jdText = jdText;
            // JD 变更视为内容失效，旧 AI 解析不再可靠，置空等待重新分析
            this.analysisJson = null;
        }
        if (sourceUrl != null) {
            this.sourceUrl = sourceUrl == null || sourceUrl.isBlank() ? null : sourceUrl;
        }
        if (companyId != null) {
            this.companyId = companyId.isBlank() ? null : companyId;
        }
        this.updatedAt = Instant.now();
    }

    /** AI 解析结果落库（JSON 字符串），用户可覆盖修改、修改后不触发重解析。 */
    public void attachAnalysis(String analysisJson) {
        this.analysisJson = analysisJson;
        this.updatedAt = Instant.now();
    }

    public void changeStatus(PositionStatus status) {
        this.status = status;
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getCompanyId() {
        return companyId;
    }

    public String getTitle() {
        return title;
    }

    public String getJdText() {
        return jdText;
    }

    public String getAnalysisJson() {
        return analysisJson;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public PositionStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
```

创建 `Resume.java`：

```java
package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 简历多版本：上传后异步解析，状态机 PROCESSING/READY/FAILED（对齐 knowledge-service）。 */
@Entity
@Table(name = "resumes")
public class Resume {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false)
    private int version;

    @Column(nullable = false)
    private String filename;

    @Column(name = "file_type", nullable = false, length = 16)
    private String fileType;

    @Column(name = "file_path", nullable = false, length = 512)
    private String filePath = "";

    @Column(name = "raw_text", columnDefinition = "text")
    private String rawText;

    @Column(name = "profile_json", columnDefinition = "text")
    private String profileJson;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ResumeStatus status = ResumeStatus.PROCESSING;

    @Column(nullable = false, length = 500)
    private String error = "";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Resume() {
    }

    public static Resume processing(String id, String userId, int version, String filename, String fileType) {
        Resume resume = new Resume();
        Instant now = Instant.now();
        resume.id = id;
        resume.userId = userId;
        resume.version = version;
        resume.filename = filename;
        resume.fileType = fileType;
        resume.createdAt = now;
        resume.updatedAt = now;
        return resume;
    }

    public void attachFilePath(String filePath) {
        this.filePath = filePath;
        this.updatedAt = Instant.now();
    }

    public void attachRawText(String rawText) {
        this.rawText = rawText;
        this.updatedAt = Instant.now();
    }

    /** AI 档案落库并置 READY（AI 失败走 failedAiProfile，不进 FAILED）。 */
    public void attachProfile(String profileJson) {
        this.profileJson = profileJson;
        this.status = ResumeStatus.READY;
        this.error = "";
        this.updatedAt = Instant.now();
    }

    /** AI 档案生成失败：文本已就绪故仍 READY，页面展示"未生成可重试"。 */
    public void failedAiProfile(String message) {
        this.status = ResumeStatus.READY;
        this.error = truncate(message);
        this.updatedAt = Instant.now();
    }

    public void failed(String message) {
        this.status = ResumeStatus.FAILED;
        this.error = truncate(message);
        this.updatedAt = Instant.now();
    }

    private static String truncate(String message) {
        String value = message == null ? "" : message;
        return value.length() <= 500 ? value : value.substring(0, 500);
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public int getVersion() {
        return version;
    }

    public String getFilename() {
        return filename;
    }

    public String getFileType() {
        return fileType;
    }

    public String getFilePath() {
        return filePath;
    }

    public String getRawText() {
        return rawText;
    }

    public String getProfileJson() {
        return profileJson;
    }

    public ResumeStatus getStatus() {
        return status;
    }

    public String getError() {
        return error;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
```

创建 `Application.java`：

```java
package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 管道核心：申请（公司+职位+简历）。删除为软删，级联软删轮次/Offer 并解除面试关联。 */
@Entity
@Table(name = "applications")
public class Application {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "company_id", nullable = false, length = 36)
    private String companyId;

    @Column(name = "position_id", nullable = false, length = 36)
    private String positionId;

    @Column(name = "resume_id", length = 36)
    private String resumeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ApplicationStatus status = ApplicationStatus.WISHLIST;

    @Column(name = "expected_salary", length = 64)
    private String expectedSalary;

    @Column(nullable = false, columnDefinition = "text")
    private String notes = "";

    @Column(name = "applied_at")
    private Instant appliedAt;

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Application() {
    }

    public static Application create(String id, String userId, String companyId, String positionId,
                                     String resumeId, String expectedSalary, String notes) {
        Application application = new Application();
        Instant now = Instant.now();
        application.id = id;
        application.userId = userId;
        application.companyId = companyId;
        application.positionId = positionId;
        application.resumeId = resumeId == null || resumeId.isBlank() ? null : resumeId;
        application.expectedSalary = expectedSalary == null || expectedSalary.isBlank() ? null : expectedSalary;
        application.notes = notes == null ? "" : notes;
        application.createdAt = now;
        application.updatedAt = now;
        return application;
    }

    public void changeStatus(ApplicationStatus target) {
        this.status = target;
        if (target == ApplicationStatus.APPLIED && this.appliedAt == null) {
            this.appliedAt = Instant.now();
        }
        this.updatedAt = Instant.now();
    }

    public void update(String resumeId, String expectedSalary, String notes) {
        if (resumeId != null) {
            this.resumeId = resumeId.isBlank() ? null : resumeId;
        }
        if (expectedSalary != null) {
            this.expectedSalary = expectedSalary.isBlank() ? null : expectedSalary;
        }
        if (notes != null) {
            this.notes = notes;
        }
        this.updatedAt = Instant.now();
    }

    public void softDelete() {
        this.deleted = true;
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getCompanyId() {
        return companyId;
    }

    public String getPositionId() {
        return positionId;
    }

    public String getResumeId() {
        return resumeId;
    }

    public ApplicationStatus getStatus() {
        return status;
    }

    public String getExpectedSalary() {
        return expectedSalary;
    }

    public String getNotes() {
        return notes;
    }

    public Instant getAppliedAt() {
        return appliedAt;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
```

创建 `InterviewRound.java`：

```java
package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 面试轮次：日程提醒 + 完成后可关联真实面试记录；roundType 可扩展（WRITTEN/TECH1/TECH2/CROSS/HR/FINAL…）。 */
@Entity
@Table(name = "interview_rounds")
public class InterviewRound {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "application_id", nullable = false, length = 36)
    private String applicationId;

    @Column(name = "round_type", nullable = false, length = 32)
    private String roundType = "TECH1";

    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    @Column(name = "location_or_link", nullable = false, length = 512)
    private String locationOrLink = "";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private RoundStatus status = RoundStatus.PLANNED;

    @Column(name = "briefing_json", columnDefinition = "text")
    private String briefingJson;

    @Column(nullable = false, columnDefinition = "text")
    private String notes = "";

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected InterviewRound() {
    }

    public static InterviewRound create(String id, String applicationId, String roundType,
                                        Instant scheduledAt, String locationOrLink, String notes) {
        InterviewRound round = new InterviewRound();
        Instant now = Instant.now();
        round.id = id;
        round.applicationId = applicationId;
        round.roundType = roundType == null || roundType.isBlank() ? "TECH1" : roundType.trim();
        round.scheduledAt = scheduledAt;
        round.locationOrLink = locationOrLink == null ? "" : locationOrLink;
        round.notes = notes == null ? "" : notes;
        round.createdAt = now;
        round.updatedAt = now;
        return round;
    }

    public void changeStatus(RoundStatus target) {
        this.status = target;
        this.updatedAt = Instant.now();
    }

    public void update(String roundType, Instant scheduledAt, String locationOrLink, String notes) {
        if (roundType != null && !roundType.isBlank()) {
            this.roundType = roundType.trim();
        }
        if (scheduledAt != null) {
            this.scheduledAt = scheduledAt;
        }
        if (locationOrLink != null) {
            this.locationOrLink = locationOrLink;
        }
        if (notes != null) {
            this.notes = notes;
        }
        this.updatedAt = Instant.now();
    }

    public void attachBriefing(String briefingJson) {
        this.briefingJson = briefingJson;
        this.updatedAt = Instant.now();
    }

    public void softDelete() {
        this.deleted = true;
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getApplicationId() {
        return applicationId;
    }

    public String getRoundType() {
        return roundType;
    }

    public Instant getScheduledAt() {
        return scheduledAt;
    }

    public String getLocationOrLink() {
        return locationOrLink;
    }

    public RoundStatus getStatus() {
        return status;
    }

    public String getBriefingJson() {
        return briefingJson;
    }

    public String getNotes() {
        return notes;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
```

创建 `Offer.java`：

```java
package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Offer：挂在某申请下；金额字段首版用字符串承载（用户自由输入，不做币种建模）。 */
@Entity
@Table(name = "offers")
public class Offer {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "application_id", nullable = false, length = 36)
    private String applicationId;

    @Column(name = "base_salary", nullable = false, length = 64)
    private String baseSalary = "";

    @Column(nullable = false, length = 64)
    private String bonus = "";

    @Column(nullable = false, length = 255)
    private String equity = "";

    @Column(nullable = false, columnDefinition = "text")
    private String benefits = "";

    @Column(nullable = false, length = 128)
    private String location = "";

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "deadline_at")
    private Instant deadlineAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OfferStatus status = OfferStatus.RECEIVED;

    @Column(name = "analysis_json", columnDefinition = "text")
    private String analysisJson;

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Offer() {
    }

    public static Offer create(String id, String applicationId, String baseSalary, String bonus,
                               String equity, String benefits, String location,
                               Instant receivedAt, Instant deadlineAt) {
        Offer offer = new Offer();
        Instant now = Instant.now();
        offer.id = id;
        offer.applicationId = applicationId;
        offer.baseSalary = baseSalary == null ? "" : baseSalary;
        offer.bonus = bonus == null ? "" : bonus;
        offer.equity = equity == null ? "" : equity;
        offer.benefits = benefits == null ? "" : benefits;
        offer.location = location == null ? "" : location;
        offer.receivedAt = receivedAt == null ? now : receivedAt;
        offer.deadlineAt = deadlineAt;
        offer.createdAt = now;
        offer.updatedAt = now;
        return offer;
    }

    public void update(String baseSalary, String bonus, String equity, String benefits,
                       String location, Instant deadlineAt) {
        if (baseSalary != null) {
            this.baseSalary = baseSalary;
        }
        if (bonus != null) {
            this.bonus = bonus;
        }
        if (equity != null) {
            this.equity = equity;
        }
        if (benefits != null) {
            this.benefits = benefits;
        }
        if (location != null) {
            this.location = location;
        }
        if (deadlineAt != null) {
            this.deadlineAt = deadlineAt;
        }
        this.updatedAt = Instant.now();
    }

    public void changeStatus(OfferStatus target) {
        this.status = target;
        this.updatedAt = Instant.now();
    }

    public void softDelete() {
        this.deleted = true;
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getApplicationId() {
        return applicationId;
    }

    public String getBaseSalary() {
        return baseSalary;
    }

    public String getBonus() {
        return bonus;
    }

    public String getEquity() {
        return equity;
    }

    public String getBenefits() {
        return benefits;
    }

    public String getLocation() {
        return location;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public Instant getDeadlineAt() {
        return deadlineAt;
    }

    public OfferStatus getStatus() {
        return status;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
```

创建 `OnboardingPlan.java`：

```java
package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 入职计划：与申请一对一；checklistJson/goalsJson(30/60/90 天) 为 AI 产出，用户可编辑覆盖。 */
@Entity
@Table(name = "onboarding_plans")
public class OnboardingPlan {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "application_id", nullable = false, unique = true, length = 36)
    private String applicationId;

    @Column(name = "checklist_json", nullable = false, columnDefinition = "text")
    private String checklistJson = "[]";

    @Column(name = "goals_json", nullable = false, columnDefinition = "text")
    private String goalsJson = "{}";

    @Column(name = "generated_at")
    private Instant generatedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OnboardingPlan() {
    }

    public static OnboardingPlan create(String id, String applicationId, String checklistJson, String goalsJson) {
        OnboardingPlan plan = new OnboardingPlan();
        Instant now = Instant.now();
        plan.id = id;
        plan.applicationId = applicationId;
        plan.checklistJson = checklistJson == null ? "[]" : checklistJson;
        plan.goalsJson = goalsJson == null ? "{}" : goalsJson;
        plan.generatedAt = now;
        plan.createdAt = now;
        plan.updatedAt = now;
        return plan;
    }

    public void regenerate(String checklistJson, String goalsJson) {
        if (checklistJson != null) {
            this.checklistJson = checklistJson;
        }
        if (goalsJson != null) {
            this.goalsJson = goalsJson;
        }
        this.generatedAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    /** 用户人工编辑覆盖，不更新 generatedAt（区别于 AI 再生成）。 */
    public void manualEdit(String checklistJson, String goalsJson) {
        if (checklistJson != null) {
            this.checklistJson = checklistJson;
        }
        if (goalsJson != null) {
            this.goalsJson = goalsJson;
        }
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getApplicationId() {
        return applicationId;
    }

    public String getChecklistJson() {
        return checklistJson;
    }

    public String getGoalsJson() {
        return goalsJson;
    }

    public Instant getGeneratedAt() {
        return generatedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
```

- [ ] **Step 8: 实现 7 个 Repository**

创建 `CompanyRepository.java`：

```java
package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Company;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CompanyRepository extends JpaRepository<Company, String> {

    List<Company> findByUserIdOrderByCreatedAtDesc(String userId);

    Optional<Company> findByIdAndUserId(String id, String userId);
}
```

创建 `PositionRepository.java`：

```java
package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Position;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PositionRepository extends JpaRepository<Position, String> {

    List<Position> findByUserIdOrderByCreatedAtDesc(String userId);

    Optional<Position> findByIdAndUserId(String id, String userId);
}
```

创建 `ResumeRepository.java`：

```java
package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Resume;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ResumeRepository extends JpaRepository<Resume, String> {

    List<Resume> findByUserIdOrderByVersionDesc(String userId);

    Optional<Resume> findByIdAndUserId(String id, String userId);

    Optional<Resume> findTopByUserIdOrderByVersionDesc(String userId);
}
```

创建 `ApplicationRepository.java`：

```java
package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Application;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApplicationRepository extends JpaRepository<Application, String> {

    List<Application> findByUserIdAndDeletedFalseOrderByUpdatedAtDesc(String userId);

    Optional<Application> findByIdAndUserIdAndDeletedFalse(String id, String userId);

    /** 删除公司/职位/简历前的引用校验。 */
    boolean existsByCompanyIdAndDeletedFalse(String companyId);

    boolean existsByPositionIdAndDeletedFalse(String positionId);

    boolean existsByResumeIdAndDeletedFalse(String resumeId);

    /** 内部统计：全库未删除申请数。 */
    long countByDeletedFalse();
}
```

创建 `InterviewRoundRepository.java`：

```java
package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.InterviewRound;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface InterviewRoundRepository extends JpaRepository<InterviewRound, String> {

    List<InterviewRound> findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc(String applicationId);

    Optional<InterviewRound> findByIdAndApplicationIdAndDeletedFalse(String id, String applicationId);

    List<InterviewRound> findByApplicationIdAndDeletedFalse(String applicationId);
}
```

创建 `OfferRepository.java`：

```java
package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Offer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface OfferRepository extends JpaRepository<Offer, String> {

    List<Offer> findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc(String applicationId);

    Optional<Offer> findByIdAndApplicationIdAndDeletedFalse(String id, String applicationId);

    List<Offer> findByApplicationIdAndDeletedFalse(String applicationId);

    long countByDeletedFalse();
}
```

创建 `OnboardingPlanRepository.java`：

```java
package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.OnboardingPlan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OnboardingPlanRepository extends JpaRepository<OnboardingPlan, String> {

    Optional<OnboardingPlan> findByApplicationId(String applicationId);

    boolean existsByApplicationId(String applicationId);
}
```

- [ ] **Step 9: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl career-service test`（cwd: `springcloud-v2`）
Expected: `StateMachineTest` 6 用例全部通过（`Tests run: 6, Failures: 0, Errors: 0`）。

- [ ] **Step 10: 提交**

```powershell
git add springcloud-v2/services/career-service springcloud-v2/services/pom.xml; git commit -m "feat(career): 新增 career-service 骨架与求职管道 7 实体/状态机/仓储"
```

---

### Task 7: career-service Company 与 Position CRUD（含删除引用校验）

**Files:**
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/CompanyDtos.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/PositionDtos.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/CompanyService.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/PositionService.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/CompanyController.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/PositionController.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/CompanyServiceTest.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/PositionServiceTest.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/web/PositionControllerTest.java`

**Interfaces:**
- Consumes: Task 6 实体/Repository、`UserContext.requireUserId()`、`BusinessException.notFound/conflict`、`ApiResponse.ok`、`ApiPaths.CAREER`。
- Produces（跨计划合同）:
  - REST：`GET/POST /api/v2/career/companies`、`DELETE /api/v2/career/companies/{id}`；`GET/POST /api/v2/career/positions`、`GET/PATCH/DELETE /api/v2/career/positions/{id}`。
  - DTO（JSON 字段）：`CompanyView{id,name,industry,size,website,notes,createdAt}`、`PositionView{id,companyId,title,jdText,analysis(JSON对象或null),sourceUrl,status,createdAt}`、`CompanyCommand{name,industry?,size?,website?,notes?}`、`PositionCommand{companyId?,title,jdText?,sourceUrl?}`、`PositionUpdateCommand{title?,jdText?,sourceUrl?,companyId?,status?}`。
  - `PositionService.attachAnalysis(String positionId, String userId, JsonNode analysis)` —— Task 12/11 的 AI 端点与 Task 14 内部接口复用；`CompanyService.delete` 有关联申请时 409 `COMPANY_IN_USE`；`PositionService.delete` 有关联申请时 409 `POSITION_IN_USE`。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/CompanyServiceTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.CompanyCommand;
import com.aiinterview.v2.career.dto.CompanyView;
import com.aiinterview.v2.career.entity.Company;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.common.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CompanyServiceTest {

    private static final String USER_ID = "u-1";

    private CompanyRepository companies;
    private ApplicationRepository applications;
    private CompanyService companyService;

    @BeforeEach
    void setUp() {
        companies = mock(CompanyRepository.class);
        applications = mock(ApplicationRepository.class);
        companyService = new CompanyService(companies, applications);
    }

    @Test
    void 创建公司返回视图() {
        when(companies.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CompanyView view = companyService.create(USER_ID,
                new CompanyCommand("字节跳动", "互联网", "10000人以上", "https://bytedance.com", "心仪公司"));

        assertThat(view.name()).isEqualTo("字节跳动");
        assertThat(view.industry()).isEqualTo("互联网");
    }

    @Test
    void 空名创建返回400() {
        assertThatThrownBy(() -> companyService.create(USER_ID,
                new CompanyCommand("  ", null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("EMPTY_NAME");
                });
    }

    @Test
    void 他人或不存在公司返回404() {
        when(companies.findByIdAndUserId("c-1", USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companyService.delete(USER_ID, "c-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("COMPANY_NOT_FOUND");
                });
    }

    @Test
    void 有关联申请时删除返回409() {
        Company company = Company.create("c-1", USER_ID, "字节跳动", null, null, null, null);
        when(companies.findByIdAndUserId("c-1", USER_ID)).thenReturn(Optional.of(company));
        when(applications.existsByCompanyIdAndDeletedFalse("c-1")).thenReturn(true);

        assertThatThrownBy(() -> companyService.delete(USER_ID, "c-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("COMPANY_IN_USE");
                });
        verify(companies).findByIdAndUserId("c-1", USER_ID);
    }

    @Test
    void 无关联申请时删除成功() {
        Company company = Company.create("c-1", USER_ID, "字节跳动", null, null, null, null);
        when(companies.findByIdAndUserId("c-1", USER_ID)).thenReturn(Optional.of(company));
        when(applications.existsByCompanyIdAndDeletedFalse("c-1")).thenReturn(false);
        when(companies.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of());

        companyService.delete(USER_ID, "c-1");

        verify(companies).delete(company);
    }
}
```

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/PositionServiceTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.PositionCommand;
import com.aiinterview.v2.career.dto.PositionUpdateCommand;
import com.aiinterview.v2.career.dto.PositionView;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PositionServiceTest {

    private static final String USER_ID = "u-1";

    private PositionRepository positions;
    private CompanyRepository companies;
    private ApplicationRepository applications;
    private PositionService positionService;

    @BeforeEach
    void setUp() {
        positions = mock(PositionRepository.class);
        companies = mock(CompanyRepository.class);
        applications = mock(ApplicationRepository.class);
        positionService = new PositionService(positions, companies, applications, new ObjectMapper());
    }

    @Test
    void 创建职位_可独立存在() {
        when(companies.findByIdAndUserId(null, USER_ID)).thenReturn(Optional.empty());
        when(positions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PositionView view = positionService.create(USER_ID,
                new PositionCommand(null, "Java 后端", "负责交易系统", "https://example.com/jd"));

        assertThat(view.title()).isEqualTo("Java 后端");
        assertThat(view.companyId()).isNull();
        assertThat(view.analysis()).isNull();
        assertThat(view.status()).isEqualTo("OPEN");
    }

    @Test
    void 挂靠不存在的公司返回404() {
        when(companies.findByIdAndUserId("c-404", USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> positionService.create(USER_ID,
                new PositionCommand("c-404", "Java 后端", null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("COMPANY_NOT_FOUND");
                });
    }

    @Test
    void attachAnalysis落库AI解析() {
        Position position = Position.create("p-1", USER_ID, null, "Java 后端", "JD 文本", null);
        when(positions.findByIdAndUserId("p-1", USER_ID)).thenReturn(Optional.of(position));
        when(positions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        positionService.attachAnalysis("p-1", USER_ID,
                new ObjectMapper().createObjectNode().put("score", 80));

        assertThat(position.getAnalysisJson()).contains("\"score\":80");
    }

    @Test
    void 有关联申请时删除返回409() {
        Position position = Position.create("p-1", USER_ID, null, "Java 后端", null, null);
        when(positions.findByIdAndUserId("p-1", USER_ID)).thenReturn(Optional.of(position));
        when(applications.existsByPositionIdAndDeletedFalse("p-1")).thenReturn(true);

        assertThatThrownBy(() -> positionService.delete(USER_ID, "p-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("POSITION_IN_USE");
                });
    }

    @Test
    void patch更新JD后旧解析被清空() {
        Position position = Position.create("p-1", USER_ID, null, "Java 后端", "旧JD", null);
        position.attachAnalysis("{\"score\":80}");
        when(positions.findByIdAndUserId("p-1", USER_ID)).thenReturn(Optional.of(position));

        positionService.update(USER_ID, "p-1", new PositionUpdateCommand(null, "新JD", null, null, null));

        assertThat(position.getJdText()).isEqualTo("新JD");
        assertThat(position.getAnalysisJson()).isNull();
    }
}
```

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/web/PositionControllerTest.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.PositionCommand;
import com.aiinterview.v2.career.dto.PositionView;
import com.aiinterview.v2.career.service.PositionService;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PositionControllerTest {

    private static final String USER_ID = "u-1";

    private PositionService positionService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        positionService = mock(PositionService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new PositionController(positionService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser(USER_ID, "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 创建职位返回200与视图() throws Exception {
        when(positionService.create(eq(USER_ID), any(PositionCommand.class)))
                .thenReturn(new PositionView("p-1", null, "Java 后端", "JD", null, null, "OPEN", null));

        mockMvc.perform(post("/api/v2/career/positions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":null,\"title\":\"Java 后端\",\"jdText\":\"JD\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.title").value("Java 后端"))
                .andExpect(jsonPath("$.data.analysis").doesNotExist());
    }

    @Test
    void 未登录返回401() throws Exception {
        UserContext.clear();
        mockMvc.perform(post("/api/v2/career/positions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void 越权访问返回404() throws Exception {
        when(positionService.get(USER_ID, "p-other"))
                .thenThrow(BusinessException.notFound("POSITION_NOT_FOUND", "职位不存在"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v2/career/positions/p-other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("POSITION_NOT_FOUND"));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest="CompanyServiceTest,PositionServiceTest,PositionControllerTest"`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 CompanyService/PositionService/CompanyCommand/PositionCommand/PositionView`。

- [ ] **Step 3: 实现 DTO**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/CompanyDtos.java`：

```java
package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.Company;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** 公司字典的请求/视图契约。 */
public final class CompanyDtos {

    private CompanyDtos() {
    }

    public record CompanyCommand(String name, String industry, String size, String website, String notes) {
    }

    public record CompanyView(String id, String name, String industry, String size, String website,
                              String notes, Instant createdAt) {

        public static CompanyView of(Company company) {
            return new CompanyView(company.getId(), company.getName(), company.getIndustry(),
                    company.getSize(), company.getWebsite(), company.getNotes(), company.getCreatedAt());
        }
    }

    /** AI 解析 JSON 以对象形式内嵌在 analysis 字段返回（落库仍为字符串列）。 */
    public record PositionView(String id, String companyId, String title, String jdText,
                               JsonNode analysis, String sourceUrl, String status, Instant createdAt) {
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/PositionDtos.java`：

```java
package com.aiinterview.v2.career.dto;

import jakarta.validation.constraints.NotBlank;

/** 职位请求契约；创建时 title 必填，其余可空。 */
public final class PositionDtos {

    private PositionDtos() {
    }

    public record PositionCommand(String companyId, @NotBlank String title, String jdText, String sourceUrl) {
    }

    public record PositionUpdateCommand(String title, String jdText, String sourceUrl,
                                        String companyId, String status) {
    }
}
```

- [ ] **Step 4: 实现 Service**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/CompanyService.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.CompanyDtos.CompanyCommand;
import com.aiinterview.v2.career.dto.CompanyDtos.CompanyView;
import com.aiinterview.v2.career.entity.Company;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.common.error.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * 公司字典：用户自维护；删除前校验无未删除申请引用。
 */
@Service
public class CompanyService {

    private final CompanyRepository companies;
    private final ApplicationRepository applications;

    public CompanyService(CompanyRepository companies, ApplicationRepository applications) {
        this.companies = companies;
        this.applications = applications;
    }

    @Transactional(readOnly = true)
    public List<CompanyView> list(String userId) {
        return companies.findByUserIdOrderByCreatedAtDesc(userId).stream().map(CompanyView::of).toList();
    }

    @Transactional
    public CompanyView create(String userId, CompanyCommand command) {
        if (command.name() == null || command.name().isBlank()) {
            throw BusinessException.badRequest("EMPTY_NAME", "公司名称不能为空");
        }
        Company company = Company.create(UUID.randomUUID().toString(), userId, command.name().trim(),
                command.industry(), command.size(), command.website(), command.notes());
        return CompanyView.of(companies.save(company));
    }

    @Transactional
    public void delete(String userId, String companyId) {
        Company company = requireOwned(userId, companyId);
        if (applications.existsByCompanyIdAndDeletedFalse(companyId)) {
            throw BusinessException.conflict("COMPANY_IN_USE", "公司存在关联的申请，无法删除");
        }
        companies.delete(company);
    }

    @Transactional(readOnly = true)
    public Company requireOwned(String userId, String companyId) {
        return companies.findByIdAndUserId(companyId, userId)
                .orElseThrow(() -> BusinessException.notFound("COMPANY_NOT_FOUND", "公司不存在"));
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/PositionService.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.CompanyDtos.PositionView;
import com.aiinterview.v2.career.dto.PositionDtos.PositionCommand;
import com.aiinterview.v2.career.dto.PositionDtos.PositionUpdateCommand;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.entity.PositionStatus;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * 职位：可独立存在或挂靠公司；AI 解析可空，用户覆盖后不触发重解析。
 */
@Service
public class PositionService {

    private final PositionRepository positions;
    private final CompanyRepository companies;
    private final ApplicationRepository applications;
    private final ObjectMapper objectMapper;

    public PositionService(PositionRepository positions, CompanyRepository companies,
                           ApplicationRepository applications, ObjectMapper objectMapper) {
        this.positions = positions;
        this.companies = companies;
        this.applications = applications;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<PositionView> list(String userId) {
        return positions.findByUserIdOrderByCreatedAtDesc(userId).stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public PositionView get(String userId, String positionId) {
        return toView(requireOwned(userId, positionId));
    }

    @Transactional
    public PositionView create(String userId, PositionCommand command) {
        if (command.companyId() != null && !command.companyId().isBlank()) {
            companies.findByIdAndUserId(command.companyId(), userId)
                    .orElseThrow(() -> BusinessException.notFound("COMPANY_NOT_FOUND", "公司不存在"));
        }
        Position position = Position.create(UUID.randomUUID().toString(), userId, command.companyId(),
                command.title(), command.jdText(), command.sourceUrl());
        return toView(positions.save(position));
    }

    @Transactional
    public PositionView update(String userId, String positionId, PositionUpdateCommand command) {
        Position position = requireOwned(userId, positionId);
        if (command.status() != null && !command.status().isBlank()) {
            position.changeStatus(parseStatus(command.status()));
        }
        position.update(command.title(), command.jdText(), command.sourceUrl(), command.companyId());
        return toView(position);
    }

    @Transactional
    public void delete(String userId, String positionId) {
        Position position = requireOwned(userId, positionId);
        if (applications.existsByPositionIdAndDeletedFalse(positionId)) {
            throw BusinessException.conflict("POSITION_IN_USE", "职位存在关联的申请，无法删除");
        }
        positions.delete(position);
    }

    /** AI 解析落库：Task 11/12 的 AI 端点与 Task 14 内部接口复用。 */
    @Transactional
    public void attachAnalysis(String positionId, String userId, JsonNode analysis) {
        Position position = requireOwned(userId, positionId);
        try {
            position.attachAnalysis(objectMapper.writeValueAsString(analysis));
        } catch (Exception e) {
            throw BusinessException.badRequest("ANALYSIS_INVALID", "AI 解析结果不是合法 JSON");
        }
    }

    @Transactional(readOnly = true)
    public Position requireOwned(String userId, String positionId) {
        return positions.findByIdAndUserId(positionId, userId)
                .orElseThrow(() -> BusinessException.notFound("POSITION_NOT_FOUND", "职位不存在"));
    }

    private PositionStatus parseStatus(String status) {
        try {
            return PositionStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "非法的职位状态：" + status);
        }
    }

    private PositionView toView(Position position) {
        JsonNode analysis = parseOrNull(position.getAnalysisJson());
        return new PositionView(position.getId(), position.getCompanyId(), position.getTitle(),
                position.getJdText(), analysis, position.getSourceUrl(),
                position.getStatus().name(), position.getCreatedAt());
    }

    private JsonNode parseOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }
}
```

- [ ] **Step 5: 实现 Controller**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/CompanyController.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.CompanyDtos.CompanyCommand;
import com.aiinterview.v2.career.dto.CompanyDtos.CompanyView;
import com.aiinterview.v2.career.service.CompanyService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/companies")
public class CompanyController {

    private final CompanyService companyService;

    public CompanyController(CompanyService companyService) {
        this.companyService = companyService;
    }

    @GetMapping
    public ApiResponse<List<CompanyView>> list() {
        return ApiResponse.ok(companyService.list(UserContext.requireUserId()));
    }

    @PostMapping
    public ApiResponse<CompanyView> create(@Valid @RequestBody CompanyCommand command) {
        return ApiResponse.ok(companyService.create(UserContext.requireUserId(), command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        companyService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(Map.of("ok", true));
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/PositionController.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.CompanyDtos.PositionView;
import com.aiinterview.v2.career.dto.PositionDtos.PositionCommand;
import com.aiinterview.v2.career.dto.PositionDtos.PositionUpdateCommand;
import com.aiinterview.v2.career.service.PositionService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/positions")
public class PositionController {

    private final PositionService positionService;

    public PositionController(PositionService positionService) {
        this.positionService = positionService;
    }

    @GetMapping
    public ApiResponse<List<PositionView>> list() {
        return ApiResponse.ok(positionService.list(UserContext.requireUserId()));
    }

    @PostMapping
    public ApiResponse<PositionView> create(@Valid @RequestBody PositionCommand command) {
        return ApiResponse.ok(positionService.create(UserContext.requireUserId(), command));
    }

    @GetMapping("/{id}")
    public ApiResponse<PositionView> get(@PathVariable String id) {
        return ApiResponse.ok(positionService.get(UserContext.requireUserId(), id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<PositionView> update(@PathVariable String id,
                                            @RequestBody PositionUpdateCommand command) {
        return ApiResponse.ok(positionService.update(UserContext.requireUserId(), id, command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        positionService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    // POST /{id}/analyze 在 Task 11 追加（依赖 CareerAiGateway）
}
```

- [ ] **Step 6: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl career-service test`（cwd: `springcloud-v2`）
Expected: Task 6 的 `StateMachineTest`（6）+ 本 Task 新增 14 个用例全部通过。

- [ ] **Step 7: 提交**

```powershell
git add springcloud-v2/services/career-service; git commit -m "feat(career): 公司与职位 CRUD 含删除引用校验"
```

---

### Task 8: career-service CareerAiGateway（配额扣减 + AI 调用 + 降级）

**Files:**
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/CareerAiGateway.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/CareerAiGatewayTest.java`

**Interfaces:**
- Consumes: Task 2 `AiCareerClient`、`UserAiQuotaClient`、common `QuotaKeys`；现有模式参考 interview-service `QuotaGateway` 的异常翻译。
- Produces（跨计划合同）:
  - `CareerAiGateway.call(String userId, String quotaKeyOrNull, String action, String entityId, String requestId, String note, Supplier<JsonNode> aiCall) -> AiCallResult`
    - 配额：`quotaKey != null` 时先 `aiDebit`（operationId = `career:{action}:{entityId}:{requestId}`），额度不足 402 `INSUFFICIENT_QUOTA` 冒泡；AI 失败时用 `operationId + ":refund"` 退款（退款失败仅告警）。
    - AI 成功：`new AiCallResult(true, payload, null)`；AI 失败/降级：`new AiCallResult(false, null, errorMessage)`，不抛 5xx。
  - `record AiCallResult(boolean generated, JsonNode payload, String error)`（Task 9/11/12 的 AI 端点统一消费）。
  - `requestId` 为空时自动取 traceId 或生成 UUID（保证 operationId 总是确定可重试）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/CareerAiGatewayTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiDebitCommand;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiQuotaPayload;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.ObjectMapper;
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

class CareerAiGatewayTest {

    private static final String USER_ID = "u-1";

    private AiCareerClient aiCareerClient;
    private UserAiQuotaClient userAiQuotaClient;
    private CareerAiGateway gateway;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        aiCareerClient = mock(AiCareerClient.class);
        userAiQuotaClient = mock(UserAiQuotaClient.class);
        gateway = new CareerAiGateway(aiCareerClient, userAiQuotaClient, mapper);
    }

    @Test
    void 配额扣减成功且AI成功时返回generated() throws Exception {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.OFFER_COMPARE)));
        when(aiCareerClient.compareOffers(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode().put("verdict", "offerA")));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, QuotaKeys.OFFER_COMPARE,
                "offer-compare", "req-1", "rid-1", "对比", () -> aiCareerClient.compareOffers(null).data());

        assertThat(result.generated()).isTrue();
        assertThat(result.payload().at("/verdict").asText()).isEqualTo("offerA");
        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).aiDebit(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("career:offer-compare:req-1:rid-1");
        assertThat(captor.getValue().quotaKey()).isEqualTo(QuotaKeys.OFFER_COMPARE);
    }

    @Test
    void 额度不足时402冒泡且不调用AI() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenThrow(BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足"));

        assertThatThrownBy(() -> gateway.call(USER_ID, QuotaKeys.OFFER_COMPARE,
                "offer-compare", "req-1", "rid-1", "对比", () -> null))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(402));
    }

    @Test
    void ai失败时退款并返回generatedFalse() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.ONBOARDING_PLAN)));
        when(aiCareerClient.onboardingPlan(any()))
                .thenThrow(feignError(500, "{\"error\":{\"code\":\"AI_DOWN\"}}"));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, QuotaKeys.ONBOARDING_PLAN,
                "onboarding-plan", "app-1", "rid-2", "生成计划",
                () -> aiCareerClient.onboardingPlan(null).data());

        assertThat(result.generated()).isFalse();
        assertThat(result.payload()).isNull();
        assertThat(result.error()).isNotBlank();
        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).refundQuietly(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("career:onboarding-plan:app-1:rid-2:refund");
    }

    @Test
    void quotaKey为空时跳过扣减直接调用() {
        when(aiCareerClient.analyzeJd(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode().put("ok", true)));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, null,
                "jd-analysis", "p-1", "rid-3", "JD 分析", () -> aiCareerClient.analyzeJd(null).data());

        assertThat(result.generated()).isTrue();
        verify(userAiQuotaClient, org.mockito.Mockito.never()).aiDebit(any(), any());
    }

    @Test
    void requestId为空时自动生成保证operationId确定() {
        when(aiCareerClient.analyzeJd(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode()));

        gateway.call(USER_ID, null, "jd-analysis", "p-1", "", "JD 分析",
                () -> aiCareerClient.analyzeJd(null).data());

        assertThat(CareerAiGateway.lastOperationId()).matches("career:jd-analysis:p-1:.+");
    }

    private FeignException feignError(int status, String body) {
        return FeignException.errorStatus("aiCall", Request.create(
                        Request.HttpMethod.POST, "/internal/ai/career", Map.of(), null, null, null),
                status, "error", body.getBytes(StandardCharsets.UTF_8), Map.of());
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest=CareerAiGatewayTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 CareerAiGateway`。

- [ ] **Step 3: 实现 CareerAiGateway**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/CareerAiGateway.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiDebitCommand;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * AI 触发统一网关：配额幂等扣减 → 调用 ai-service → 失败退款并降级。
 * 约束：AI 失败永不抛 5xx（返回 generated=false），状态机不因 AI 卡住；
 * requestId 缺省时取 traceId 再缺省 UUID，保证同一操作重试拿到相同 operationId。
 */
@Component
public class CareerAiGateway {

    private static final Logger log = LoggerFactory.getLogger(CareerAiGateway.class);
    /** 供测试断言最近一次 operationId（生产路径不读）。 */
    static String lastOperationId;

    private final AiCareerClient aiCareerClient;
    private final UserAiQuotaClient userAiQuotaClient;
    private final ObjectMapper objectMapper;

    public CareerAiGateway(AiCareerClient aiCareerClient, UserAiQuotaClient userAiQuotaClient,
                           ObjectMapper objectMapper) {
        this.aiCareerClient = aiCareerClient;
        this.userAiQuotaClient = userAiQuotaClient;
        this.objectMapper = objectMapper;
    }

    public record AiCallResult(boolean generated, JsonNode payload, String error) {
    }

    /**
     * @param quotaKeyOrNull 配额 key（QuotaKeys 之一）；null 表示该动作不扣配额（JD 分析/轮次提纲）。
     * @param aiCall         实际 AI 调用，返回 data 节点（调用方自行决定调用哪个 Agent）。
     */
    public AiCallResult call(String userId, String quotaKeyOrNull, String action,
                             String entityId, String requestId, String note, Supplier<JsonNode> aiCall) {
        String rid = normalizeRequestId(requestId);
        String operationId = "career:" + action + ":" + entityId + ":" + rid;
        lastOperationId = operationId;
        if (quotaKeyOrNull != null) {
            debit(userId, new AiDebitCommand(operationId, quotaKeyOrNull, note));
        }
        try {
            JsonNode payload = aiCall.get();
            return new AiCallResult(true, payload, null);
        } catch (BusinessException e) {
            // AI 网关语义性错误（如提示词/降级占位）同样按失败处理
            if (quotaKeyOrNull != null) {
                refundQuietly(userId, operationId, quotaKeyOrNull, note);
            }
            return new AiCallResult(false, null, e.getMessage());
        } catch (FeignException e) {
            log.warn("AI 调用失败 action={} entityId={} status={}: {}", action, entityId, e.status(), e.getMessage());
            if (quotaKeyOrNull != null) {
                refundQuietly(userId, operationId, quotaKeyOrNull, note);
            }
            return new AiCallResult(false, null, "AI 服务暂不可用，可稍后重试");
        } catch (Exception e) {
            log.warn("AI 调用异常 action={} entityId={}", action, entityId, e);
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

    static String normalizeRequestId(String requestId) {
        if (requestId != null && !requestId.isBlank()) {
            return requestId.trim();
        }
        String traceId = MDC.get("traceId");
        return traceId != null && !traceId.isBlank() ? traceId : UUID.randomUUID().toString();
    }
}
```

> 注意：`UserAiQuotaClient` 在 Task 2 中只有 `aiDebit/aiUsageStats`。为支持退款，本步骤需**同步给 Task 2 的客户端补一个退款方法**：回到 `springcloud-v2/services/common-feign/src/main/java/com/aiinterview/v2/common/feign/client/UserAiQuotaClient.java` 追加（并同步在 `InternalClientsContractTest` 的 `containsExactly` 中加入 `"refundQuietly"`，位于 `"aiDebit"` 与 `"aiUsageStats"` 之间）：

```java
    /**
     * AI 失败补偿退款：operationId 需带 ":refund" 后缀；失败仅由调用方记日志。
     */
    @PostMapping("/{id}/quota/ai-refund")
    ApiResponse<AiQuotaPayload> refundQuietly(@PathVariable("id") String userId,
                                              @RequestBody AiDebitCommand command);
```

对应地，Task 4 的 `InternalUserController`/`QuotaService` 也需补齐退款端点（在 Task 4 Step 5/6 的 `aiDebit` 之后追加）：

```java
    // QuotaService 追加：AI 失败补偿退款，幂等键 = 原扣减 operationId + ":refund"
    @Transactional
    public AiQuotaView aiRefund(String userId, AiDebitRequest request) {
        if (!QuotaKeys.ALL.contains(request.quotaKey())) {
            throw BusinessException.badRequest("UNKNOWN_QUOTA_KEY", "未知的配额项：" + request.quotaKey());
        }
        UserProfile profile = lockOrCreate(userId);
        Optional<QuotaOperation> previous = operations.findById(request.operationId());
        if (previous.isPresent()) {
            return AiQuotaView.of(previous.get(), request.quotaKey());
        }
        profile.applyGrant(null, null, 0, AI_ACTION_CREDIT);
        QuotaOperation operation = new QuotaOperation(request.operationId(), userId, "AI_REFUND",
                0, AI_ACTION_CREDIT, profile.getQuotaMinutes(), profile.getReportCredits());
        operations.save(operation);
        usageLogs.save(new UsageLog(userId, "AI_REFUND", 0, AI_ACTION_CREDIT,
                profile.getQuotaMinutes(), profile.getReportCredits(), request.quotaKey(), request.note()));
        return AiQuotaView.of(operation, request.quotaKey());
    }
```

```java
    // InternalUserController 追加
    /**
     * AI 失败补偿退款（幂等键 = 扣减 operationId + ":refund"）。
     */
    @PostMapping("/{id}/quota/ai-refund")
    public ApiResponse<AiQuotaView> aiRefund(@PathVariable String id, @Valid @RequestBody AiDebitRequest request) {
        return ApiResponse.ok(quotaService.aiRefund(id, request));
    }
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl common-feign,user-service,career-service test`（cwd: `springcloud-v2`）
Expected: 三个模块全部通过；`CareerAiGatewayTest` 5 用例通过。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/career-service springcloud-v2/services/common-feign springcloud-v2/services/user-service; git commit -m "feat(career): CareerAiGateway 统一配额扣减/AI 调用/失败退款降级"
```

---

### Task 9: career-service 简历上传（MinIO）+ 异步解析状态机 + 文件下载

**Files:**
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/config/MinioConfig.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/config/CareerAsyncConfig.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/storage/MinioFileStorage.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/ResumeService.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/ResumeParseService.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/ResumeDtos.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/ResumeController.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/ResumeServiceTest.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/ResumeParseServiceTest.java`

**Interfaces:**
- Consumes: Task 6 `Resume`/`ResumeRepository`、Task 2 `KnowledgeExtractClient`/`AiCareerClient`/`UserAiQuotaClient`、Task 8 `CareerAiGateway`、`QuotaKeys.RESUME_PARSE`、`UserContext.requireUserId()`、`ai.career.parse.max-file-size-bytes` 配置。
- Produces（跨计划合同）:
  - REST（前缀 `/api/v2/career`）：`POST /resumes`（multipart：`file` 必填 + `requestId` 可选表单字段）→ data `ResumeView`；`GET /resumes`；`GET /resumes/{id}`；`DELETE /resumes/{id}`（有关联申请 409 `RESUME_IN_USE`，物理删除 + MinIO 删除）；`GET /resumes/{id}/file`（`application/octet-stream`，`Content-Disposition` 带原始文件名）；`POST /resumes/{id}/analyze`（规格第 9 节重试落地：仅 READY 且有 rawText 可触发，data `{"generated":bool,"profile":...}`）。
  - DTO（JSON 字段）：`ResumeView{id,version,filename,fileType,status,profile(JSON对象或null),error,createdAt}`。
  - `MinioFileStorage.upload(String path, byte[] content, String contentType)` / `download(String path) -> byte[]` / `delete(String path) -> void`（对象键 `resumes/{userId}/{resumeId}/{filename}`；不可用时抛 503 `STORAGE_UNAVAILABLE`）。
  - `ResumeParseService.parseAsync(String resumeId)`（`@Async("careerParseExecutor")`）：MinIO 下载 → knowledge 抽取 → rawText 落库 → AI 档案 → READY；文本抽取失败 → FAILED + 退款；AI 失败 → READY + error 说明 + 退款（可 `POST /resumes/{id}/analyze` 重试再扣）。
  - 计划②④消费：`GET /resumes/{id}` 的 `profile` 字段即简历结构化档案；异步解析完成状态以 `status=READY` 判定。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/ResumeServiceTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.ResumeDtos.ResumeView;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.career.storage.MinioFileStorage;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResumeServiceTest {

    private static final String USER_ID = "u-1";

    private ResumeRepository resumes;
    private ApplicationRepository applications;
    private MinioFileStorage storage;
    private ResumeParseService parseService;
    private ResumeService resumeService;

    @BeforeEach
    void setUp() {
        resumes = mock(ResumeRepository.class);
        applications = mock(ApplicationRepository.class);
        storage = mock(MinioFileStorage.class);
        parseService = mock(ResumeParseService.class);
        resumeService = new ResumeService(resumes, applications, storage, parseService,
                20L * 1024 * 1024, new ObjectMapper());
    }

    private MockMultipartFile file(String name, String filename, byte[] bytes) {
        return new MockMultipartFile(name, filename, "application/octet-stream", bytes);
    }

    @Test
    void 上传成功触发异步解析并扣配额() {
        when(resumes.findTopByUserIdOrderByVersionDesc(USER_ID)).thenReturn(Optional.empty());
        when(resumes.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ResumeView view = resumeService.upload(USER_ID,
                file("file", "简历.pdf", "pdf-bytes".getBytes()), "rid-1");

        assertThat(view.status()).isEqualTo("PROCESSING");
        assertThat(view.version()).isEqualTo(1);
        verify(storage).upload(anyString(), any(byte[].class), anyString());
        // operationId 幂等键在 ResumeService.upload 内生成，形如 career:resume-parse:{resumeId}:rid-1
        verify(parseService).parseAsync(view.id());
    }

    @Test
    void 不支持的类型返回400() {
        assertThatThrownBy(() -> resumeService.upload(USER_ID,
                file("file", "photo.jpg", "jpg".getBytes()), "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("UNSUPPORTED_TYPE");
                });
    }

    @Test
    void 空文件返回400() {
        assertThatThrownBy(() -> resumeService.upload(USER_ID,
                file("file", "resume.pdf", new byte[0]), "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("EMPTY_FILE"));
    }

    @Test
    void 超过大小上限返回400() {
        byte[] big = new byte[21 * 1024 * 1024];
        assertThatThrownBy(() -> resumeService.upload(USER_ID,
                file("file", "resume.pdf", big), "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("FILE_TOO_LARGE"));
    }

    @Test
    void 有关联申请时删除返回409() {
        Resume resume = Resume.processing("r-1", USER_ID, 1, "简历.pdf", "pdf");
        when(resumes.findByIdAndUserId("r-1", USER_ID)).thenReturn(Optional.of(resume));
        when(applications.existsByResumeIdAndDeletedFalse("r-1")).thenReturn(true);

        assertThatThrownBy(() -> resumeService.delete(USER_ID, "r-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("RESUME_IN_USE");
                });
    }

    @Test
    void 下载返回文件字节() {
        Resume resume = Resume.processing("r-1", USER_ID, 1, "简历.pdf", "pdf");
        resume.attachFilePath("resumes/" + USER_ID + "/r-1/简历.pdf");
        when(resumes.findByIdAndUserId("r-1", USER_ID)).thenReturn(Optional.of(resume));
        when(storage.download("resumes/" + USER_ID + "/r-1/简历.pdf")).thenReturn("pdf-bytes".getBytes());

        byte[] bytes = resumeService.file(USER_ID, "r-1");

        assertThat(new String(bytes)).isEqualTo("pdf-bytes");
    }
}
```

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/ResumeParseServiceTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.career.storage.MinioFileStorage;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.KnowledgeExtractClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResumeParseServiceTest {

    private static final String USER_ID = "u-1";
    private static final String PATH = "resumes/" + USER_ID + "/r-1/简历.pdf";

    private ResumeRepository resumes;
    private MinioFileStorage storage;
    private KnowledgeExtractClient extractClient;
    private AiCareerClient aiCareerClient;
    private UserAiQuotaClient quotaClient;
    private CareerAiGateway aiGateway;
    private ResumeParseService parseService;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        resumes = mock(ResumeRepository.class);
        storage = mock(MinioFileStorage.class);
        extractClient = mock(KnowledgeExtractClient.class);
        aiCareerClient = mock(AiCareerClient.class);
        quotaClient = mock(UserAiQuotaClient.class);
        aiGateway = new CareerAiGateway(aiCareerClient, quotaClient, mapper);
        parseService = new ResumeParseService(resumes, storage, extractClient,
                aiCareerClient, quotaClient, aiGateway, mapper);
    }

    private Resume readyResume() {
        Resume resume = Resume.processing("r-1", USER_ID, 1, "简历.pdf", "pdf");
        resume.attachFilePath(PATH);
        return resume;
    }

    @Test
    void 解析成功后状态READY且profile落库() {
        Resume resume = readyResume();
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenReturn("简历内容".getBytes());
        when(extractClient.extract(any()))
                .thenReturn(ApiResponse.ok(new KnowledgeExtractClient.ExtractPayload("pdf", "姓名：张三")));
        when(aiCareerClient.parseResume(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode().put("skills", "Java")));

        parseService.parse("r-1");

        assertThat(resume.getStatus().name()).isEqualTo("READY");
        assertThat(resume.getRawText()).contains("张三");
        assertThat(resume.getProfileJson()).contains("Java");
    }

    @Test
    void 文本抽取失败时置FAILED并退款() {
        Resume resume = readyResume();
        resume.attachFilePath(PATH);
        resume.attachRawText("旧文本");
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenReturn("bytes".getBytes());
        when(extractClient.extract(any()))
                .thenThrow(BusinessException.badRequest("PARSE_FAILED", "文档解析失败"));

        parseService.parse("r-1");

        assertThat(resume.getStatus().name()).isEqualTo("FAILED");
        assertThat(resume.getError()).contains("解析");
        ArgumentCaptor<UserAiQuotaClient.AiDebitCommand> captor =
                ArgumentCaptor.forClass(UserAiQuotaClient.AiDebitCommand.class);
        verify(quotaClient).refundQuietly(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).endsWith(":refund");
    }

    @Test
    void ai档案失败时保持READY但profile为空() {
        Resume resume = readyResume();
        resume.attachFilePath(PATH);
        resume.attachRawText("已有文本");
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(aiCareerClient.parseResume(any()))
                .thenThrow(BusinessException.badRequest("AI_DOWN", "AI 服务暂不可用"));

        parseService.parse("r-1");

        assertThat(resume.getStatus().name()).isEqualTo("READY");
        assertThat(resume.getProfileJson()).isNull();
        assertThat(resume.getError()).isNotBlank();
    }

    @Test
    void 文件不存在时置FAILED() {
        Resume resume = readyResume();
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenThrow(new BusinessException(503, "STORAGE_UNAVAILABLE", "存储不可用"));

        parseService.parse("r-1");

        assertThat(resume.getStatus().name()).isEqualTo("FAILED");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest="ResumeServiceTest,ResumeParseServiceTest"`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 MinioFileStorage/ResumeService/ResumeParseService/ResumeDtos`。

- [ ] **Step 3: 实现 MinIO 配置与存储组件**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/config/MinioConfig.java`：

```java
package com.aiinterview.v2.career.config;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MinIO 客户端与 bucket 初始化：bucket 缺失时自动创建（首版不做策略配置）。
 */
@Configuration
public class MinioConfig {

    private static final Logger log = LoggerFactory.getLogger(MinioConfig.class);

    @Bean
    public MinioClient minioClient(@Value("${ai.storage.minio.endpoint}") String endpoint,
                                   @Value("${ai.storage.minio.access-key}") String accessKey,
                                   @Value("${ai.storage.minio.secret-key}") String secretKey) {
        return MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).build();
    }

    @Bean
    public String careerBucket(MinioClient client,
                               @Value("${ai.storage.minio.bucket}") String bucket) {
        try {
            boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            }
        } catch (Exception e) {
            log.warn("MinIO bucket 初始化失败（启动继续，上传时会再次报错）: {}", e.getMessage());
        }
        return bucket;
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/config/CareerAsyncConfig.java`：

```java
package com.aiinterview.v2.career.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 简历异步解析线程池：容量刻意保守，避免上传洪峰拖垮下游 Feign。
 */
@Configuration
@EnableAsync
public class CareerAsyncConfig {

    @Bean(name = "careerParseExecutor")
    public ThreadPoolTaskExecutor careerParseExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("career-parse-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.initialize();
        return executor;
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/storage/MinioFileStorage.java`：

```java
package com.aiinterview.v2.career.storage;

import com.aiinterview.v2.common.error.BusinessException;
import io.minio.GetObjectArgs;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.MinioClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;

/**
 * 简历文件对象存储封装：所有失败统一翻译为 503 STORAGE_UNAVAILABLE（或 NOT_FOUND）。
 */
@Component
public class MinioFileStorage {

    private static final Logger log = LoggerFactory.getLogger(MinioFileStorage.class);

    private final MinioClient client;
    private final String bucket;

    public MinioFileStorage(MinioClient client, @Value("${ai.storage.minio.bucket}") String bucket) {
        this.client = client;
        this.bucket = bucket;
    }

    public void upload(String path, byte[] content, String contentType) {
        try (var in = new ByteArrayInputStream(content)) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket).object(path)
                    .contentType(contentType == null ? "application/octet-stream" : contentType)
                    .stream(in, content.length, -1)
                    .build());
        } catch (Exception e) {
            log.warn("MinIO 上传失败 path={}: {}", path, e.getMessage());
            throw new BusinessException(503, "STORAGE_UNAVAILABLE", "文件存储暂不可用，请稍后重试");
        }
    }

    public byte[] download(String path) {
        try (var stream = client.getObject(GetObjectArgs.builder().bucket(bucket).object(path).build())) {
            return stream.readAllBytes();
        } catch (Exception e) {
            log.warn("MinIO 下载失败 path={}: {}", path, e.getMessage());
            throw new BusinessException(503, "STORAGE_UNAVAILABLE", "文件存储暂不可用，请稍后重试");
        }
    }

    public void delete(String path) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(path).build());
        } catch (Exception e) {
            log.warn("MinIO 删除失败 path={}: {}", path, e.getMessage());
        }
    }
}
```

- [ ] **Step 4: 实现 DTO 与 Service**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/ResumeDtos.java`：

```java
package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.Resume;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** 简历视图：profile 为 AI 结构化档案（对象形式，未生成时为 null）。 */
public final class ResumeDtos {

    private ResumeDtos() {
    }

    public record ResumeView(String id, int version, String filename, String fileType,
                             JsonNode profile, String status, String error, Instant createdAt) {

        public static ResumeView of(Resume resume, JsonNode profile) {
            return new ResumeView(resume.getId(), resume.getVersion(), resume.getFilename(),
                    resume.getFileType(), profile, resume.getStatus().name(),
                    resume.getError(), resume.getCreatedAt());
        }
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/ResumeService.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.ResumeDtos.ResumeView;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.career.storage.MinioFileStorage;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 简历多版本管理：上传（配额扣减 + MinIO 落盘 + 异步解析）、查询、下载、删除。
 */
@Service
public class ResumeService {

    private static final Logger log = LoggerFactory.getLogger(ResumeService.class);
    private static final Set<String> SUPPORTED_TYPES = Set.of("txt", "md", "markdown", "pdf", "docx");

    private final ResumeRepository resumes;
    private final ApplicationRepository applications;
    private final MinioFileStorage storage;
    private final ResumeParseService parseService;
    private final long maxFileBytes;
    private final ObjectMapper objectMapper;

    public ResumeService(ResumeRepository resumes, ApplicationRepository applications,
                         MinioFileStorage storage, ResumeParseService parseService,
                         @Value("${ai.career.parse.max-file-size-bytes:20971520}") long maxFileBytes,
                         ObjectMapper objectMapper) {
        this.resumes = resumes;
        this.applications = applications;
        this.storage = storage;
        this.parseService = parseService;
        this.maxFileBytes = maxFileBytes;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<ResumeView> list(String userId) {
        return resumes.findByUserIdOrderByVersionDesc(userId).stream()
                .map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public ResumeView get(String userId, String resumeId) {
        return toView(requireOwned(userId, resumeId));
    }

    /**
     * 上传：扣 1 次 resumeParse 配额（operationId 幂等），MinIO 落盘后触发异步解析。
     * 配额不足时不产生任何落盘副作用（先扣减再上传）。
     */
    @Transactional
    public ResumeView upload(String userId, MultipartFile file, String requestId) {
        if (file == null || file.isEmpty()) {
            throw BusinessException.badRequest("EMPTY_FILE", "请选择要上传的简历文件");
        }
        if (file.getSize() > maxFileBytes) {
            throw BusinessException.badRequest("FILE_TOO_LARGE", "简历文件大小超出限制");
        }
        String filename = safeFilename(file.getOriginalFilename());
        String type = fileType(filename);
        if (!SUPPORTED_TYPES.contains(type)) {
            throw BusinessException.badRequest("UNSUPPORTED_TYPE", "仅支持 txt、md、pdf、docx 文件");
        }
        String resumeId = UUID.randomUUID().toString();
        String version = String.valueOf(resumes.findTopByUserIdOrderByVersionDesc(userId)
                .map(Resume::getVersion).orElse(0) + 1);
        String operationId = "career:resume-parse:" + resumeId + ":"
                + CareerAiGateway.normalizeRequestId(requestId);
        try {
            // 配额扣减失败（402/403）会在此抛出，尚未落盘
            parseService.debitParseQuota(userId, operationId);
            String path = "resumes/" + userId + "/" + resumeId + "/" + filename;
            storage.upload(path, bytes(file), contentType(type));
            Resume resume = Resume.processing(resumeId, userId, Integer.parseInt(version), filename, type);
            resume.attachFilePath(path);
            resumes.save(resume);
            ResumeView view = toView(resume);
            parseService.parseAsync(resumeId);
            return view;
        } catch (BusinessException e) {
            // 扣减成功但落盘失败时退款，避免用户为失败的上传扣费
            parseService.refundParseQuotaQuietly(userId, operationId);
            throw e;
        }
    }

    @Transactional(readOnly = true)
    public byte[] file(String userId, String resumeId) {
        Resume resume = requireOwned(userId, resumeId);
        if (resume.getFilePath() == null || resume.getFilePath().isBlank()) {
            throw BusinessException.notFound("FILE_NOT_FOUND", "简历文件不存在");
        }
        return storage.download(resume.getFilePath());
    }

    @Transactional
    public void delete(String userId, String resumeId) {
        Resume resume = requireOwned(userId, resumeId);
        if (applications.existsByResumeIdAndDeletedFalse(resumeId)) {
            throw BusinessException.conflict("RESUME_IN_USE", "简历存在关联的申请，无法删除");
        }
        resumes.delete(resume);
        storage.delete(resume.getFilePath());
    }

    /** Task 11/12 与本 Task 的 AI 端点复用：取出 profile JSON 节点（可空）。 */
    @Transactional(readOnly = true)
    public JsonNode profileNode(String userId, String resumeId) {
        Resume resume = requireOwned(userId, resumeId);
        return parseJsonOrNull(resume.getProfileJson());
    }

    @Transactional(readOnly = true)
    public Resume requireOwned(String userId, String resumeId) {
        return resumes.findByIdAndUserId(resumeId, userId)
                .orElseThrow(() -> BusinessException.notFound("RESUME_NOT_FOUND", "简历不存在"));
    }

    private ResumeView toView(Resume resume) {
        return ResumeView.of(resume, parseJsonOrNull(resume.getProfileJson()));
    }

    private JsonNode parseJsonOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] bytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (Exception e) {
            throw BusinessException.badRequest("FILE_READ_FAILED", "简历文件读取失败");
        }
    }

    private static String contentType(String type) {
        return switch (type) {
            case "pdf" -> "application/pdf";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            default -> "text/plain;charset=utf-8";
        };
    }

    private static String fileType(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String safeFilename(String original) {
        String name = original == null || original.isBlank() ? "resume.txt" : original;
        try {
            name = java.nio.file.Paths.get(name).getFileName().toString();
        } catch (Exception ignored) {
            // 非法路径时退回原始文件名
        }
        return name.length() <= 255 ? name : name.substring(name.length() - 255);
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/ResumeParseService.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.career.storage.MinioFileStorage;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.ResumeParseCommand;
import com.aiinterview.v2.common.feign.client.KnowledgeExtractClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Base64;

/**
 * 简历异步解析（对齐 knowledge-service 文档状态机）：
 * 文本抽取失败 → FAILED（可重新上传新版本）；AI 失败 → READY + error（可 analyze 重试）。
 * parse() 为同步入口（测试与上传落库前的流转直接复用），parseAsync() 为上传后的异步入口。
 */
@Service
public class ResumeParseService {

    private static final Logger log = LoggerFactory.getLogger(ResumeParseService.class);

    private final ResumeRepository resumes;
    private final MinioFileStorage storage;
    private final KnowledgeExtractClient extractClient;
    private final AiCareerClient aiCareerClient;
    private final UserAiQuotaClient quotaClient;
    private final CareerAiGateway aiGateway;
    private final ObjectMapper objectMapper;

    public ResumeParseService(ResumeRepository resumes, MinioFileStorage storage,
                              KnowledgeExtractClient extractClient, AiCareerClient aiCareerClient,
                              UserAiQuotaClient quotaClient, CareerAiGateway aiGateway,
                              ObjectMapper objectMapper) {
        this.resumes = resumes;
        this.storage = storage;
        this.extractClient = extractClient;
        this.aiCareerClient = aiCareerClient;
        this.quotaClient = quotaClient;
        this.aiGateway = aiGateway;
        this.objectMapper = objectMapper;
    }

    /** 上传触发的异步入口；解析所需信息全部从库里取，异步线程不携带请求上下文。 */
    @Async("careerParseExecutor")
    public void parseAsync(String resumeId) {
        try {
            parse(resumeId);
        } catch (Exception e) {
            log.error("简历异步解析异常 resumeId={}", resumeId, e);
        }
    }

    /**
     * 同步解析：MinIO 下载 → knowledge 抽取 → rawText 落库 → AI 档案 → READY。
     */
    @Transactional
    public void parse(String resumeId) {
        Resume resume = resumes.findById(resumeId).orElse(null);
        if (resume == null) {
            return;
        }
        try {
            byte[] bytes = storage.download(resume.getFilePath());
            KnowledgeExtractClient.ExtractPayload payload = unwrap(extractClient.extract(
                    new KnowledgeExtractClient.ExtractCommand(resume.getFilename(),
                            Base64.getEncoder().encodeToString(bytes))));
            resume.attachRawText(payload.text());
            resumes.save(resume);
            runProfileAgent(resume, "career:resume-parse:" + resume.getId());
        } catch (BusinessException e) {
            log.warn("简历解析失败 resumeId={}: {}", resumeId, e.getMessage());
            resume.failed(e.getMessage());
            resumes.save(resume);
            refundQuietly(resume, "career:resume-parse:" + resume.getId());
        }
    }

    /**
     * analyze 重试入口：仅 READY 且有原文可触发；重新扣 1 次 resumeParse 配额。
     * requestId 保证同一请求重试不会重复扣费（幂等键 user-service 侧去重）。
     */
    @Transactional
    public CareerAiGateway.AiCallResult reanalyze(String userId, String resumeId, String requestId) {
        Resume resume = resumes.findByIdAndUserId(resumeId, userId)
                .orElseThrow(() -> BusinessException.notFound("RESUME_NOT_FOUND", "简历不存在"));
        if (resume.getRawText() == null || resume.getRawText().isBlank()) {
            throw BusinessException.conflict("RAW_TEXT_MISSING", "简历原文尚未抽取完成，无法生成档案");
        }
        String operationId = "career:resume-analyze:" + resumeId + ":"
                + CareerAiGateway.normalizeRequestId(requestId);
        debit(userId, operationId);
        CareerAiGateway.AiCallResult result = runProfileAgent(resume, operationId);
        resumes.save(resume);
        return result;
    }

    /** 上传路径的配额扣减入口（ResumeService.upload 在事务内调用）。 */
    @Transactional
    public void debitParseQuota(String userId, String operationId) {
        debit(userId, operationId);
    }

    /** 上传落盘失败时的退款入口（幂等键 = 扣减 operationId + ":refund"）。 */
    public void refundParseQuotaQuietly(String userId, String operationId) {
        try {
            quotaClient.refundQuietly(userId, new UserAiQuotaClient.AiDebitCommand(
                    operationId + ":refund", QuotaKeys.RESUME_PARSE, "上传失败退款"));
        } catch (Exception e) {
            log.warn("简历配额退款失败 userId={} operationId={}: {}", userId, operationId, e.getMessage());
        }
    }

    /**
     * 调用 ResumeParseAgent 并把结果落到实体（generated=false 时仅记 error，不进 FAILED）。
     */
    private CareerAiGateway.AiCallResult runProfileAgent(Resume resume, String operationId) {
        CareerAiGateway.AiCallResult result = aiGateway.call(resume.getUserId(), null,
                "resume-parse", resume.getId(),
                CareerAiGateway.normalizeRequestId(null),
                "简历 AI 档案",
                () -> aiCareerClient.parseResume(new ResumeParseCommand(
                        resume.getUserId(), resume.getId(), resume.getRawText())).data());
        if (result.generated() && result.payload() != null && !result.payload().isNull()) {
            try {
                resume.attachProfile(objectMapper.writeValueAsString(result.payload()));
            } catch (Exception e) {
                resume.failedAiProfile("AI 档案序列化失败：" + e.getMessage());
            }
        } else {
            resume.failedAiProfile(result.error() == null ? "AI 档案未生成，可重试" : result.error());
            refundQuietly(resume, operationId);
        }
        return result;
    }

    private void refundQuietly(Resume resume, String operationId) {
        try {
            quotaClient.refundQuietly(resume.getUserId(), new UserAiQuotaClient.AiDebitCommand(
                    operationId + ":refund", QuotaKeys.RESUME_PARSE, "简历解析失败退款"));
        } catch (Exception e) {
            log.warn("简历解析退款失败 resumeId={}: {}", resume.getId(), e.getMessage());
        }
    }

    private void debit(String userId, String operationId) {
        try {
            quotaClient.aiDebit(userId, new UserAiQuotaClient.AiDebitCommand(
                    operationId, QuotaKeys.RESUME_PARSE, "简历解析"));
        } catch (FeignException e) {
            if (e.status() == 402) {
                throw BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足");
            }
            if (e.status() == 403) {
                throw BusinessException.forbidden("账号已被停用");
            }
            throw new BusinessException(503, "USER_SERVICE_UNAVAILABLE", "用户服务暂不可用");
        }
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null || !response.success()) {
            com.aiinterview.v2.common.api.ApiError error = response == null ? null : response.error();
            throw BusinessException.badRequest(error == null ? "REMOTE_ERROR" : error.code(),
                    error == null ? "远程服务返回失败" : error.message());
        }
        return response.data();
    }
}
```

> **实现说明**：① `runProfileAgent` 走 `aiGateway.call(..., quotaKey=null, ...)`——配额已在 `parse`/`reanalyze`/`debitParseQuota` 调用点显式扣减，Agent 调用本身不再扣，避免双重扣费；② `parse()` 内 AI 段失败被 `CareerAiGateway` 吞掉并返回 `generated=false`，因此 catch 分支实际只覆盖文本抽取/存储阶段，AI 失败由 `failedAiProfile` 落 READY+error；③ 测试中 `ResumeParseService` 以 7 个依赖构造（mock 全部），实现签名必须与之匹配。

- [ ] **Step 5: 实现 ResumeController**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/ResumeController.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.ResumeDtos.ResumeView;
import com.aiinterview.v2.career.service.CareerAiGateway.AiCallResult;
import com.aiinterview.v2.career.service.ResumeParseService;
import com.aiinterview.v2.career.service.ResumeService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/resumes")
public class ResumeController {

    private final ResumeService resumeService;
    private final ResumeParseService resumeParseService;

    public ResumeController(ResumeService resumeService, ResumeParseService resumeParseService) {
        this.resumeService = resumeService;
        this.resumeParseService = resumeParseService;
    }

    @GetMapping
    public ApiResponse<List<ResumeView>> list() {
        return ApiResponse.ok(resumeService.list(UserContext.requireUserId()));
    }

    /** multipart：file 必填；requestId 可选（幂等键，缺省取 traceId/UUID）。 */
    @PostMapping
    public ApiResponse<ResumeView> upload(@RequestParam("file") MultipartFile file,
                                          @RequestParam(value = "requestId", required = false) String requestId) {
        return ApiResponse.ok(resumeService.upload(UserContext.requireUserId(), file, requestId));
    }

    @GetMapping("/{id}")
    public ApiResponse<ResumeView> get(@PathVariable String id) {
        return ApiResponse.ok(resumeService.get(UserContext.requireUserId(), id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        resumeService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable String id) {
        ResumeView view = resumeService.get(UserContext.requireUserId(), id);
        byte[] bytes = resumeService.file(UserContext.requireUserId(), id);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType("pdf".equals(view.fileType())
                ? MediaType.APPLICATION_PDF : MediaType.APPLICATION_OCTET_STREAM);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(view.filename(), StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    /** AI 档案重试（规格第 9 节：失败可重试）；重新扣 1 次 resumeParse 配额。 */
    @PostMapping("/{id}/analyze")
    public ApiResponse<Map<String, Object>> analyze(@PathVariable String id,
                                                    @RequestParam(value = "requestId", required = false) String requestId) {
        AiCallResult result = resumeParseService.reanalyze(UserContext.requireUserId(), id, requestId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", result.generated());
        body.put("profile", result.payload());
        body.put("error", result.error());
        return ApiResponse.ok(body);
    }
}
```

- [ ] **Step 6: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl career-service test`（cwd: `springcloud-v2`）
Expected: 全部通过（含 ResumeServiceTest 6 用例、ResumeParseServiceTest 4 用例）。

- [ ] **Step 7: 提交**

```powershell
git add springcloud-v2/services/career-service; git commit -m "feat(career): 简历上传 MinIO 存储与异步解析状态机"
```

---

### Task 10: career-service Application CRUD + 状态机 + 删除级联

**Files:**
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/ApplicationDtos.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/ApplicationService.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/ApplicationController.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/ApplicationServiceTest.java`

**Interfaces:**
- Consumes: Task 6 实体/Repository（`ApplicationStatus.canTransitionTo`）、Task 7 `CompanyService.requireOwned`/`PositionService.requireOwned`、Task 9 `ResumeService.requireOwned`、Task 2 `CareerInternalClient` 不适用——此处用 interview 内部接口的本地客户端 `InterviewLinkClient`（本 Task 新建于 `com.aiinterview.v2.career.client`，`@FeignClient(name = "interview-service", path = "/internal")`，方法 `detachApplication(DetachCommand)`，record `DetachCommand(String applicationId)`，data `{"detached":n}`）。
- Produces（跨计划合同）:
  - REST：`GET/POST /api/v2/career/applications`、`GET/PATCH/DELETE /api/v2/career/applications/{id}`（`POST /applications/{id}/rounds` 与 `POST /applications/{id}/offers` 分别在 Task 11/12 追加）。
  - DTO（JSON 字段）：`ApplicationView{id,companyId,positionId,resumeId,status,expectedSalary,notes,appliedAt,createdAt,updatedAt}`、`ApplicationCommand{companyId,positionId,resumeId?,expectedSalary?,notes?,status?(创建即指定目标状态，默认 WISHLIST)}`、`ApplicationUpdateCommand{status?,resumeId?,expectedSalary?,notes?}`。
  - 状态机错误：非法流转 409 `ILLEGAL_TRANSITION`（message 带当前状态）；创建时引用不存在的公司/职位 404 `COMPANY_NOT_FOUND`/`POSITION_NOT_FOUND`；引用他人简历按 404 处理（requireOwned 已保证）。
  - 删除级联：先调 `InterviewLinkClient.detachApplication`（失败 503 `INTERVIEW_SERVICE_UNAVAILABLE` 阻止删除、可重试）→ 软删轮次 → 软删 Offer → 软删申请。
  - 计划②⑤⑥消费 `ApplicationView`；看板按 `updatedAt` 倒序。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/ApplicationServiceTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.client.InterviewLinkClient;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationUpdateCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApplicationServiceTest {

    private static final String USER_ID = "u-1";

    private ApplicationRepository applications;
    private InterviewRoundRepository rounds;
    private OfferRepository offers;
    private CompanyService companyService;
    private PositionService positionService;
    private ResumeService resumeService;
    private InterviewLinkClient interviewLinkClient;
    private ApplicationService applicationService;

    @BeforeEach
    void setUp() {
        applications = mock(ApplicationRepository.class);
        rounds = mock(InterviewRoundRepository.class);
        offers = mock(OfferRepository.class);
        companyService = mock(CompanyService.class);
        positionService = mock(PositionService.class);
        resumeService = mock(ResumeService.class);
        interviewLinkClient = mock(InterviewLinkClient.class);
        applicationService = new ApplicationService(applications, rounds, offers,
                companyService, positionService, resumeService, interviewLinkClient);
        // 引用校验默认放行（requireOwned 返回任意对象即可）
        when(companyService.requireOwned(anyString(), anyString())).thenReturn(null);
        when(positionService.requireOwned(anyString(), anyString())).thenReturn(null);
        when(resumeService.requireOwned(anyString(), anyString())).thenReturn(
                Resume.processing("r-1", USER_ID, 1, "resume.pdf", "pdf"));
    }

    @Test
    void 创建申请默认WISHLIST() {
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ApplicationView view = applicationService.create(USER_ID, new ApplicationCommand(
                "c-1", "p-1", "r-1", "30k", "目标公司", null));

        assertThat(view.status()).isEqualTo("WISHLIST");
    }

    @Test
    void 创建即指定状态需合法起点() {
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));
        ApplicationView view = applicationService.create(USER_ID, new ApplicationCommand(
                "c-1", "p-1", null, null, null, "INTERVIEWING"));
        assertThat(view.status()).isEqualTo("INTERVIEWING");
    }

    @Test
    void 非法状态流转返回409带当前状态() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));

        assertThatThrownBy(() -> applicationService.update(USER_ID, "a-1",
                new ApplicationUpdateCommand("APPLIED", null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("ILLEGAL_TRANSITION");
                    assertThat(e.getMessage()).contains("INTERVIEWING");
                });
    }

    @Test
    void 相同状态为noop不报错() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));

        ApplicationView view = applicationService.update(USER_ID, "a-1",
                new ApplicationUpdateCommand("WISHLIST", null, null, null));

        assertThat(view.status()).isEqualTo("WISHLIST");
        verify(applications, never()).save(any());
    }

    @Test
    void 删除级联软删轮次与offer并解除面试关联() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));
        when(rounds.findByApplicationIdAndDeletedFalse("a-1")).thenReturn(List.of());
        when(offers.findByApplicationIdAndDeletedFalse("a-1")).thenReturn(List.of(Offer.create(
                "o-1", "a-1", "30k", null, null, null, null, null, null)));
        when(interviewLinkClient.detachApplication(any()))
                .thenReturn(ApiResponse.ok(Map.of("detached", 2)));

        applicationService.delete(USER_ID, "a-1");

        verify(interviewLinkClient).detachApplication(
                new InterviewLinkClient.DetachCommand("a-1"));
        ArgumentCaptor<Offer> offerCaptor = ArgumentCaptor.forClass(Offer.class);
        verify(offers).save(offerCaptor.capture());
        assertThat(offerCaptor.getValue().isDeleted()).isTrue();
        ArgumentCaptor<Application> appCaptor = ArgumentCaptor.forClass(Application.class);
        verify(applications).save(appCaptor.capture());
        assertThat(appCaptor.getValue().isDeleted()).isTrue();
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.WISHLIST);
    }

    @Test
    void 解除面试关联失败时删除被阻止() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));
        when(interviewLinkClient.detachApplication(any()))
                .thenThrow(new BusinessException(503, "INTERVIEW_SERVICE_UNAVAILABLE", "面试服务暂不可用"));

        assertThatThrownBy(() -> applicationService.delete(USER_ID, "a-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(503);
                    assertThat(e.getCode()).isEqualTo("INTERVIEW_SERVICE_UNAVAILABLE");
                });
        verify(applications, never()).save(any());
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest=ApplicationServiceTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 InterviewLinkClient/ApplicationService/ApplicationDtos`。

- [ ] **Step 3: 实现 InterviewLinkClient（career → interview 内部调用）**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/client/InterviewLinkClient.java`：

```java
package com.aiinterview.v2.career.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Map;

/**
 * interview-service 内部契约：申请删除时解除面试关联（面试记录保留，仅置空引用）。
 */
@FeignClient(name = "interview-service", path = "/internal")
public interface InterviewLinkClient {

    @PostMapping("/interviews/detach-application")
    ApiResponse<Map<String, Object>> detachApplication(@RequestBody DetachCommand command);

    record DetachCommand(String applicationId) {
    }
}
```

- [ ] **Step 4: 实现 DTO 与 Service**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/ApplicationDtos.java`：

```java
package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.Application;
import jakarta.validation.constraints.NotBlank;

import java.time.Instant;

/** 申请请求/视图契约（看板核心数据）。 */
public final class ApplicationDtos {

    private ApplicationDtos() {
    }

    public record ApplicationCommand(@NotBlank String companyId, @NotBlank String positionId,
                                     String resumeId, String expectedSalary, String notes,
                                     String status) {
    }

    public record ApplicationUpdateCommand(String status, String resumeId,
                                           String expectedSalary, String notes) {
    }

    public record ApplicationView(String id, String companyId, String positionId, String resumeId,
                                  String status, String expectedSalary, String notes,
                                  Instant appliedAt, Instant createdAt, Instant updatedAt) {

        public static ApplicationView of(Application application) {
            return new ApplicationView(application.getId(), application.getCompanyId(),
                    application.getPositionId(), application.getResumeId(),
                    application.getStatus().name(), application.getExpectedSalary(),
                    application.getNotes(), application.getAppliedAt(),
                    application.getCreatedAt(), application.getUpdatedAt());
        }
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/ApplicationService.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.client.InterviewLinkClient;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationUpdateCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.common.error.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * 申请管道核心：状态机校验、删除级联（软删轮次/Offer + 解除面试关联）。
 */
@Service
public class ApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ApplicationService.class);

    private final ApplicationRepository applications;
    private final InterviewRoundRepository rounds;
    private final OfferRepository offers;
    private final CompanyService companyService;
    private final PositionService positionService;
    private final ResumeService resumeService;
    private final InterviewLinkClient interviewLinkClient;

    public ApplicationService(ApplicationRepository applications, InterviewRoundRepository rounds,
                              OfferRepository offers, CompanyService companyService,
                              PositionService positionService, ResumeService resumeService,
                              InterviewLinkClient interviewLinkClient) {
        this.applications = applications;
        this.rounds = rounds;
        this.offers = offers;
        this.companyService = companyService;
        this.positionService = positionService;
        this.resumeService = resumeService;
        this.interviewLinkClient = interviewLinkClient;
    }

    @Transactional(readOnly = true)
    public List<ApplicationView> list(String userId) {
        return applications.findByUserIdAndDeletedFalseOrderByUpdatedAtDesc(userId).stream()
                .map(ApplicationView::of).toList();
    }

    @Transactional(readOnly = true)
    public ApplicationView get(String userId, String applicationId) {
        return ApplicationView.of(requireOwned(userId, applicationId));
    }

    @Transactional
    public ApplicationView create(String userId, ApplicationCommand command) {
        companyService.requireOwned(userId, command.companyId());
        positionService.requireOwned(userId, command.positionId());
        if (command.resumeId() != null && !command.resumeId().isBlank()) {
            resumeService.requireOwned(userId, command.resumeId());
        }
        ApplicationStatus initial = ApplicationStatus.WISHLIST;
        if (command.status() != null && !command.status().isBlank()) {
            try {
                initial = ApplicationStatus.valueOf(command.status().trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw BusinessException.badRequest("INVALID_STATUS", "非法的申请状态：" + command.status());
            }
        }
        Application application = Application.create(UUID.randomUUID().toString(), userId,
                command.companyId(), command.positionId(), command.resumeId(),
                command.expectedSalary(), command.notes());
        if (initial != ApplicationStatus.WISHLIST) {
            application.changeStatus(initial);
        }
        return ApplicationView.of(applications.save(application));
    }

    @Transactional
    public ApplicationView update(String userId, String applicationId, ApplicationUpdateCommand command) {
        Application application = requireOwned(userId, applicationId);
        if (command.status() != null && !command.status().isBlank()) {
            ApplicationStatus target;
            try {
                target = ApplicationStatus.valueOf(command.status().trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw BusinessException.badRequest("INVALID_STATUS", "非法的申请状态：" + command.status());
            }
            if (target != application.getStatus()) {
                if (!application.getStatus().canTransitionTo(target)) {
                    throw BusinessException.conflict("ILLEGAL_TRANSITION",
                            "申请当前状态为 " + application.getStatus() + "，不允许流转到 " + target);
                }
                application.changeStatus(target);
            }
        }
        application.update(command.resumeId(), command.expectedSalary(), command.notes());
        applications.save(application);
        return ApplicationView.of(application);
    }

    /**
     * 删除级联：解除面试关联（失败阻止删除，可重试）→ 软删轮次 → 软删 Offer → 软删申请。
     */
    @Transactional
    public void delete(String userId, String applicationId) {
        Application application = requireOwned(userId, applicationId);
        interviewLinkClient.detachApplication(new InterviewLinkClient.DetachCommand(applicationId));
        rounds.findByApplicationIdAndDeletedFalse(applicationId)
                .forEach(round -> {
                    round.softDelete();
                    rounds.save(round);
                });
        offers.findByApplicationIdAndDeletedFalse(applicationId)
                .forEach(offer -> {
                    offer.softDelete();
                    offers.save(offer);
                });
        application.softDelete();
        applications.save(application);
    }

    /** Task 12 的 accept 流程复用：terminal 校验在调用方。 */
    @Transactional(readOnly = true)
    public Application requireOwned(String userId, String applicationId) {
        return applications.findByIdAndUserIdAndDeletedFalse(applicationId, userId)
                .orElseThrow(() -> BusinessException.notFound("APPLICATION_NOT_FOUND", "申请不存在"));
    }
}
```

> 越权/不存在统一 404：`requireOwned` 用 `findByIdAndUserIdAndDeletedFalse`，访问他人或已删申请一律 `APPLICATION_NOT_FOUND`。

- [ ] **Step 5: 实现 ApplicationController**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/ApplicationController.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationUpdateCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationView;
import com.aiinterview.v2.career.service.ApplicationService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/applications")
public class ApplicationController {

    private final ApplicationService applicationService;

    public ApplicationController(ApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @GetMapping
    public ApiResponse<List<ApplicationView>> list() {
        return ApiResponse.ok(applicationService.list(UserContext.requireUserId()));
    }

    @PostMapping
    public ApiResponse<ApplicationView> create(@Valid @RequestBody ApplicationCommand command) {
        return ApiResponse.ok(applicationService.create(UserContext.requireUserId(), command));
    }

    @GetMapping("/{id}")
    public ApiResponse<ApplicationView> get(@PathVariable String id) {
        return ApiResponse.ok(applicationService.get(UserContext.requireUserId(), id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<ApplicationView> update(@PathVariable String id,
                                               @RequestBody ApplicationUpdateCommand command) {
        return ApiResponse.ok(applicationService.update(UserContext.requireUserId(), id, command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        applicationService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    // POST /{id}/rounds 在 Task 11 追加；POST /{id}/offers 在 Task 12 追加
}
```

- [ ] **Step 6: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl career-service test`（cwd: `springcloud-v2`）
Expected: 全部通过（含 ApplicationServiceTest 6 用例）。

- [ ] **Step 7: 提交**

```powershell
git add springcloud-v2/services/career-service; git commit -m "feat(career): 申请 CRUD 状态机校验与删除级联"
```

---

### Task 11: career-service InterviewRound + 轮次前情提纲

**Files:**
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/RoundDtos.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/RoundService.java`
- Modify: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/ApplicationController.java`（追加 rounds 子路径端点）
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/RoundController.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/RoundServiceTest.java`

**Interfaces:**
- Consumes: Task 6 `InterviewRound`/`RoundStatus`、Task 10 `ApplicationService.requireOwned`、Task 7 `PositionService`（取 JD 分析）、Task 9 `ResumeService.profileNode`、Task 8 `CareerAiGateway`（无配额 key）。
- Produces（跨计划合同）:
  - REST：`POST /api/v2/career/applications/{id}/rounds`、`GET/PATCH/DELETE /api/v2/career/applications/{id}/rounds/{roundId}`、`POST /api/v2/career/rounds/{roundId}/briefing`（query param `requestId` 可选）。
  - DTO：`RoundView{id,applicationId,roundType,scheduledAt,locationOrLink,status,briefing(JSON对象或null),notes}`、`RoundCommand{roundType?,scheduledAt?,locationOrLink?,notes?}`、`RoundUpdateCommand{roundType?,scheduledAt?,locationOrLink?,notes?,status?}`。
  - 状态机：非 PLANNED 轮次流转 409 `ILLEGAL_TRANSITION`；briefing 调 `RoundBriefingAgent`（计划② `/internal/ai/career/round-briefing`），data `{"generated":bool,"briefing":...}`；轮次删除为软删。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/RoundServiceTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.RoundDtos.RoundCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundUpdateCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundView;
import com.aiinterview.v2.career.entity.InterviewRound;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoundServiceTest {

    private static final String USER_ID = "u-1";

    private InterviewRoundRepository rounds;
    private ApplicationService applicationService;
    private PositionService positionService;
    private ResumeService resumeService;
    private CompanyService companyService;
    private com.aiinterview.v2.common.feign.client.AiCareerClient aiCareerClient;
    private CareerAiGateway aiGateway;
    private RoundService roundService;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        rounds = mock(InterviewRoundRepository.class);
        applicationService = mock(ApplicationService.class);
        positionService = mock(PositionService.class);
        resumeService = mock(ResumeService.class);
        companyService = mock(CompanyService.class);
        aiCareerClient = mock(com.aiinterview.v2.common.feign.client.AiCareerClient.class);
        aiGateway = mock(CareerAiGateway.class);
        roundService = new RoundService(rounds, applicationService, positionService,
                resumeService, companyService, aiGateway, aiCareerClient, mapper);
    }

    @Test
    void 创建轮次默认PLANNED() {
        when(rounds.save(any())).thenAnswer(inv -> inv.getArgument(0));

        RoundView view = roundService.create(USER_ID, "a-1", new RoundCommand(
                "TECH1", Instant.parse("2026-12-20T10:00:00Z"), "线上会议", "重点准备项目"));

        assertThat(view.status()).isEqualTo("PLANNED");
        assertThat(view.roundType()).isEqualTo("TECH1");
    }

    @Test
    void 完成后再次流转返回409() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        round.changeStatus(com.aiinterview.v2.career.entity.RoundStatus.COMPLETED);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));

        assertThatThrownBy(() -> roundService.update(USER_ID, "a-1", "r-1",
                new RoundUpdateCommand(null, null, null, null, "CANCELLED")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("ILLEGAL_TRANSITION");
                });
    }

    @Test
    void briefing生成成功落库() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));
        when(rounds.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(true,
                        mapper.createObjectNode().put("topics", "自我介绍"), null));

        Map<String, Object> result = roundService.briefing(USER_ID, "a-1", "r-1", "rid-1");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        assertThat(round.getBriefingJson()).contains("自我介绍");
    }

    @Test
    void briefing失败不落库不抛5xx() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(false, null, "AI 服务暂不可用，可稍后重试"));

        Map<String, Object> result = roundService.briefing(USER_ID, "a-1", "r-1", null);

        assertThat(result.get("generated")).isEqualTo(Boolean.FALSE);
        assertThat(round.getBriefingJson()).isNull();
    }

    @Test
    void 删除为软删() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));

        roundService.delete(USER_ID, "a-1", "r-1");

        assertThat(round.isDeleted()).isTrue();
        verify(rounds).save(round);
    }

    @Test
    void 越权轮次返回404() {
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-9", "a-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> roundService.get(USER_ID, "a-1", "r-9"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("ROUND_NOT_FOUND"));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest=RoundServiceTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 RoundService/RoundDtos`。

- [ ] **Step 3: 实现 DTO 与 Service**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/RoundDtos.java`：

```java
package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.InterviewRound;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** 轮次请求/视图契约。 */
public final class RoundDtos {

    private RoundDtos() {
    }

    public record RoundCommand(String roundType, Instant scheduledAt, String locationOrLink, String notes) {
    }

    public record RoundUpdateCommand(String roundType, Instant scheduledAt,
                                     String locationOrLink, String notes, String status) {
    }

    public record RoundView(String id, String applicationId, String roundType, Instant scheduledAt,
                            String locationOrLink, String status, JsonNode briefing, String notes) {

        public static RoundView of(InterviewRound round, JsonNode briefing) {
            return new RoundView(round.getId(), round.getApplicationId(), round.getRoundType(),
                    round.getScheduledAt(), round.getLocationOrLink(), round.getStatus().name(),
                    briefing, round.getNotes());
        }
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/RoundService.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.RoundDtos.RoundCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundUpdateCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.InterviewRound;
import com.aiinterview.v2.career.entity.RoundStatus;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.BriefingCommand;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 轮次日程与 AI 前情提纲（briefing 不扣配额，仅 requestId 幂等）。
 */
@Service
public class RoundService {

    private final InterviewRoundRepository rounds;
    private final ApplicationService applicationService;
    private final PositionService positionService;
    private final ResumeService resumeService;
    private final CompanyService companyService;
    private final CareerAiGateway aiGateway;
    private final AiCareerClient aiCareerClient;
    private final ObjectMapper objectMapper;

    public RoundService(InterviewRoundRepository rounds, ApplicationService applicationService,
                        PositionService positionService, ResumeService resumeService,
                        CompanyService companyService, CareerAiGateway aiGateway,
                        AiCareerClient aiCareerClient, ObjectMapper objectMapper) {
        this.rounds = rounds;
        this.applicationService = applicationService;
        this.positionService = positionService;
        this.resumeService = resumeService;
        this.companyService = companyService;
        this.aiGateway = aiGateway;
        this.aiCareerClient = aiCareerClient;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<RoundView> list(String userId, String applicationId) {
        applicationService.requireOwned(userId, applicationId);
        return rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc(applicationId).stream()
                .map(round -> RoundView.of(round, parseOrNull(round.getBriefingJson()))).toList();
    }

    @Transactional(readOnly = true)
    public RoundView get(String userId, String applicationId, String roundId) {
        applicationService.requireOwned(userId, applicationId);
        InterviewRound round = requireOwned(applicationId, roundId);
        return RoundView.of(round, parseOrNull(round.getBriefingJson()));
    }

    @Transactional
    public RoundView create(String userId, String applicationId, RoundCommand command) {
        applicationService.requireOwned(userId, applicationId);
        InterviewRound round = InterviewRound.create(UUID.randomUUID().toString(), applicationId,
                command.roundType(), command.scheduledAt(), command.locationOrLink(), command.notes());
        return RoundView.of(rounds.save(round), null);
    }

    @Transactional
    public RoundView update(String userId, String applicationId, String roundId, RoundUpdateCommand command) {
        InterviewRound round = requireOwned(applicationId, roundId);
        if (command.status() != null && !command.status().isBlank()) {
            RoundStatus target;
            try {
                target = RoundStatus.valueOf(command.status().trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw BusinessException.badRequest("INVALID_STATUS", "非法的轮次状态：" + command.status());
            }
            if (target != round.getStatus()) {
                if (!round.getStatus().canTransitionTo(target)) {
                    throw BusinessException.conflict("ILLEGAL_TRANSITION",
                            "轮次当前状态为 " + round.getStatus() + "，不允许流转到 " + target);
                }
                round.changeStatus(target);
            }
        }
        round.update(command.roundType(), command.scheduledAt(), command.locationOrLink(), command.notes());
        return RoundView.of(round, parseOrNull(round.getBriefingJson()));
    }

    @Transactional
    public void delete(String userId, String applicationId, String roundId) {
        InterviewRound round = requireOwned(applicationId, roundId);
        round.softDelete();
        rounds.save(round);
    }

    /**
     * 生成前情提纲：JD 分析 + 简历档案 + 前几轮复盘摘要 + 公司信息喂给 RoundBriefingAgent。
     * AI 失败返回 generated=false，briefingJson 保持空（可重试）。
     */
    @Transactional
    public Map<String, Object> briefing(String userId, String applicationId, String roundId, String requestId) {
        InterviewRound round = requireOwned(applicationId, roundId);
        if (round.getStatus() == RoundStatus.CANCELLED) {
            throw BusinessException.conflict("ILLEGAL_TRANSITION", "轮次已取消，无法生成提纲");
        }
        Application application = applicationService.requireOwned(userId, applicationId);
        JsonNode positionAnalysis = positionService.analysisNode(userId, application.getPositionId());
        JsonNode resumeProfile = application.getResumeId() == null
                ? null : resumeService.profileNode(userId, application.getResumeId());
        JsonNode companyInfo = companyService.infoNode(userId, application.getCompanyId());

        CareerAiGateway.AiCallResult result = aiGateway.call(userId, null, "round-briefing", roundId,
                requestId, "轮次前情提纲",
                () -> aiCareerClient.roundBriefing(new BriefingCommand(userId, roundId,
                        positionAnalysis, resumeProfile, List.of(), companyInfo)).data());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", result.generated());
        if (result.generated() && result.payload() != null && !result.payload().isNull()) {
            try {
                round.attachBriefing(objectMapper.writeValueAsString(result.payload()));
                rounds.save(round);
                body.put("briefing", result.payload());
            } catch (Exception e) {
                body.put("generated", false);
                body.put("error", "提纲序列化失败：" + e.getMessage());
            }
        } else {
            body.put("briefing", null);
            body.put("error", result.error() == null ? "AI 服务暂不可用，可稍后重试" : result.error());
        }
        return body;
    }

    private JsonNode parseOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private InterviewRound requireOwned(String applicationId, String roundId) {
        return rounds.findByIdAndApplicationIdAndDeletedFalse(roundId, applicationId)
                .orElseThrow(() -> BusinessException.notFound("ROUND_NOT_FOUND", "轮次不存在"));
    }
}
```

同时为支撑 briefing 输入，给 `CompanyService` 与 `PositionService` 各补一个只读方法（在本 Task 一并落地）：

```java
    // CompanyService 追加：内部组装公司信息用
    @Transactional(readOnly = true)
    public com.fasterxml.jackson.databind.JsonNode infoNode(String userId, String companyId) {
        if (companyId == null || companyId.isBlank()) {
            return null;
        }
        Company company = requireOwned(userId, companyId);
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                    "{\"name\":\"" + company.getName().replace("\"", "") + "\",\"industry\":\""
                            + company.getIndustry().replace("\"", "") + "\"}");
        } catch (Exception e) {
            return null;
        }
    }
```

```java
    // PositionService 追加：AI 输入用 JD 分析节点（可空）
    @Transactional(readOnly = true)
    public com.fasterxml.jackson.databind.JsonNode analysisNode(String userId, String positionId) {
        return parseOrNull(requireOwned(userId, positionId).getAnalysisJson());
    }
```

- [ ] **Step 4: 实现 Controller（轮子资源 + 申请子路径）**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/RoundController.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.RoundDtos.RoundView;
import com.aiinterview.v2.career.service.RoundService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/rounds")
public class RoundController {

    private final RoundService roundService;

    public RoundController(RoundService roundService) {
        this.roundService = roundService;
    }

    /** 轮次前情提纲（AI，requestId 幂等）。 */
    @PostMapping("/{roundId}/briefing")
    public ApiResponse<Map<String, Object>> briefing(@PathVariable String roundId,
                                                     @RequestParam("applicationId") String applicationId,
                                                     @RequestParam(value = "requestId", required = false) String requestId) {
        return ApiResponse.ok(roundService.briefing(UserContext.requireUserId(), applicationId, roundId, requestId));
    }
}
```

修改 `ApplicationController.java`：构造器追加 `RoundService roundService` 字段与注入，并在 `delete` 方法之后追加：

```java
    private final RoundService roundService;

    // 构造器签名变为：
    // public ApplicationController(ApplicationService applicationService, RoundService roundService) {
    //     this.applicationService = applicationService;
    //     this.roundService = roundService;
    // }

    @PostMapping("/{id}/rounds")
    public ApiResponse<RoundView> createRound(@PathVariable String id,
                                              @RequestBody com.aiinterview.v2.career.dto.RoundDtos.RoundCommand command) {
        return ApiResponse.ok(roundService.create(UserContext.requireUserId(), id, command));
    }

    @GetMapping("/{id}/rounds")
    public ApiResponse<List<RoundView>> listRounds(@PathVariable String id) {
        return ApiResponse.ok(roundService.list(UserContext.requireUserId(), id));
    }

    @GetMapping("/{id}/rounds/{roundId}")
    public ApiResponse<RoundView> getRound(@PathVariable String id, @PathVariable String roundId) {
        return ApiResponse.ok(roundService.get(UserContext.requireUserId(), id, roundId));
    }

    @PatchMapping("/{id}/rounds/{roundId}")
    public ApiResponse<RoundView> updateRound(@PathVariable String id, @PathVariable String roundId,
                                              @RequestBody com.aiinterview.v2.career.dto.RoundDtos.RoundUpdateCommand command) {
        return ApiResponse.ok(roundService.update(UserContext.requireUserId(), id, roundId, command));
    }

    @DeleteMapping("/{id}/rounds/{roundId}")
    public ApiResponse<Map<String, Object>> deleteRound(@PathVariable String id, @PathVariable String roundId) {
        roundService.delete(UserContext.requireUserId(), id, roundId);
        return ApiResponse.ok(Map.of("ok", true));
    }
```

> 注：`RoundController.briefing` 路径 `POST /rounds/{roundId}/briefing?applicationId=...` 与规格清单一致（roundId 全局唯一，applicationId 作为归属校验参数传入）。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl career-service test`（cwd: `springcloud-v2`）
Expected: 全部通过（含 RoundServiceTest 6 用例）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/career-service; git commit -m "feat(career): 轮次日程管理与 AI 前情提纲"
```

---

### Task 12: career-service Offer（CRUD/对比/接受）

**Files:**
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/OfferDtos.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/OfferService.java`
- Modify: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/ApplicationController.java`（追加 `POST /{id}/offers`）
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/OfferController.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/OfferServiceTest.java`

**Interfaces:**
- Consumes: Task 6 `Offer`/`OfferStatus`、Task 10 `ApplicationService`、Task 8 `CareerAiGateway`（`offerCompare` key）、Task 2 `AiCareerClient.compareOffers`。
- Produces（跨计划合同）:
  - REST：`POST /api/v2/career/applications/{id}/offers`、`GET/PATCH /api/v2/career/offers/{id}`、`POST /api/v2/career/offers/compare`（body `{offerIds:[...], preference?, requestId?}`，扣 `offerCompare` 配额，对比结果**不落库**直接返回）、`POST /api/v2/career/offers/{id}/accept`（query param `requestId` 可选）。
  - DTO：`OfferView{id,applicationId,baseSalary,bonus,equity,benefits,location,receivedAt,deadlineAt,status}`、`OfferCommand{baseSalary?,bonus?,equity?,benefits?,location?,receivedAt?,deadlineAt?}`、`OfferUpdateCommand{baseSalary?,bonus?,equity?,benefits?,location?,deadlineAt?,status?}`。
  - accept 流程：`RECEIVED→ACCEPTED`（OfferStatus 校验，非法 409 `ILLEGAL_TRANSITION`）→ 申请若非 terminal 直接置 `ACCEPTED`（主链跳级规则保证合法）→ 经 `OnboardingPlanService.generate` 生成入职计划（Task 13 实现；本 Task 先以接口占位——`OfferService` 构造器注入 `OnboardingPlanService`，Task 13 提供实现类后即闭环）→ data `{"offer":OfferView,"onboardingPlanGenerated":bool,"onboardingPlanError":string|null}`。
  - 越权：offer 必须通过 `applicationId + offerId` 双键校验归属；compare 中任一 offer 不属于用户则 404 `OFFER_NOT_FOUND`。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/OfferServiceTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.OfferDtos.OfferCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.OfferStatus;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferServiceTest {

    private static final String USER_ID = "u-1";

    private OfferRepository offers;
    private ApplicationRepository applications;
    private ApplicationService applicationService;
    private OnboardingPlanService onboardingPlanService;
    private CareerAiGateway aiGateway;
    private AiCareerClient aiCareerClient;
    private OfferService offerService;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        offers = mock(OfferRepository.class);
        applications = mock(ApplicationRepository.class);
        applicationService = mock(ApplicationService.class);
        onboardingPlanService = mock(OnboardingPlanService.class);
        aiGateway = mock(CareerAiGateway.class);
        aiCareerClient = mock(AiCareerClient.class);
        offerService = new OfferService(offers, applicationService, onboardingPlanService,
                aiGateway, aiCareerClient, mapper);
    }

    @Test
    void 创建offer挂到申请() {
        when(offers.save(any())).thenAnswer(inv -> inv.getArgument(0));

        OfferView view = offerService.create(USER_ID, "a-1", new OfferCommand(
                "30k", "年终 3 个月", "期权 0.1%", "五险一金", "上海", null, null));

        assertThat(view.status()).isEqualTo("RECEIVED");
        assertThat(view.applicationId()).isEqualTo("a-1");
    }

    @Test
    void 非RECEIVED状态accept返回409() {
        Offer offer = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        offer.changeStatus(OfferStatus.DECLINED);
        when(offers.findByIdAndApplicationIdAndDeletedFalse("o-1", "a-1")).thenReturn(Optional.of(offer));

        assertThatThrownBy(() -> offerService.accept(USER_ID, "a-1", "o-1", null))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("ILLEGAL_TRANSITION");
                });
    }

    @Test
    void accept后申请置ACCEPTED并生成入职计划() {
        Offer offer = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        application.changeStatus(com.aiinterview.v2.career.entity.ApplicationStatus.OFFER);
        when(offers.findByIdAndApplicationIdAndDeletedFalse("o-1", "a-1")).thenReturn(Optional.of(offer));
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(application);
        when(onboardingPlanService.generate(USER_ID, "a-1", "o-1"))
                .thenReturn(Map.of("generated", true));

        Map<String, Object> result = offerService.accept(USER_ID, "a-1", "o-1", null);

        assertThat(offer.getStatus()).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(application.getStatus()).isEqualTo(com.aiinterview.v2.career.entity.ApplicationStatus.ACCEPTED);
        assertThat(result.get("onboardingPlanGenerated")).isEqualTo(Boolean.TRUE);
        verify(offers).save(offer);
        verify(applications).save(application);
    }

    @Test
    void compare越权offer返回404() {
        Offer mine = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        when(offers.findById("o-1")).thenReturn(Optional.of(mine));
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(
                Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null));
        when(offers.findById("o-other")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> offerService.compare(USER_ID, List.of("o-1", "o-other"), null, "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("OFFER_NOT_FOUND");
                });
    }

    @Test
    void compare成功调用AI并扣配额() throws Exception {
        Offer offer = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        when(offers.findById("o-1")).thenReturn(Optional.of(offer));
        when(applicationService.requireOwned(eq(USER_ID), anyString())).thenReturn(
                Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(true,
                        mapper.createObjectNode().put("verdict", "o-1"), null));
        when(aiCareerClient.compareOffers(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode()));

        Map<String, Object> result = offerService.compare(USER_ID, List.of("o-1"), null, "rid-9");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        verify(aiGateway).call(eq(USER_ID), eq(com.aiinterview.v2.common.quota.QuotaKeys.OFFER_COMPARE),
                eq("offer-compare"), anyString(), eq("rid-9"), anyString(), any());
    }

    @Test
    void 计划配额不足不影响accept本身() {
        Offer offer = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        application.changeStatus(com.aiinterview.v2.career.entity.ApplicationStatus.OFFER);
        when(offers.findByIdAndApplicationIdAndDeletedFalse("o-1", "a-1")).thenReturn(Optional.of(offer));
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(application);
        when(onboardingPlanService.generate(USER_ID, "a-1", "o-1"))
                .thenThrow(BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足"));

        Map<String, Object> result = offerService.accept(USER_ID, "a-1", "o-1", null);

        // offer 与申请状态流转成功（accept 本身不扣费）；计划生成失败仅体现在返回体
        assertThat(offer.getStatus()).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(result.get("onboardingPlanGenerated")).isEqualTo(Boolean.FALSE);
        assertThat(result.get("onboardingPlanError")).isEqualTo("可用额度不足");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest=OfferServiceTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 OfferService/OnboardingPlanService/OfferDtos`。

- [ ] **Step 3: 实现 DTO 与 Service**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/OfferDtos.java`：

```java
package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.Offer;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/** Offer 请求/视图契约。 */
public final class OfferDtos {

    private OfferDtos() {
    }

    public record OfferCommand(String baseSalary, String bonus, String equity, String benefits,
                               String location, Instant receivedAt, Instant deadlineAt) {
    }

    public record OfferUpdateCommand(String baseSalary, String bonus, String equity, String benefits,
                                     String location, Instant deadlineAt, String status) {
    }

    /** preference 为用户偏好（首版简单表单，如 {"priority":"薪资","notes":"..."}）。 */
    public record OfferCompareCommand(List<String> offerIds, JsonNode preference) {
    }

    public record OfferView(String id, String applicationId, String baseSalary, String bonus,
                            String equity, String benefits, String location,
                            Instant receivedAt, Instant deadlineAt, String status) {

        public static OfferView of(Offer offer) {
            return new OfferView(offer.getId(), offer.getApplicationId(), offer.getBaseSalary(),
                    offer.getBonus(), offer.getEquity(), offer.getBenefits(), offer.getLocation(),
                    offer.getReceivedAt(), offer.getDeadlineAt(), offer.getStatus().name());
        }
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/OfferService.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.OfferDtos.OfferCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferCompareCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferUpdateCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.OfferStatus;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.OfferCompareCommand;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Offer 录入/流转/对比/接受；accept 联动申请置 ACCEPTED 并触发生成入职计划。
 */
@Service
public class OfferService {

    private final OfferRepository offers;
    private final ApplicationService applicationService;
    private final OnboardingPlanService onboardingPlanService;
    private final CareerAiGateway aiGateway;
    private final AiCareerClient aiCareerClient;
    private final ObjectMapper objectMapper;

    public OfferService(OfferRepository offers, ApplicationService applicationService,
                        OnboardingPlanService onboardingPlanService, CareerAiGateway aiGateway,
                        AiCareerClient aiCareerClient, ObjectMapper objectMapper) {
        this.offers = offers;
        this.applicationService = applicationService;
        this.onboardingPlanService = onboardingPlanService;
        this.aiGateway = aiGateway;
        this.aiCareerClient = aiCareerClient;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<OfferView> list(String userId, String applicationId) {
        applicationService.requireOwned(userId, applicationId);
        return offers.findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc(applicationId).stream()
                .map(OfferView::of).toList();
    }

    @Transactional(readOnly = true)
    public OfferView get(String userId, String applicationId, String offerId) {
        return OfferView.of(requireOwned(applicationId, offerId));
    }

    @Transactional
    public OfferView create(String userId, String applicationId, OfferCommand command) {
        applicationService.requireOwned(userId, applicationId);
        Offer offer = Offer.create(UUID.randomUUID().toString(), applicationId, command.baseSalary(),
                command.bonus(), command.equity(), command.benefits(), command.location(),
                command.receivedAt(), command.deadlineAt());
        return OfferView.of(offers.save(offer));
    }

    @Transactional
    public OfferView update(String userId, String applicationId, String offerId, OfferUpdateCommand command) {
        Offer offer = requireOwned(applicationId, offerId);
        if (command.status() != null && !command.status().isBlank()) {
            OfferStatus target;
            try {
                target = OfferStatus.valueOf(command.status().trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw BusinessException.badRequest("INVALID_STATUS", "非法的 Offer 状态：" + command.status());
            }
            if (target != offer.getStatus()) {
                if (!offer.getStatus().canTransitionTo(target)) {
                    throw BusinessException.conflict("ILLEGAL_TRANSITION",
                            "Offer 当前状态为 " + offer.getStatus() + "，不允许流转到 " + target);
                }
                offer.changeStatus(target);
            }
        }
        offer.update(command.baseSalary(), command.bonus(), command.equity(), command.benefits(),
                command.location(), command.deadlineAt());
        return OfferView.of(offer);
    }

    /**
     * 多 Offer 对比（AI，扣 offerCompare 配额）；对比结果不落库，直接返回给前端展示。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> compare(String userId, List<String> offerIds,
                                       JsonNode preference, String requestId) {
        if (offerIds == null || offerIds.size() < 2) {
            throw BusinessException.badRequest("OFFER_IDS_REQUIRED", "请至少选择两个 Offer 进行对比");
        }
        List<JsonNode> payloads = new ArrayList<>();
        for (String offerId : offerIds) {
            Offer offer = offers.findById(offerId)
                    .orElseThrow(() -> BusinessException.notFound("OFFER_NOT_FOUND", "Offer 不存在"));
            applicationService.requireOwned(userId, offer.getApplicationId());
            payloads.add(objectMapper.valueToTree(OfferView.of(offer)));
        }
        CareerAiGateway.AiCallResult result = aiGateway.call(userId, QuotaKeys.OFFER_COMPARE,
                "offer-compare", String.join(",", offerIds), requestId, "多 Offer 对比",
                () -> aiCareerClient.compareOffers(new OfferCompareCommand(userId, payloads, preference)).data());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", result.generated());
        body.put("analysis", result.payload());
        body.put("error", result.error());
        return body;
    }

    /**
     * 接受 Offer：Offer 状态流转 → 申请置 ACCEPTED（非 terminal 时）→ 生成入职计划。
     * accept 本身不扣配额；计划生成的配额/失败处理在 OnboardingPlanService.generate。
     */
    @Transactional
    public Map<String, Object> accept(String userId, String applicationId, String offerId, String requestId) {
        Offer offer = requireOwned(applicationId, offerId);
        if (!offer.getStatus().canTransitionTo(OfferStatus.ACCEPTED)) {
            throw BusinessException.conflict("ILLEGAL_TRANSITION",
                    "Offer 当前状态为 " + offer.getStatus() + "，不允许接受");
        }
        offer.changeStatus(OfferStatus.ACCEPTED);
        offers.save(offer);
        Application application = applicationService.requireOwned(userId, applicationId);
        if (!application.getStatus().isTerminal()) {
            application.changeStatus(ApplicationStatus.ACCEPTED);
            applicationService.save(application);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("offer", OfferView.of(offer));
        try {
            Map<String, Object> planResult = onboardingPlanService.generate(userId, applicationId, offerId);
            body.put("onboardingPlanGenerated", Boolean.TRUE.equals(planResult.get("generated")));
            body.put("onboardingPlan", planResult.get("plan"));
            body.put("onboardingPlanError", planResult.get("error"));
        } catch (BusinessException e) {
            body.put("onboardingPlanGenerated", false);
            body.put("onboardingPlan", null);
            body.put("onboardingPlanError", e.getMessage());
        }
        return body;
    }

    @Transactional(readOnly = true)
    public Offer requireOwned(String applicationId, String offerId) {
        return offers.findByIdAndApplicationIdAndDeletedFalse(offerId, applicationId)
                .orElseThrow(() -> BusinessException.notFound("OFFER_NOT_FOUND", "Offer 不存在"));
    }
}
```

> `ApplicationService` 需补一个包内可复用的落库方法（`update`/`delete` 已内联 save，accept 需要独立 save）：

```java
    // ApplicationService 追加
    @Transactional
    public Application save(Application application) {
        applications.save(application);
        return application;
    }
```

- [ ] **Step 4: 实现 OfferController 与 ApplicationController 追加**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/OfferController.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.OfferDtos.OfferCompareCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferUpdateCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferView;
import com.aiinterview.v2.career.service.OfferService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/offers")
public class OfferController {

    private final OfferService offerService;

    public OfferController(OfferService offerService) {
        this.offerService = offerService;
    }

    @GetMapping("/{id}")
    public ApiResponse<OfferView> get(@PathVariable String id,
                                      @RequestParam("applicationId") String applicationId) {
        return ApiResponse.ok(offerService.get(UserContext.requireUserId(), applicationId, id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<OfferView> update(@PathVariable String id,
                                         @RequestParam("applicationId") String applicationId,
                                         @RequestBody OfferUpdateCommand command) {
        return ApiResponse.ok(offerService.update(UserContext.requireUserId(), applicationId, id, command));
    }

    /** 多 Offer 对比（AI，扣 offerCompare 配额）。 */
    @PostMapping("/compare")
    public ApiResponse<Map<String, Object>> compare(@RequestBody OfferCompareCommand command,
                                                    @RequestParam(value = "requestId", required = false) String requestId) {
        return ApiResponse.ok(offerService.compare(UserContext.requireUserId(),
                command.offerIds(), command.preference(), requestId));
    }

    /** 接受 Offer（联动申请置 ACCEPTED 并生成入职计划）。 */
    @PostMapping("/{id}/accept")
    public ApiResponse<Map<String, Object>> accept(@PathVariable String id,
                                                   @RequestParam("applicationId") String applicationId,
                                                   @RequestParam(value = "requestId", required = false) String requestId) {
        return ApiResponse.ok(offerService.accept(UserContext.requireUserId(), applicationId, id, requestId));
    }
}
```

修改 `ApplicationController.java`：追加 `OfferService` 注入（构造器再增一参）与端点：

```java
    private final OfferService offerService;

    // 构造器签名变为：
    // public ApplicationController(ApplicationService applicationService, RoundService roundService,
    //                              OfferService offerService) { ... }

    @PostMapping("/{id}/offers")
    public ApiResponse<OfferView> createOffer(@PathVariable String id,
                                              @RequestBody com.aiinterview.v2.career.dto.OfferDtos.OfferCommand command) {
        return ApiResponse.ok(offerService.create(UserContext.requireUserId(), id, command));
    }

    @GetMapping("/{id}/offers")
    public ApiResponse<List<OfferView>> listOffers(@PathVariable String id) {
        return ApiResponse.ok(offerService.list(UserContext.requireUserId(), id));
    }
```

> `GET/PATCH /offers/{id}` 与 `POST /offers/{id}/accept` 需要定位所属申请：以 `applicationId` 作为 query param（前端从看板上下文携带），服务端双键校验归属。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl career-service test`（cwd: `springcloud-v2`）
Expected: 全部通过（含 OfferServiceTest 6 用例）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/career-service; git commit -m "feat(career): Offer 录入流转对比与接受联动"
```

---

### Task 13: career-service OnboardingPlan（生成/查询/编辑）

**Files:**
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/OnboardingPlanDtos.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/OnboardingPlanService.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/OnboardingPlanController.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/OnboardingPlanServiceTest.java`

**Interfaces:**
- Consumes: Task 6 `OnboardingPlan`/Repository、Task 10 `ApplicationService.requireOwned`、Task 8 `CareerAiGateway`（`onboardingPlan` key）、Task 2 `AiCareerClient.onboardingPlan`、Task 7 `PositionService.analysisNode`。
- Produces（跨计划合同）:
  - REST：`GET /api/v2/career/onboarding-plans/{applicationId}`（无计划时 data=null）、`PATCH /api/v2/career/onboarding-plans/{applicationId}`（body `{checklist?, goals?}`，人工编辑覆盖，不改 generatedAt）。
  - DTO：`OnboardingPlanView{id,applicationId,checklist(JSON),goals(JSON),generatedAt,updatedAt}`。
  - `OnboardingPlanService.generate(String userId, String applicationId, String offerId) -> Map<String,Object>`（键 `generated/plan/error`，Task 12 accept 消费）：幂等——已存在计划时直接返回（不重复扣配额，`operationId = career:onboarding-plan:{applicationId}:{requestId}`，requestId 缺省取 `existing` 再生成需显式 requestId）；AI 失败返回 `generated=false` 并退款；offer 数据经 `offerRepository.findById` 组装。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/service/OnboardingPlanServiceTest.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.OnboardingPlan;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.career.repository.OnboardingPlanRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OnboardingPlanServiceTest {

    private static final String USER_ID = "u-1";

    private OnboardingPlanRepository plans;
    private OfferRepository offers;
    private ApplicationService applicationService;
    private PositionService positionService;
    private CareerAiGateway aiGateway;
    private com.aiinterview.v2.common.feign.client.AiCareerClient aiCareerClient;
    private OnboardingPlanService planService;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        plans = mock(OnboardingPlanRepository.class);
        offers = mock(OfferRepository.class);
        applicationService = mock(ApplicationService.class);
        positionService = mock(PositionService.class);
        aiGateway = mock(CareerAiGateway.class);
        aiCareerClient = mock(com.aiinterview.v2.common.feign.client.AiCareerClient.class);
        planService = new OnboardingPlanService(plans, offers, applicationService,
                positionService, aiGateway, aiCareerClient, mapper);
    }

    @Test
    void 已存在计划时幂等返回不扣配额() {
        OnboardingPlan existing = OnboardingPlan.create("op-1", "a-1", "[\"办入职\"]", "{\"day30\":[]}");
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.of(existing));

        Map<String, Object> result = planService.generate(USER_ID, "a-1", "o-1");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        verify(aiGateway, org.mockito.Mockito.never())
                .call(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void generate成功落库() {
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.empty());
        when(offers.findById("o-1")).thenReturn(Optional.of(
                Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null)));
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(
                Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(true,
                        mapper.createObjectNode().put("checklist", "办工牌"), null));
        when(plans.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> result = planService.generate(USER_ID, "a-1", "o-1");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        assertThat(((OnboardingPlanView) result.get("plan")).checklist().at("/checklist").asText())
                .isEqualTo("办工牌");
        verify(plans).save(any(OnboardingPlan.class));
    }

    @Test
    void AI失败返回generatedFalse() {
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.empty());
        when(offers.findById("o-1")).thenReturn(Optional.of(
                Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null)));
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(
                Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(false, null, "AI 服务暂不可用，可稍后重试"));

        Map<String, Object> result = planService.generate(USER_ID, "a-1", "o-1");

        assertThat(result.get("generated")).isEqualTo(Boolean.FALSE);
        assertThat(result.get("error")).isEqualTo("AI 服务暂不可用，可稍后重试");
        verify(plans, org.mockito.Mockito.never()).save(any(OnboardingPlan.class));
    }

    @Test
    void get无计划时返回null() {
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.empty());

        assertThat(planService.get(USER_ID, "a-1")).isNull();
    }

    @Test
    void patch人工编辑覆盖() {
        OnboardingPlan existing = OnboardingPlan.create("op-1", "a-1", "[]", "{}");
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.of(existing));
        when(plans.save(any())).thenAnswer(inv -> inv.getArgument(0));

        OnboardingPlanView view = planService.update(USER_ID, "a-1",
                new com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanUpdateCommand(
                        mapper.createArrayNode().add("完成入职培训"), mapper.createObjectNode()));

        assertThat(view.checklist().at("/0").asText()).isEqualTo("完成入职培训");
    }

    @Test
    void 申请不存在时404() {
        when(plans.findByApplicationId("a-404")).thenReturn(Optional.empty());
        when(applicationService.requireOwned(USER_ID, "a-404"))
                .thenThrow(BusinessException.notFound("APPLICATION_NOT_FOUND", "申请不存在"));

        assertThatThrownBy(() -> planService.get(USER_ID, "a-404"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("APPLICATION_NOT_FOUND"));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest=OnboardingPlanServiceTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 OnboardingPlanService/OnboardingPlanDtos`。

- [ ] **Step 3: 实现 DTO 与 Service**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/dto/OnboardingPlanDtos.java`：

```java
package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.OnboardingPlan;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** 入职计划视图与编辑请求。 */
public final class OnboardingPlanDtos {

    private OnboardingPlanDtos() {
    }

    public record OnboardingPlanUpdateCommand(JsonNode checklist, JsonNode goals) {
    }

    public record OnboardingPlanView(String id, String applicationId, JsonNode checklist, JsonNode goals,
                                     Instant generatedAt, Instant updatedAt) {

        public static OnboardingPlanView of(OnboardingPlan plan, JsonNode checklist, JsonNode goals) {
            return new OnboardingPlanView(plan.getId(), plan.getApplicationId(), checklist, goals,
                    plan.getGeneratedAt(), plan.getUpdatedAt());
        }
    }
}
```

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/OnboardingPlanService.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanUpdateCommand;
import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.OnboardingPlan;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.career.repository.OnboardingPlanRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.OnboardingPlanCommand;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 入职计划：accept 触发生成（扣 onboardingPlan 配额、幂等）、查看、人工编辑覆盖。
 */
@Service
public class OnboardingPlanService {

    private final OnboardingPlanRepository plans;
    private final OfferRepository offers;
    private final ApplicationService applicationService;
    private final PositionService positionService;
    private final CareerAiGateway aiGateway;
    private final AiCareerClient aiCareerClient;
    private final ObjectMapper objectMapper;

    public OnboardingPlanService(OnboardingPlanRepository plans, OfferRepository offers,
                                 ApplicationService applicationService, PositionService positionService,
                                 CareerAiGateway aiGateway, AiCareerClient aiCareerClient,
                                 ObjectMapper objectMapper) {
        this.plans = plans;
        this.offers = offers;
        this.applicationService = applicationService;
        this.positionService = positionService;
        this.aiGateway = aiGateway;
        this.aiCareerClient = aiCareerClient;
        this.objectMapper = objectMapper;
    }

    /** accept 联动入口：已存在计划幂等返回（不重复扣配额）。 */
    @Transactional
    public Map<String, Object> generate(String userId, String applicationId, String offerId) {
        Map<String, Object> body = new LinkedHashMap<>();
        OnboardingPlan existing = plans.findByApplicationId(applicationId).orElse(null);
        if (existing != null) {
            body.put("generated", true);
            body.put("plan", toView(existing));
            return body;
        }
        Application application = applicationService.requireOwned(userId, applicationId);
        Offer offer = offers.findById(offerId)
                .orElseThrow(() -> BusinessException.notFound("OFFER_NOT_FOUND", "Offer 不存在"));
        JsonNode positionAnalysis = positionService.analysisNode(userId, application.getPositionId());

        CareerAiGateway.AiCallResult result = aiGateway.call(userId, QuotaKeys.ONBOARDING_PLAN,
                "onboarding-plan", applicationId,
                "plan-" + applicationId, "入职计划生成",
                // operationId 固定为 career:onboarding-plan:{applicationId}：每个申请只可能扣一次计划配额，
                // 首次 AI 失败已退款，重试时 user-service 幂等表命中、不再重复扣费
                () -> aiCareerClient.onboardingPlan(new OnboardingPlanCommand(userId, offerId,
                        objectMapper.valueToTree(com.aiinterview.v2.career.dto.OfferDtos.OfferView.of(offer)),
                        positionAnalysis)).data());

        if (result.generated() && result.payload() != null && !result.payload().isNull()) {
            String checklist = payloadField(result.payload(), "checklist", "[]");
            String goals = payloadField(result.payload(), "goals", "{}");
            OnboardingPlan plan = OnboardingPlan.create(UUID.randomUUID().toString(),
                    applicationId, checklist, goals);
            body.put("generated", true);
            body.put("plan", toView(plans.save(plan)));
        } else {
            body.put("generated", false);
            body.put("plan", null);
            body.put("error", result.error() == null ? "AI 服务暂不可用，可稍后重试" : result.error());
        }
        return body;
    }

    @Transactional(readOnly = true)
    public OnboardingPlanView get(String userId, String applicationId) {
        applicationService.requireOwned(userId, applicationId);
        return plans.findByApplicationId(applicationId).map(this::toView).orElse(null);
    }

    @Transactional
    public OnboardingPlanView update(String userId, String applicationId, OnboardingPlanUpdateCommand command) {
        applicationService.requireOwned(userId, applicationId);
        OnboardingPlan plan = plans.findByApplicationId(applicationId)
                .orElseThrow(() -> BusinessException.notFound("PLAN_NOT_FOUND", "入职计划不存在"));
        try {
            plan.manualEdit(command.checklist() == null ? null : objectMapper.writeValueAsString(command.checklist()),
                    command.goals() == null ? null : objectMapper.writeValueAsString(command.goals()));
        } catch (Exception e) {
            throw BusinessException.badRequest("PLAN_INVALID", "入职计划内容不是合法 JSON");
        }
        return toView(plans.save(plan));
    }

    private OnboardingPlanView toView(OnboardingPlan plan) {
        return OnboardingPlanView.of(plan, parseOrNull(plan.getChecklistJson()), parseOrNull(plan.getGoalsJson()));
    }

    private JsonNode parseOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** AI 产出约定：data 形如 {"checklist":[...],"goals":{...}}，缺省给空结构。 */
    private static String payloadField(JsonNode payload, String field, String fallback) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull() || node.isMissingNode()) {
            return fallback;
        }
        return node.toString();
    }
}
```

- [ ] **Step 4: 实现 OnboardingPlanController**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/OnboardingPlanController.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanUpdateCommand;
import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanView;
import com.aiinterview.v2.career.service.OnboardingPlanService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(ApiPaths.CAREER + "/onboarding-plans")
public class OnboardingPlanController {

    private final OnboardingPlanService planService;

    public OnboardingPlanController(OnboardingPlanService planService) {
        this.planService = planService;
    }

    /** 无计划时 data 为 null（前端展示"接受 Offer 后自动生成"）。 */
    @GetMapping("/{applicationId}")
    public ApiResponse<OnboardingPlanView> get(@PathVariable String applicationId) {
        return ApiResponse.ok(planService.get(UserContext.requireUserId(), applicationId));
    }

    @PatchMapping("/{applicationId}")
    public ApiResponse<OnboardingPlanView> update(@PathVariable String applicationId,
                                                  @RequestBody OnboardingPlanUpdateCommand command) {
        return ApiResponse.ok(planService.update(UserContext.requireUserId(), applicationId, command));
    }
}
```

- [ ] **Step 5: 运行测试确认通过并全量回归**

Run: `mvn -q -f services/pom.xml -pl career-service test`（cwd: `springcloud-v2`）
Expected: 全部通过（含 OnboardingPlanServiceTest 6 用例）。

Run: `npm run java:test`（cwd: `springcloud-v2`）
Expected: 全部 Java 模块测试通过（career-service 32+ 用例、interview/knowledge/user/common 回归无失败）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/career-service; git commit -m "feat(career): 入职计划生成查询与人工编辑"
```

---

### Task 14: career-service 内部接口（智能体工具 + 管道统计）

**Files:**
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/InternalCareerController.java`
- Create: `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/CareerQueryService.java`
- Create: `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/web/InternalCareerControllerTest.java`

**Interfaces:**
- Consumes: Task 7/9/10 的 Service `requireOwned`、Task 6 Repository、`InternalAuthFilter`（自动保护 `/internal/**`）。
- Produces（跨计划合同——Task 2 `CareerInternalClient` 的服务端实现，计划②智能体工具 get_position/get_resume_profile/get_application_status 与 Task 15 admin 消费）:
  - `GET /internal/career/positions/{positionId}?userId=` → data `{"id","userId","companyId","companyName","title","jdText","analysis"(对象或null),"status"}`
  - `GET /internal/career/resumes/{resumeId}/profile?userId=` → data `{"id","userId","version","filename","status","profile"(对象或null)}`
  - `GET /internal/career/applications/{applicationId}/status?userId=` → data `{"id","status","expectedSalary","appliedAt","position":{...},"rounds":[...],"offers":[...]}`（rounds 按 scheduledAt 升序，offers 按 receivedAt 倒序）
  - `GET /internal/career/stats` → data `{"applicationStatusCounts":{"WISHLIST":n,...},"totalApplications","totalPositions","totalResumes","totalRounds","totalOffers"}`
  - 越权/不存在一律 404（payload 内 userId 一致性由 requireOwned 保证）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/career-service/src/test/java/com/aiinterview/v2/career/web/InternalCareerControllerTest.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.service.CareerQueryService;
import com.aiinterview.v2.common.web.InternalAuthFilter;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = InternalCareerControllerTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalCareerControllerTest {

    private static final String TOKEN = "career-internal-test-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean CareerQueryService queryService;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void 查询职位信息需要内部令牌与userId() throws Exception {
        when(queryService.position("p-1", "u-1")).thenReturn(Map.of(
                "id", "p-1", "title", "Java 后端", "status", "OPEN"));

        assertThat(get("/internal/career/positions/p-1?userId=u-1", null).statusCode()).isEqualTo(401);
        HttpResponse<String> response = get("/internal/career/positions/p-1?userId=u-1", TOKEN);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(response.body()).at("/data/title").asText()).isEqualTo("Java 后端");
    }

    @Test
    void 缺少userId参数返回400() throws Exception {
        HttpResponse<String> response = get("/internal/career/positions/p-1", TOKEN);
        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void 管道统计返回分布() throws Exception {
        when(queryService.stats()).thenReturn(Map.of(
                "applicationStatusCounts", Map.of("WISHLIST", 2, "INTERVIEWING", 1),
                "totalApplications", 3));

        HttpResponse<String> response = get("/internal/career/stats", TOKEN);
        assertThat(response.statusCode()).isEqualTo(200);
        var json = mapper.readTree(response.body());
        assertThat(json.at("/data/totalApplications").asInt()).isEqualTo(3);
        assertThat(json.at("/data/applicationStatusCounts/WISHLIST").asInt()).isEqualTo(2);
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5)).GET();
        if (token != null) {
            builder.header("X-Internal-Token", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    @ComponentScan(basePackageClasses = InternalCareerController.class)
    static class TestApp {
        @Bean InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl career-service test -Dtest=InternalCareerControllerTest`（cwd: `springcloud-v2`）
Expected: 编译错误 `找不到符号: 类 CareerQueryService`。

- [ ] **Step 3: 实现 CareerQueryService**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/service/CareerQueryService.java`：

```java
package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.Company;
import com.aiinterview.v2.career.entity.InterviewRound;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内部只读查询聚合：智能体工具与后台统计的唯一数据出口。
 * payload 结构与 common-feign 的 CareerInternalClient 记录类字段一一对应。
 */
@Service
public class CareerQueryService {

    private final PositionService positionService;
    private final ResumeService resumeService;
    private final ApplicationService applicationService;
    private final ApplicationRepository applications;
    private final CompanyRepository companies;
    private final PositionRepository positions;
    private final ResumeRepository resumes;
    private final InterviewRoundRepository rounds;
    private final OfferRepository offers;
    private final ObjectMapper objectMapper;

    public CareerQueryService(PositionService positionService, ResumeService resumeService,
                              ApplicationService applicationService, ApplicationRepository applications,
                              CompanyRepository companies, PositionRepository positions,
                              ResumeRepository resumes, InterviewRoundRepository rounds,
                              OfferRepository offers, ObjectMapper objectMapper) {
        this.positionService = positionService;
        this.resumeService = resumeService;
        this.applicationService = applicationService;
        this.applications = applications;
        this.companies = companies;
        this.positions = positions;
        this.resumes = resumes;
        this.rounds = rounds;
        this.offers = offers;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> position(String userId, String positionId) {
        Position position = positionService.requireOwned(userId, positionId);
        Company company = position.getCompanyId() == null ? null
                : companies.findById(position.getCompanyId()).orElse(null);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", position.getId());
        payload.put("userId", position.getUserId());
        payload.put("companyId", position.getCompanyId());
        payload.put("companyName", company == null ? null : company.getName());
        payload.put("title", position.getTitle());
        payload.put("jdText", position.getJdText());
        payload.put("analysis", parseOrNull(position.getAnalysisJson()));
        payload.put("status", position.getStatus().name());
        return payload;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> resumeProfile(String userId, String resumeId) {
        Resume resume = resumeService.requireOwned(userId, resumeId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", resume.getId());
        payload.put("userId", resume.getUserId());
        payload.put("version", resume.getVersion());
        payload.put("filename", resume.getFilename());
        payload.put("status", resume.getStatus().name());
        payload.put("profile", parseOrNull(resume.getProfileJson()));
        return payload;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> applicationStatus(String userId, String applicationId) {
        Application application = applicationService.requireOwned(userId, applicationId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", application.getId());
        payload.put("status", application.getStatus().name());
        payload.put("expectedSalary", application.getExpectedSalary());
        payload.put("appliedAt", application.getAppliedAt());
        payload.put("position", position(userId, application.getPositionId()));
        payload.put("rounds", rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc(applicationId)
                .stream().map(this::roundPayload).toList());
        payload.put("offers", offers.findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc(applicationId)
                .stream().map(this::offerPayload).toList());
        return payload;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> stats() {
        Map<String, Object> counts = new LinkedHashMap<>();
        for (ApplicationStatus status : ApplicationStatus.values()) {
            counts.put(status.name(), applications.countByStatusAndDeletedFalse(status.name()));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("applicationStatusCounts", counts);
        payload.put("totalApplications", applications.countByDeletedFalse());
        payload.put("totalPositions", positions.count());
        payload.put("totalResumes", resumes.count());
        payload.put("totalRounds", rounds.count());
        payload.put("totalOffers", offers.countByDeletedFalse());
        return payload;
    }

    private Map<String, Object> roundPayload(InterviewRound round) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", round.getId());
        payload.put("roundType", round.getRoundType());
        payload.put("status", round.getStatus().name());
        payload.put("scheduledAt", round.getScheduledAt());
        payload.put("locationOrLink", round.getLocationOrLink());
        payload.put("briefing", parseOrNull(round.getBriefingJson()));
        return payload;
    }

    private Map<String, Object> offerPayload(Offer offer) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", offer.getId());
        payload.put("status", offer.getStatus().name());
        payload.put("baseSalary", offer.getBaseSalary());
        payload.put("bonus", offer.getBonus());
        payload.put("equity", offer.getEquity());
        payload.put("location", offer.getLocation());
        payload.put("receivedAt", offer.getReceivedAt());
        payload.put("deadlineAt", offer.getDeadlineAt());
        return payload;
    }

    private JsonNode parseOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }
}
```

同时 `ApplicationRepository` 追加查询方法（stats 状态分布用）：

```java
    long countByStatusAndDeletedFalse(String status);
```

- [ ] **Step 4: 实现 InternalCareerController**

创建 `springcloud-v2/services/career-service/src/main/java/com/aiinterview/v2/career/web/InternalCareerController.java`：

```java
package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.service.CareerQueryService;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 仅供服务间调用（全局智能体工具、admin 统计），由内部令牌保护。
 * userId 为必传参数：内部调用不经过网关身份链路，必须显式指定数据归属用户。
 */
@RestController
@RequestMapping("/internal/career")
public class InternalCareerController {

    private final CareerQueryService queryService;

    public InternalCareerController(CareerQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping("/positions/{positionId}")
    public ApiResponse<Map<String, Object>> position(@PathVariable String positionId,
                                                     @RequestParam String userId) {
        return ApiResponse.ok(queryService.position(userId, positionId));
    }

    @GetMapping("/resumes/{resumeId}/profile")
    public ApiResponse<Map<String, Object>> resumeProfile(@PathVariable String resumeId,
                                                          @RequestParam String userId) {
        return ApiResponse.ok(queryService.resumeProfile(userId, resumeId));
    }

    @GetMapping("/applications/{applicationId}/status")
    public ApiResponse<Map<String, Object>> applicationStatus(@PathVariable String applicationId,
                                                              @RequestParam String userId) {
        return ApiResponse.ok(queryService.applicationStatus(userId, applicationId));
    }

    @GetMapping("/stats")
    public ApiResponse<Map<String, Object>> stats() {
        return ApiResponse.ok(queryService.stats());
    }
}
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl career-service test`（cwd: `springcloud-v2`）
Expected: 全部通过（含 InternalCareerControllerTest 3 用例）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/career-service; git commit -m "feat(career): 内部只读接口支撑智能体工具与管道统计"
```

---

### Task 15: api-gateway 路由 + deploy compose + admin 管道统计

**Files:**
- Modify: `springcloud-v2/services/api-gateway/src/main/resources/application.yml`
- Modify: `springcloud-v2/deploy/docker-compose.yml`
- Create: `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/client/CareerAdminClient.java`
- Modify: `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/AdminController.java`
- Create: `springcloud-v2/services/admin-service/src/test/java/com/aiinterview/v2/admin/CareerStatsEndpointTest.java`

**Interfaces:**
- Consumes: Task 6 服务名/端口（career-service:8089）、Task 14 `/internal/career/stats`、Task 2 `CareerInternalClient`。
- Produces（跨计划合同）:
  - 网关路由 `career-service`：`Path=/api/v2/career/**` → `lb://career-service`（QUESTIONS 路由留给计划③）。
  - compose 服务 `career-service`（`MINIO_ENDPOINT: http://minio:9000` 等 env），gateway `depends_on` 增加 career-service。
  - admin REST：`GET /api/v2/admin/career/stats`（`UserContext.requireAdmin()`）→ data 为 career `/internal/career/stats` 的 data 原样透传；下游不可用时 data 为 `{"available":false}` 且 services 标记 career=DOWN（对齐 `AdminOverviewService` 降级风格）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/admin-service/src/test/java/com/aiinterview/v2/admin/CareerStatsEndpointTest.java`：

```java
package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.service.AdminOverviewService;
import com.aiinterview.v2.admin.service.SystemConfigService;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CareerStatsEndpointTest {

    private CareerAdminClient careerAdminClient;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        careerAdminClient = mock(CareerAdminClient.class);
        AdminController controller = new AdminController(
                mock(com.aiinterview.v2.admin.client.UserAdminClient.class),
                mock(com.aiinterview.v2.admin.client.InterviewAdminClient.class),
                mock(com.aiinterview.v2.admin.client.ReportAdminClient.class),
                mock(com.aiinterview.v2.admin.client.PaymentAdminClient.class),
                mock(AdminOverviewService.class),
                mock(SystemConfigService.class),
                careerAdminClient);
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
    void 管理员可读管道统计() throws Exception {
        when(careerAdminClient.stats()).thenReturn(ApiResponse.ok(Map.of(
                "applicationStatusCounts", Map.of("WISHLIST", 2),
                "totalApplications", 3)));

        mockMvc.perform(get("/api/v2/admin/career/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalApplications").value(3))
                .andExpect(jsonPath("$.data.applicationStatusCounts.WISHLIST").value(2));
    }

    @Test
    void 非管理员返回403() throws Exception {
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));

        mockMvc.perform(get("/api/v2/admin/career/stats"))
                .andExpect(status().isForbidden());
    }

    @Test
    void 下游不可用返回availableFalse() throws Exception {
        when(careerAdminClient.stats()).thenThrow(new RuntimeException("connection refused"));

        mockMvc.perform(get("/api/v2/admin/career/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(false));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl admin-service test -Dtest=CareerStatsEndpointTest`（cwd: `springcloud-v2`）
Expected: 编译错误——`AdminController` 构造器无 7 参（无 `CareerAdminClient`）、`CareerAdminClient` 不存在。

- [ ] **Step 3: 实现 CareerAdminClient 与 AdminController 端点**

创建 `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/client/CareerAdminClient.java`：

```java
package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.Map;

/**
 * career-service 内部统计接口：管道只读统计（申请状态分布等）。
 */
@FeignClient(name = "career-service", path = "/internal/career")
public interface CareerAdminClient {

    @GetMapping("/stats")
    ApiResponse<Map<String, Object>> stats();
}
```

修改 `AdminController.java`：构造器追加第 7 参 `CareerAdminClient careerAdminClient` 并赋值给新字段 `private final CareerAdminClient careerAdminClient;`（imports 追加 `com.aiinterview.v2.admin.client.CareerAdminClient`），在 `overview()` 端点之后追加：

```java
    /**
     * 管道只读统计（申请状态分布等）；career-service 不可用时降级为 available=false。
     */
    @GetMapping("/career/stats")
    public ApiResponse<Map<String, Object>> careerStats() {
        UserContext.requireAdmin();
        try {
            return ApiResponse.ok(careerAdminClient.stats().data());
        } catch (Exception e) {
            return ApiResponse.ok(Map.of("available", false));
        }
    }
```

> admin-service 主类为 `@EnableFeignClients` 默认扫描（`com.aiinterview.v2.admin` 包），`CareerAdminClient` 在该包内，无需改扫描配置。

- [ ] **Step 4: 网关路由与 compose 定义**

修改 `springcloud-v2/services/api-gateway/src/main/resources/application.yml`：在 `admin-service` 路由块之后、`interview-websocket` 之前插入：

```yaml
        - id: career-service
          uri: lb://career-service
          predicates:
            - Path=/api/v2/career/**
```

修改 `springcloud-v2/deploy/docker-compose.yml`：

1. `api-gateway.depends_on` 列表末尾（`admin-service` 之后）追加：

```yaml
      career-service:
        condition: service_started
```

2. 在 `admin-service` 服务定义之后、`web` 之前插入：

```yaml
  career-service:
    restart: unless-stopped
    image: ${V2_IMAGE_PREFIX:-ai-interview-v2}/career-service:${V2_IMAGE_TAG:-local}
    build:
      <<: *java-build
      args:
        SERVICE_DIR: career-service
    environment:
      <<: *service-env
      SERVER_PORT: 8089
      MINIO_ENDPOINT: http://minio:9000
      MINIO_ACCESS_KEY: ${MINIO_ROOT_USER:-minioadmin}
      MINIO_SECRET_KEY: ${MINIO_ROOT_PASSWORD:-change-me-minio}
      MINIO_BUCKET: ${MINIO_BUCKET:-career}
```

- [ ] **Step 5: 运行测试确认通过并全量回归**

Run: `mvn -q -f services/pom.xml -pl admin-service test`（cwd: `springcloud-v2`）
Expected: `CareerStatsEndpointTest` 3 用例通过。

Run: `npm run java:test`（cwd: `springcloud-v2`）
Expected: 全部模块通过。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/api-gateway springcloud-v2/deploy/docker-compose.yml springcloud-v2/services/admin-service; git commit -m "feat(deploy): 网关接入 career-service 并暴露后台管道统计"
```

---

## 最终验证（全部 Task 完成后）

- [ ] `npm run java:test`（cwd: `springcloud-v2`）全量回归通过。
- [ ] `npm run java:build`（cwd: `springcloud-v2`）可产出 career-service 可执行 jar（`spring-boot-maven-plugin` repackage）。
- [ ] 本地联调冒烟（可选，需本地 PG + Nacos + MinIO）：
  1. 启动 career-service（`SERVER_PORT=8089`），确认 Flyway 在 `career` schema 建表成功、Nacos 出现 `career-service` 实例。
  2. 经网关 `POST /api/v2/career/companies` 携带登录态创建公司 → `POST /api/v2/career/positions` 建职位 → `POST /api/v2/career/applications` 建申请（未配 AI_API_KEY 时 analyze/compare 返回 `generated=false`，不阻塞）。
  3. `POST /api/v2/career/resumes`（multipart txt 文件）→ 轮询 `GET /api/v2/career/resumes/{id}` 至 `READY`（无 AI key 时 profile=null、error 有说明）；`GET /api/v2/career/resumes/{id}/file` 可下载。
  4. `GET /api/v2/admin/career/stats` 返回 `applicationStatusCounts`。

## 回执：对后续计划的接口约定确认（Implementer Notes）

- 计划②（ai-service Agent 组）必须实现 `/internal/ai/career/{resume-parse,jd-analysis,round-briefing,offer-compare,onboarding-plan}` 五个端点，签名以 `AiCareerClient` 各命令 record 为准；主类需把 `com.aiinterview.v2.common.feign` 加入 `@EnableFeignClients` basePackages 才能拿到 `CareerInternalClient/UserAiQuotaClient`。
- 计划③（question-service）复用 `ApiPaths.QUESTIONS`（路由自行添加）与 `QuotaKeys`（AI 生题 key 自行追加）。
- 计划④（全局智能体）工具后端数据源即 `CareerInternalClient` 三方法；`get_application_status` 已聚合轮次与 Offer。
- 计划⑤⑥（Web/Flutter）字段名以各 Task 的 View record 为准；看板按 `ApplicationView`，轮次日程按 `RoundView`（含 briefing），Offer 对比结果为即时返回不落库。






