# 计划⑦：模拟面试题目来源溯源 + 报告 JD 命中增强实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 落地设计规格第 4/5 节的两项"既有能力衔接"：① interview-service 在 WebSocket 出题时，为关联求职申请的面试记录题目来源 metadata（新 `metadata` 列，本计划新增——计划①未含此列），并经内部详情接口透出；② report-service 生成报告时经 `Interview.applicationId → CareerInternalClient` 取 JD 分析（计划② §2.2），单独一次 AI 调用生成"对 JD 要求点命中情况"，与题目来源汇总一起作为 `reportJson` 的两个可选段（`jdHits`/`sources`）注入。任一环节失败字段缺省，主报告生成行为完全不变（向后兼容）。输出 schema 为计划⑤ report 页渲染的**最终合同**。

**Architecture:** interview-service 侧仅两处落点：`Interview` 实体加 `metadata` text 列（Flyway V3，NULL=未记录）+ `InterviewWebSocketHandler.start` 在场景题目非空且面试已关联申请时调用 `InterviewService.recordQuestionSources` 写入 `{"sources":[{"type","count","detail"}]}`；来源结构经 `QuestionSources` 工厂产出，`type` 当前实际路径只有 `BANK`（场景题库出题），`JD_DRIVEN/RESUME_DRIVEN` 为预留枚举（spec §4 出题注入尚无计划承接，见"范围边界"）。`InterviewDetailView` 追加第 4 字段 `sources`，`GET /internal/interviews/{id}`（report-service 消费）与对外详情自动透出。report-service 侧：主类 `@EnableFeignClients` 追加 common-feign 包，注入计划① `CareerInternalClient`；`generateSync` 在主评估 JSON 提取成功后调用 `applyEnhancement`——有关联申请时取 JD 分析、用独立 system 提示词（`JD_HITS_SYSTEM`）再发一次 chat 生成 `jd_hits`，经 `JdEnhancement` 纯函数规整/合并；sources 由 metadata 透传格式化。整段 try/catch，任何异常只导致增强段缺省。

**Tech Stack:** Java 21 / Spring Boot 3.5.11 / Spring Cloud OpenFeign / PostgreSQL + Flyway / Jackson / JUnit 5 + Mockito + AssertJ

**Spec:** `docs/superpowers/specs/2026-12-15-career-pipeline-design.md` 第 4 节"既有能力衔接·报告增强"、第 5 节"模拟面试溯源对齐"、第 7 节改动清单 report-service 行；接口合同：计划① Task 2（CareerInternalClient）、Task 5（Interview 关联字段），计划② Produces §2.2（JD analysisJson）

**执行顺序:** 本计划为求职管道系列第 7 份，**必须在计划①（2026-12-15-01-infra-career-service.md）与计划②（2026-12-15-02-ai-career-agents.md）之后执行**——编译期依赖其产出（`CareerInternalClient`、`Interview.start` 六参重载与 `applicationId` 列、Flyway V2 迁移号占用）。计划③④⑤⑥与本计划无强制顺序；**计划④先行实施时**，其 Task 4 已改写 `InterviewWebSocketHandler.start`（复用分支），Task 1 的合并方式见 Task 1 注意事项。计划⑤ report 页的渲染合同以本计划 Produces 第 2 节为最终版本（⑤ Task 12 已标注"以 report-service 实施计划为最终合同"）。

## Global Constraints

- **Java 21 必须**：所有构建/测试命令在 `springcloud-v2` 目录下执行；全量回归 `npm run java:test`（即 `mvn -B -f pom.xml test`），单模块 `mvn -q -f services/pom.xml -pl <module> test`。Java 17 环境会因 `release version 21 not supported` 编译失败。
- **向后兼容是硬性验收项**：`applicationId` 为 NULL 的面试（旧数据、未关联场次）不写 metadata、详情不带 sources、报告不出现 `jdHits/sources` 段，主报告 JSON 结构与旧版逐字节一致路径不变；metadata 解析/序列化/career 调用/AI 调用**任何一步失败都只导致增强段缺省**，绝不阻塞出题、绝不把报告打成 FAILED、绝不抛 5xx。
- **不新增配额项**：jdHits 属报告生成的一部分，复用现有 reportCredits 扣费（`report:{interviewId}` 幂等键），不引入新 quota key、不二次扣减；增强段失败**不触发**额外退款（主报告失败仍走既有 `fail()` 退款路径）。
- **Feign 扫描约定**：report-service 主类 `@EnableFeignClients` 必须改为 `basePackages = {"com.aiinterview.v2.report", "com.aiinterview.v2.common.feign"}`（默认扫描不含 common 包，计划① Task 2 关键约定）；`/internal/**` 由 common-web `InternalAuthFilter` 保护，common-feign 拦截器自动携带 X-Internal-Token。
- **Flyway 版本号**：interview-service 现有 V1（init）、计划①占 V2（`V2__interview_application_link.sql`），本计划用 **V3__interview_metadata.sql**；`ddl-auto: validate`，schema 变更必须走迁移文件。
- **输出 schema 稳定**：`reportJson.jdHits` 元素键固定 `requirement/hit/score/comment`、`sources` 为字符串数组——字段名即计划⑤渲染合同（Task 4 契约守护测试锁定，漂移立即失败）；缺失信息缺省，禁止编造（jdHits 的依据必须来自转写）。
- 所有代码注释使用中文；每 Task 结束执行 git commit（中文提交信息），commit 命令的工作目录为仓库根 `D:\projects\ai_interview_assistant`（PowerShell 5 下多条命令用分号分隔，不使用 `&&`）。

## 盘点去重（Consumes——来自计划①②，本计划不得重复实现）

对计划① Task 5 的核对结论（本计划范围收敛的依据）：

| 计划① Task 5 已提供 | 内容 | 本计划动作 |
|---|---|---|
| ✅ 关联字段 | `Interview` 实体 `application_id`/`round_id` 可空列、`start` 六参重载、`detachApplication()`、getter | **直接消费**：metadata 记录条件即 `interview.getApplicationId() != null`；不再改实体关联结构 |
| ✅ WS 关联入参 | `InterviewCommand` 已有可选 `application_id`/`round_id`（Jackson snake/camel） | **无需改动** InterviewCommand |
| ✅ 内部查询/解除 | `GET /internal/interviews/by-application/{id}`、`POST /internal/interviews/detach-application` | **无需新增**任何关联类内部接口 |
| ✅ InterviewView 合同 | JSON 新增可空 `applicationId`/`roundId`（计划⑤报告页"已关联申请"提示消费） | **不改 InterviewView**（避免破坏①合同）——题目来源走 `InterviewDetailView` 新字段 |
| ❌ 出题上下文注入 | spec §4"注入 JD 分析 + 简历 profile"：①仅落关联字段，未含注入 | **本计划 Task 5 补缺**——现网 ws 出题是场景题库静态推送（无 AI 生成问题路径），注入落在唯一的 AI 生成路径 Coach 参考回答；JD_DRIVEN 来源启用 Task 1 预留枚举（简历侧约束见"范围边界"） |
| ❌ Interview metadata 列 | ①未加 metadata 列 | **本计划 Task 1 补缺**（Flyway V3 + 实体字段） |

来自计划① Task 2（编译期引用）：

- `com.aiinterview.v2.common.feign.client.CareerInternalClient`（`@FeignClient(name = "career-service", path = "/internal/career")`）：本计划仅消费 `applicationStatus(String applicationId, String userId)` → `ApiResponse<CareerApplicationStatusPayload>`；JD 分析取 `data.position().analysis()`（`JsonNode`，可空——`position` 与 `analysis` 均判空）。不得改动该客户端任何签名（计划① `InternalClientsContractTest` 守护）。
- common-feign `InternalFeignAutoConfiguration`（X-Internal-Token 请求拦截器）与 common `ApiResponse`。

来自计划②：

- JD 分析 schema Produces §2.2：`requirements: [{ "text", "priority": "必须|加分" }]`——`jdHits` 的"要求点"即逐条遍历此数组；`analysisJson` 整体落库于 `Position.analysisJson`，经 career 内部接口以 `position.analysis` 节点透出。

## 范围边界（非目标，留给后续计划）

1. **出题上下文注入已由 Task 5 承接**：现网 ws 出题是场景题库静态推送（`scenarioService.activeQuestions`，无 AI 生成问题路径），因此 spec §4 的"注入 JD 分析 + 简历 profile"落地在唯一的 AI 生成路径——Coach 参考回答（`answer()`）：注入 JD 要求点/技术栈/考察点摘要，使 AI 参考回答对准目标岗位要求。AI 生题场景已由计划③ question-service 天然携带 JD/简历上下文，无需重复实现。
2. **简历 profile 摘要暂不注入**：Coach 获取上下文的入口是 `CareerApplicationStatusPayload`，该 record（计划①合同，受其契约测试守护）未携带 `resumeId`，无法定位简历档案。补齐方式是给该 payload 加法扩展 `resumeId` 字段并同步更新计划①契约测试——属跨计划合同手术，超出本计划"只补缺、不动既有合同"边界，故 `TYPE_RESUME_DRIVEN` 枚举继续预留；实施时若计划①已扩展该字段，在 Task 5 的 `careerContext` 中按同一模式追加简历要点即可。
3. JD/简历原文不落 Interview metadata（避免重复存放大段 JSON），metadata 仍只承载 `sources` 来源项；JD 分析以 career-service 为唯一事实源，Coach 每次实时拉取，best-effort。
4. 计划⑤ report 页对增强段的渲染（⑤ Task 12 假设合同与本计划最终合同完全兼容，见 Produces 第 3 节差异清单——**零调整**，无需回改⑤）。

## 跨计划接口合同（Produces 汇总）

> 本节是计划⑤（report 页渲染）与后续出题注入计划的引用基准。实现完成后以下签名即为稳定契约。

### 1. interview-service（Task 1）

- Flyway `V3__interview_metadata.sql`：`interviews` 表新增 `metadata text` 列（NULL=未记录，旧行为完全不变）。
- `Interview` 实体：`@Column(name = "metadata", columnDefinition = "text") private String metadata;` + `recordSources(String metadataJson)`（非空白才写入）+ `getMetadata()`。
- `QuestionSources`（`com.aiinterview.v2.interview.service`）：`TYPE_BANK = "BANK"`、`TYPE_JD_DRIVEN = "JD_DRIVEN"`（预留）、`TYPE_RESUME_DRIVEN = "RESUME_DRIVEN"`（预留）；`bank(String scenarioTitle, int count) -> Map<String,Object>`（键 `type/count/detail`，detail 文案 `场景「标题」推送 N 题`，空标题兜底「未命名场景」）；`metadata(List<Map<String,Object>> sources) -> Map<String,Object>`（即 `{"sources":[...]}`）。
- `InterviewService`：`recordQuestionSources(Interview interview, String scenarioTitle, int questionCount)`（仅关联申请且 questionCount>0 时写入；已有 sources 幂等跳过；序列化失败仅 warn 不抛）；`parseSources(Interview interview) -> List<Map<String,Object>>`（未记录/非法 JSON 返回空列表）。
- `ScenarioService.activeScenarioTitle(String id) -> String`（上架场景标题，不存在返回空串）。
- `InterviewDetailView` record 追加第 4 字段 `List<Map<String,Object>> sources`（可空）——对外 `GET /interviews/{id}` 与内部 `GET /internal/interviews/{id}` 同步透出；report-service 的 `InterviewClient.Detail` 按字段名反序列化。
- `InterviewWebSocketHandler.start`：场景题目非空时记录来源（详见 Task 1 Step 4）。

### 2. report-service（Task 2/3）——reportJson 增强段最终 schema（计划⑤渲染合同）

```json
{
  "total_score": 82,
  "dimensions": [ "……主评估既有字段与结构完全不变……" ],
  "strengths": [], "improvements": [], "errors": [], "ideal_answers": [],

  "jdHits": [
    { "requirement": "熟悉分布式事务（必须）", "hit": true, "score": 85, "comment": "[03:12] 候选人回答提到两阶段提交的实际使用，覆盖了隔离级别与锁冲突场景" },
    { "requirement": "英语文档读写能力（加分）", "hit": false, "score": 30, "comment": "整场转写未出现相关表现" }
  ],
  "sources": [
    "场景「Java 基础」推送 3 题"
  ]
}
```

| 字段 | 类型 | 出现条件 | 约束 |
|---|---|---|---|
| `jdHits` | `[{requirement: string, hit: boolean, score: int, comment: string}]` | `interview.applicationId` 非空 **且** career JD 分析含非空 `requirements` **且** 命中分析 AI 调用与解析成功；三者缺一即整段缺省 | 逐条对应输入要求点、至多 12 条；`score` 0-100；`hit` 取模型显式布尔否则按 `score>=60` 判定；`requirement/comment` 截断 200 字符；`requirement` 为空的条目剔除 |
| `sources` | `string[]` | interview `metadata.sources` 非空（即出题时已关联申请且推送了场景题目） | 元素为 metadata 每项 `detail`（缺 detail 用 `type`）去重后的展示文案 |

两段均为**可选段**：字段缺失 / null / 空数组语义一致——前端区块整体隐藏（与计划⑤ `r.sources && r.sources.length > 0` 判断兼容）。主评估既有字段（`total_score/dimensions/strengths/improvements/errors/ideal_answers`）永不因增强段改变。

### 3. 与计划⑤ Task 12 假设合同的差异清单（结论：⑤零调整）

| 项 | ⑤假设 | 本计划最终合同 | ⑤需调整 |
|---|---|---|---|
| `sources` | `string[]` | `string[]`（元素为来源展示文案） | 无 |
| `jdHits` 元素 | `{requirement, hit, comment}` | `{requirement, hit, comment, score}`（`score` 可选新增，未渲染不影响） | 无 |
| 关联提示数据 | `detail.interview.applicationId`（计划① InterviewView） | 同① | 无 |

### 4. report-service Java 合同（Task 2/3）

- `JdEnhancement`（`com.aiinterview.v2.report.service`，纯静态函数集）：
  - `public static final String JD_HITS_FIELD = "jdHits"`、`public static final String SOURCES_FIELD = "sources"`；
  - `extractRequirements(JsonNode analysis) -> List<String>`（元素格式 `text（priority）`，priority 缺省只取 text）；
  - `buildHitsUserPrompt(List<String> requirements, String transcript) -> String`；
  - `normalizeHits(ObjectMapper mapper, JsonNode raw) -> JsonNode`（ArrayNode，键 `requirement/hit/score/comment`）；
  - `formatSources(List<Map<String,Object>> metadataSources) -> List<String>`；
  - `mergeEnhancement(ObjectMapper mapper, JsonNode data, JsonNode jdHits, List<String> sources) -> void`（data 非 ObjectNode 静默跳过）。
- `ReportService.JD_HITS_SYSTEM`：命中分析提示词常量（Task 4 锁定其输出键 `jd_hits/requirement/hit/score/comment`）。
- `ReportService` 构造器新增 `CareerInternalClient careerClient` 参数（第 6 位，`quotaClient` 之后）；`chat` 私有方法参数化为 `chat(String system, String userPrompt)`。
- `ReportServiceApplication`：`@EnableFeignClients(basePackages = {"com.aiinterview.v2.report", "com.aiinterview.v2.common.feign"})`。
- `InterviewClient`（report-service 侧 record，按字段名反序列化 interview-service 响应）：`Detail` 追加第 4 参 `List<Map<String,Object>> sources`；`InterviewPayload` 追加第 6 参 `String applicationId`。

### 5. interview-service Coach 上下文注入（Task 5）

- `InterviewSession`：新增 `applicationId`（可空 volatile 字段 + `applicationId(String)`/`applicationId()`）；未关联申请时为 null，全部行为与旧版完全一致。
- `CareerContext`（`com.aiinterview.v2.interview.ai`，纯静态函数集）：
  - `build(JsonNode analysis) -> String`：从 JD 分析（计划② Produces §2.2 schema）提取 `requirements[].text（priority）`、`techStack[]`、`focusPoints[]`，格式为 `【职位要求】\n1. …（必须）\n…\n【技术栈】a、b\n【考察点】…`，整体截断 1600 字符；入参 null/无有效内容返回空串。
  - `combine(String careerContext, String ragContext) -> String`：career 段为空 → 原样返回 rag；否则 `career + "\n\n" + rag`。
- `Coach`：构造器追加 `CareerInternalClient`、`InterviewRepository`、`InterviewService` 三个参数（追加在 `objectMapper` 之后）；`answer()` 的 AI 上下文改为 `CareerContext.combine(careerContext(session), rag.context())`；`careerContext` 为 private best-effort（career 不可用/无关联/字段缺失一律返回空串，不阻塞参考回答）；注入成功时 best-effort 追加 JD_DRIVEN 来源（幂等，失败仅 warn）。
- `InterviewService.appendCareerSources(Interview interview, boolean jdDriven) -> void`：向 `metadata.sources` **追加**（区别于 `recordQuestionSources` 的整体幂等跳过）来源项 `{"type":"JD_DRIVEN","detail":"已按职位 JD 要求点增强 AI 参考回答"}`；按 type 去重（已存在即跳过）、`jdDriven=false` 或未关联申请时 no-op、序列化失败仅 warn。
- `InterviewServiceApplication`：`@EnableFeignClients(basePackages = {"com.aiinterview.v2.interview", "com.aiinterview.v2.common.feign"})`（此前 interview-service 不做 Feign 调用，本次启用）。
- WS `start` 接线：`InterviewSession` 创建后立即 `session.applicationId(interview.getApplicationId())`（复用接入路径同样从 reuse 的 Interview 回填，见 Task 5 Step 4 合并说明）。

---

### Task 1: interview-service 题目来源 metadata 记录与内部透出

**Files:**
- Create: `springcloud-v2/services/interview-service/src/main/resources/db/migration/V3__interview_metadata.sql`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/entity/Interview.java`
- Create: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/service/QuestionSources.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/service/InterviewService.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/service/ScenarioService.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/dto/InterviewDetailView.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/ws/InterviewWebSocketHandler.java`
- Create: `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/service/InterviewSourcesTest.java`

**Interfaces:**
- Consumes: 计划① Task 5 的 `Interview.start` 六参重载与 `getApplicationId()`（关联判定）；现有 `InterviewService` 构造器 `(interviews, utterances, answers, quotaGateway, reportGateway, objectMapper, audioDir)`；`ScenarioRepository.findByIdAndActiveTrue`。
- Produces（跨计划合同）: 见 Produces 汇总第 1 节。`recordQuestionSources` 的写入条件：`interview.getApplicationId() != null && questionCount > 0` 且 metadata 尚无 sources——未关联申请的面试行为与旧版完全一致（metadata 恒为 NULL）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/service/InterviewSourcesTest.java`：

```java
package com.aiinterview.v2.interview.service;

import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.repository.AnswerRepository;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.repository.UtteranceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 题目来源 metadata：记录条件、幂等、文案与解析；未关联申请时行为与旧版一致。 */
class InterviewSourcesTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final InterviewService service = new InterviewService(
            Mockito.mock(InterviewRepository.class), Mockito.mock(UtteranceRepository.class),
            Mockito.mock(AnswerRepository.class), Mockito.mock(QuotaGateway.class),
            Mockito.mock(ReportGateway.class), mapper, "./data/audio");

    @Test
    void 关联申请且推送题目时记录BANK来源() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        service.recordQuestionSources(interview, "Java 基础", 3);
        assertThat(interview.getMetadata()).isNotBlank();
        List<Map<String, Object>> sources = service.parseSources(interview);
        assertThat(sources).hasSize(1);
        assertThat(sources.get(0)).containsEntry("type", QuestionSources.TYPE_BANK).containsEntry("count", 3);
        assertThat(String.valueOf(sources.get(0).get("detail"))).isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void 未关联申请时不记录保持旧行为() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        service.recordQuestionSources(interview, "Java 基础", 3);
        assertThat(interview.getMetadata()).isNull();
        assertThat(service.parseSources(interview)).isEmpty();
    }

    @Test
    void 无推送题目时不记录() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", null);
        service.recordQuestionSources(interview, "Java 基础", 0);
        assertThat(interview.getMetadata()).isNull();
    }

    @Test
    void 已有来源时幂等不覆盖() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", null);
        service.recordQuestionSources(interview, "Java 基础", 3);
        service.recordQuestionSources(interview, "另一个场景", 5);
        assertThat(String.valueOf(service.parseSources(interview).get(0).get("detail")))
                .isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void metadata缺失或非法时解析为空() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        assertThat(service.parseSources(interview)).isEmpty();
        interview.recordSources("not-json");
        assertThat(service.parseSources(interview)).isEmpty();
        interview.recordSources("{\"sources\":\"不是数组\"}");
        assertThat(service.parseSources(interview)).isEmpty();
    }

    @Test
    void recordSources空白入参不写入() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        interview.recordSources("   ");
        assertThat(interview.getMetadata()).isNull();
    }

    @Test
    void 场景标题缺失时文案兜底() {
        Map<String, Object> source = QuestionSources.bank("  ", 2);
        assertThat(String.valueOf(source.get("detail"))).isEqualTo("场景「未命名场景」推送 2 题");
        assertThat(source.get("type")).isEqualTo(QuestionSources.TYPE_BANK);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl interview-service test -Dtest="InterviewSourcesTest"`（cwd: `springcloud-v2`）
Expected: 编译错误——`Interview` 无 `getMetadata()/recordSources`、`InterviewService` 无 `recordQuestionSources/parseSources`、`QuestionSources` 类不存在。

- [ ] **Step 3: Flyway 迁移与实体**

创建 `springcloud-v2/services/interview-service/src/main/resources/db/migration/V3__interview_metadata.sql`：

```sql
-- 面试题目来源 metadata：JSON 字符串 {"sources":[{"type","count","detail"}]}；NULL=未记录（旧数据与旧调用方行为完全不变）
alter table interviews add column metadata text;
```

修改 `Interview.java`：在 `createdAt` 字段声明之后、`version` 之前插入字段；在 `getCreatedAt()` 之后追加方法：

```java
    /** 题目来源 metadata（JSON 字符串：{"sources":[{"type","count","detail"}]}）；NULL=未记录，行为与旧版一致 */
    @Column(name = "metadata", columnDefinition = "text")
    private String metadata;
```

```java
    /** 记录题目来源 metadata（ws 出题路径调用；幂等由调用方保证，仅接受非空白 JSON） */
    public void recordSources(String metadataJson) {
        if (metadataJson != null && !metadataJson.isBlank()) {
            this.metadata = metadataJson;
        }
    }

    public String getMetadata() {
        return metadata;
    }
```

- [ ] **Step 4: 来源工厂 + Service 记录/解析 + 场景标题 + 详情透出 + WS 接线**

创建 `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/service/QuestionSources.java`：

```java
package com.aiinterview.v2.interview.service;

import java.util.List;
import java.util.Map;

/**
 * 题目来源 metadata 的结构与文案工厂（spec 第 5 节"模拟面试溯源对齐"）。
 * type 枚举：BANK=场景题库推送（当前唯一实际写入路径）；
 * JD_DRIVEN/RESUME_DRIVEN 预留给出题注入计划（spec 第 4 节，尚未承接），
 * 届时在 recordQuestionSources 处追加来源项即可，metadata JSON 顶层键 sources 不变。
 */
public final class QuestionSources {

    public static final String TYPE_BANK = "BANK";
    public static final String TYPE_JD_DRIVEN = "JD_DRIVEN";
    public static final String TYPE_RESUME_DRIVEN = "RESUME_DRIVEN";

    private QuestionSources() {
    }

    /** 场景题库来源项：detail 即报告页展示文案（reportJson.sources 元素直接采用）。 */
    public static Map<String, Object> bank(String scenarioTitle, int count) {
        String title = scenarioTitle == null || scenarioTitle.isBlank() ? "未命名场景" : scenarioTitle.trim();
        return Map.of("type", TYPE_BANK, "count", count,
                "detail", "场景「" + title + "」推送 " + count + " 题");
    }

    /** metadata 列整体结构：{"sources":[...]}。 */
    public static Map<String, Object> metadata(List<Map<String, Object>> sources) {
        return Map.of("sources", sources);
    }
}
```

修改 `InterviewService.java`：

1. imports 追加 `com.fasterxml.jackson.core.type.TypeReference` 与 `java.util.ArrayList`（其余已有）。
2. 在 `detailInternal` 方法之前插入两个方法：

```java
    /**
     * ws 出题时记录题目来源 metadata：仅当面试关联求职申请且实际推送了场景题目时写入；
     * 已有 sources 时幂等跳过（复用接入/重复 start 不覆盖）；序列化失败仅告警，不阻塞面试开始。
     */
    public void recordQuestionSources(Interview interview, String scenarioTitle, int questionCount) {
        if (interview.getApplicationId() == null || questionCount <= 0) {
            return;
        }
        if (!parseSources(interview).isEmpty()) {
            return;
        }
        try {
            interview.recordSources(objectMapper.writeValueAsString(
                    QuestionSources.metadata(List.of(QuestionSources.bank(scenarioTitle, questionCount)))));
        } catch (Exception e) {
            log.warn("记录题目来源失败 interviewId={}: {}", interview.getId(), e.getMessage());
        }
    }

    /**
     * 解析 metadata 中的 sources 数组；未记录、结构非法或元素非对象一律返回空列表。
     */
    public List<Map<String, Object>> parseSources(Interview interview) {
        String metadata = interview.getMetadata();
        if (metadata == null || metadata.isBlank()) {
            return List.of();
        }
        try {
            JsonNode sources = objectMapper.readTree(metadata).path("sources");
            if (!sources.isArray() || sources.isEmpty()) {
                return List.of();
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (JsonNode item : sources) {
                if (item.isObject()) {
                    items.add(objectMapper.convertValue(item, new TypeReference<Map<String, Object>>() {
                    }));
                }
            }
            return items;
        } catch (Exception e) {
            log.warn("题目来源 metadata 解析失败 interviewId={}: {}", interview.getId(), e.getMessage());
            return List.of();
        }
    }

    /** 详情组装用：无来源时返回 null（JSON 中该字段缺省），有则透出结构化数组。 */
    private List<Map<String, Object>> sourcesOrNull(Interview interview) {
        List<Map<String, Object>> parsed = parseSources(interview);
        return parsed.isEmpty() ? null : parsed;
    }
```

3. `detail` 方法末尾的返回替换为（追加第 4 参）：

```java
        return new InterviewDetailView(InterviewView.of(interview, count, hasReport), utteranceViews, answerViews,
                sourcesOrNull(interview));
```

4. `detailInternal` 方法末尾的返回替换为：

```java
        return new InterviewDetailView(InterviewView.of(interview, utteranceViews.size(), false),
                utteranceViews, answerViews, sourcesOrNull(interview));
```

修改 `ScenarioService.java`，在 `activeQuestions` 方法之后追加：

```java
    /**
     * ws 出题时取上架场景标题用于来源文案；场景不存在返回空串（不阻塞出题）。
     */
    @Transactional(readOnly = true)
    public String activeScenarioTitle(String id) {
        return scenarios.findByIdAndActiveTrue(id).map(Scenario::getTitle).orElse("");
    }
```

修改 `InterviewDetailView.java` 为：

```java
package com.aiinterview.v2.interview.dto;

import java.util.List;
import java.util.Map;

public record InterviewDetailView(InterviewView interview, List<UtteranceView> utterances, List<AnswerView> answers,
                                  List<Map<String, Object>> sources) {
}
```

修改 `InterviewWebSocketHandler.java` 的 `start` 方法：将（计划① Task 5 改造后的形态）

```java
        Interview interview = Interview.start(interviewId, userId, title, scenarioId,
                command.applicationId(), command.roundId());
```

替换为：

```java
        Interview interview = Interview.start(interviewId, userId, title, scenarioId,
                command.applicationId(), command.roundId());
        if (!questions.isEmpty()) {
            interviewService.recordQuestionSources(interview,
                    scenarioService.activeScenarioTitle(scenarioId), questions.size());
        }
```

> **计划④先行实施时的合并说明**：④ Task 4 把 `start` 改为含 `reuse` 分支（`Interview interview = reuse != null ? reuse : Interview.start(..., command.applicationId(), command.roundId());`）。此时：① 上面的记录调用插在该赋值语句之后、`try {` 之前（逻辑不变——reuse 场景首次接入时同样补记来源，`recordQuestionSources` 的幂等判断保证不覆盖）；② 将④的保存语句 `if (reuse == null) { interviews.save(interview); }` 改为 `if (reuse == null || interview.getMetadata() != null) { interviews.save(interview); }`（补记了 metadata 的复用场也需要落库）。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl interview-service test`（cwd: `springcloud-v2`）
Expected: `InterviewSourcesTest` 7 用例、计划① `InterviewLinkTest` 4 用例、既有 `WavWriterTest` 全部通过（未关联路径行为不变回归）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/interview-service; git commit -m "feat(interview): 出题时为关联申请的面试记录题目来源 metadata 并经详情接口透出"
```

---

### Task 2: report-service JD 命中分析纯函数与提示词

**Files:**
- Create: `springcloud-v2/services/report-service/src/main/java/com/aiinterview/v2/report/service/JdEnhancement.java`
- Modify: `springcloud-v2/services/report-service/src/main/java/com/aiinterview/v2/report/service/ReportService.java`（仅追加 `JD_HITS_SYSTEM` 常量）
- Create: `springcloud-v2/services/report-service/src/test/java/com/aiinterview/v2/report/service/JdEnhancementTest.java`

**Interfaces:**
- Consumes: 现有 `ReportJson.extract`（围栏/裸文本 JSON 提取）；计划② Produces §2.2（`requirements: [{text, priority}]`）。
- Produces（跨计划合同）: `JdEnhancement` 全部签名与 `ReportService.JD_HITS_SYSTEM` 常量（见 Produces 汇总第 4 节）；本 Task 纯函数无副作用，不触碰生成主流程。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/report-service/src/test/java/com/aiinterview/v2/report/service/JdEnhancementTest.java`：

```java
package com.aiinterview.v2.report.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** JD 命中分析与来源增强段纯函数：提取/规整/格式化/合并的字段名与边界。 */
class JdEnhancementTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 提取JD要求点并附加优先级() throws Exception {
        JsonNode analysis = mapper.readTree("""
                {"requirements":[{"text":"熟悉分布式事务","priority":"必须"},{"text":"英语流利","priority":"加分"},{"text":"","priority":"必须"},{"text":"无优先级项"}]}
                """);
        assertThat(JdEnhancement.extractRequirements(analysis))
                .containsExactly("熟悉分布式事务（必须）", "英语流利（加分）", "无优先级项");
    }

    @Test
    void 无分析节点时要求点为空() {
        assertThat(JdEnhancement.extractRequirements(null)).isEmpty();
        assertThat(JdEnhancement.extractRequirements(mapper.nullNode())).isEmpty();
        assertThat(JdEnhancement.extractRequirements(mapper.createObjectNode())).isEmpty();
    }

    @Test
    void 规整命中分析输出() throws Exception {
        JsonNode raw = mapper.readTree("""
                {"jd_hits":[
                  {"requirement":"熟悉分布式事务","hit":true,"score":85,"comment":"[03:12] 提到 TCC 实践"},
                  {"requirement":"英语流利","score":40,"comment":"未涉及"},
                  {"requirement":"","score":90,"comment":"空要求点剔除"},
                  {"requirement":"字符串hit按score判定","hit":"yes","score":150,"comment":""},
                  {"non_object_item"}
                ]}
                """);
        JsonNode hits = JdEnhancement.normalizeHits(mapper, raw);
        assertThat(hits).hasSize(3);
        assertThat(hits.get(0).get("hit").asBoolean()).isTrue();
        assertThat(hits.get(0).get("score").asInt()).isEqualTo(85);
        assertThat(hits.get(1).get("hit").asBoolean()).isFalse();
        assertThat(hits.get(1).get("score").asInt()).isEqualTo(40);
        assertThat(hits.get(2).get("hit").asBoolean()).isTrue();
        assertThat(hits.get(2).get("score").asInt()).isEqualTo(100);
        assertThat(hits.get(2).get("comment").asText()).isEmpty();
    }

    @Test
    void 命中条目超上限截断() throws Exception {
        StringBuilder builder = new StringBuilder("{\"jd_hits\":[");
        for (int i = 0; i < 20; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append("{\"requirement\":\"要求").append(i).append("\",\"hit\":true,\"score\":80}");
        }
        builder.append("]}");
        assertThat(JdEnhancement.normalizeHits(mapper, mapper.readTree(builder.toString()))).hasSize(12);
    }

    @Test
    void 无效输入规整为空数组() {
        assertThat(JdEnhancement.normalizeHits(mapper, null).isEmpty()).isTrue();
        assertThat(JdEnhancement.normalizeHits(mapper, mapper.nullNode()).isEmpty()).isTrue();
        assertThat(JdEnhancement.normalizeHits(mapper, mapper.createObjectNode()).isEmpty()).isTrue();
    }

    @Test
    void 格式化题目来源为展示文案() {
        assertThat(JdEnhancement.formatSources(List.of(
                Map.of("type", "BANK", "count", 3, "detail", "场景「Java 基础」推送 3 题"),
                Map.of("type", "JD_DRIVEN"),
                null,
                Map.of("detail", "场景「Java 基础」推送 3 题"))))
                .containsExactly("场景「Java 基础」推送 3 题", "JD_DRIVEN");
        assertThat(JdEnhancement.formatSources(null)).isEmpty();
    }

    @Test
    void 合并增强段到报告JSON() throws Exception {
        JsonNode data = mapper.readTree("{\"total_score\":80,\"strengths\":[]}");
        JsonNode hits = JdEnhancement.normalizeHits(mapper, mapper.readTree(
                "{\"jd_hits\":[{\"requirement\":\"熟悉分布式事务\",\"hit\":true,\"score\":80,\"comment\":\"[01:00] 提到\"}]}"));
        JdEnhancement.mergeEnhancement(mapper, data, hits, List.of("场景「Java 基础」推送 3 题"));
        assertThat(data.at("/jdHits/0/requirement").asText()).isEqualTo("熟悉分布式事务");
        assertThat(data.at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
        assertThat(data.at("/total_score").asInt()).isEqualTo(80);
    }

    @Test
    void 空增强段与非对象结果不合并() throws Exception {
        JsonNode data = mapper.readTree("{\"total_score\":80}");
        JdEnhancement.mergeEnhancement(mapper, data, mapper.createArrayNode(), List.of());
        assertThat(data.has("jdHits")).isFalse();
        assertThat(data.has("sources")).isFalse();
        JsonNode arrayData = mapper.readTree("[1,2]");
        JdEnhancement.mergeEnhancement(mapper, arrayData, null, List.of("x"));
        assertThat(arrayData.isArray()).isTrue();
    }

    @Test
    void 命中分析提示词包含全部要求点与转写() {
        String prompt = JdEnhancement.buildHitsUserPrompt(List.of("熟悉分布式事务（必须）"), "[01:00][我] ……");
        assertThat(prompt).contains("1. 熟悉分布式事务（必须）").contains("[01:00][我]").contains("命中分析 JSON");
    }

    @Test
    void 超长字段截断到200字符() {
        assertThat(JdEnhancement.truncate("长".repeat(300))).hasSize(200);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl report-service test -Dtest="JdEnhancementTest"`（cwd: `springcloud-v2`）
Expected: 编译错误——`JdEnhancement` 类不存在、`ReportService.JD_HITS_SYSTEM` 不存在（提示词用例）。

- [ ] **Step 3: 实现 JdEnhancement**

创建 `springcloud-v2/services/report-service/src/main/java/com/aiinterview/v2/report/service/JdEnhancement.java`：

```java
package com.aiinterview.v2.report.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 报告增强段（jdHits/sources）的纯函数集合：
 * JD 要求点提取（计划② analysisJson §2.2）、命中分析提示词组装、模型输出规整、
 * 题目来源格式化（interview metadata 透传）、合并进主评估 JSON。
 * 字段名是计划⑤ report 页渲染合同（Task 4 契约守护测试锁定）；任何一步失败由调用方吞掉后缺省。
 */
public final class JdEnhancement {

    public static final String JD_HITS_FIELD = "jdHits";
    public static final String SOURCES_FIELD = "sources";

    private static final int MAX_HITS = 12;
    private static final int MAX_TEXT_CHARS = 200;

    private JdEnhancement() {
    }

    /** 从 JD 分析提取要求点列表："text（priority）"，priority 缺失只取 text；空 text 剔除。 */
    public static List<String> extractRequirements(JsonNode analysis) {
        List<String> requirements = new ArrayList<>();
        if (analysis == null || analysis.isNull() || !analysis.isObject()) {
            return requirements;
        }
        for (JsonNode item : analysis.path("requirements")) {
            if (!item.isObject()) {
                continue;
            }
            String text = item.path("text").asText("").trim();
            if (text.isEmpty()) {
                continue;
            }
            String priority = item.path("priority").asText("").trim();
            requirements.add(truncate(priority.isEmpty() ? text : text + "（" + priority + "）"));
        }
        return requirements;
    }

    /** 命中分析 user 提示词：要求点逐条编号 + 整场转写。 */
    public static String buildHitsUserPrompt(List<String> requirements, String transcript) {
        StringBuilder builder = new StringBuilder("【JD 要求点】（逐条判断命中情况）：\n");
        for (int i = 0; i < requirements.size(); i++) {
            builder.append(i + 1).append(". ").append(requirements.get(i)).append('\n');
        }
        builder.append("\n【整场转写】：\n")
                .append(transcript == null || transcript.isBlank() ? "（无）" : transcript)
                .append("\n\n请输出命中分析 JSON。");
        return builder.toString();
    }

    /**
     * 规整模型输出为合同形状：requirement 非空才保留；hit 取显式布尔否则按 score>=60 判定；
     * score clamp 到 0-100（显式 hit 时缺省 60、否则 0）；空 comment 归一为空串；最多 MAX_HITS 条。
     */
    public static JsonNode normalizeHits(ObjectMapper mapper, JsonNode raw) {
        ArrayNode hits = mapper.createArrayNode();
        if (raw == null || raw.isNull() || !raw.isObject()) {
            return hits;
        }
        for (JsonNode item : raw.path("jd_hits")) {
            if (!item.isObject()) {
                continue;
            }
            String requirement = truncate(item.path("requirement").asText("").trim());
            if (requirement.isEmpty()) {
                continue;
            }
            boolean declaredHit = item.path("hit").asBoolean(false);
            int score = Math.max(0, Math.min(100, item.path("score").asInt(declaredHit ? 60 : 0)));
            boolean hit = item.path("hit").isBoolean() ? declaredHit : score >= 60;
            ObjectNode normalized = mapper.createObjectNode();
            normalized.put("requirement", requirement);
            normalized.put("hit", hit);
            normalized.put("score", score);
            normalized.put("comment", truncate(item.path("comment").asText("").trim()));
            hits.add(normalized);
            if (hits.size() >= MAX_HITS) {
                break;
            }
        }
        return hits;
    }

    /** metadata sources → 报告展示文案数组：取 detail（缺省用 type）去重；入参 null 返回空。 */
    public static List<String> formatSources(List<Map<String, Object>> metadataSources) {
        List<String> labels = new ArrayList<>();
        if (metadataSources == null) {
            return labels;
        }
        for (Map<String, Object> item : metadataSources) {
            if (item == null) {
                continue;
            }
            String detail = String.valueOf(item.getOrDefault("detail", "")).trim();
            String type = String.valueOf(item.getOrDefault("type", "")).trim();
            String label = detail.isEmpty() ? type : detail;
            if (!label.isEmpty() && !labels.contains(label)) {
                labels.add(label);
            }
        }
        return labels;
    }

    /** 合并增强段：data 非 ObjectNode（模型输出非对象）静默跳过；空段不写键。 */
    public static void mergeEnhancement(ObjectMapper mapper, JsonNode data, JsonNode jdHits, List<String> sources) {
        if (!(data instanceof ObjectNode target)) {
            return;
        }
        if (jdHits != null && jdHits.isArray() && !jdHits.isEmpty()) {
            target.set(JD_HITS_FIELD, jdHits);
        }
        if (sources != null && !sources.isEmpty()) {
            ArrayNode nodes = mapper.createArrayNode();
            sources.forEach(nodes::add);
            target.set(SOURCES_FIELD, nodes);
        }
    }

    static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_TEXT_CHARS ? value : value.substring(0, MAX_TEXT_CHARS);
    }
}
```

修改 `ReportService.java`：在 `EVALUATION_USER_TMPL` 常量声明之后追加（与评估提示词并列）：

```java
    /** JD 命中分析专用提示词（有关联申请且 JD 分析含要求点时的第二次 AI 调用；失败缺省不影响主报告）。 */
    static final String JD_HITS_SYSTEM = """
            你是资深技术面试评估专家。基于整场面试转写，逐条判断候选人对目标职位 JD 要求点的命中情况。
            原则：
            - 只依据转写内容判断；转写中没有相关表现的要求点判为未命中，禁止编造依据
            - score 为 0-100 整数，≥60 视为命中（hit=true）；comment 必须引用转写中的原句或时间点，未命中时说明缺失的表现
            - 顺序与输入要求点一致，逐条覆盖，不增不减

            只输出一个 JSON 对象，结构如下（不要输出任何其他文本）：
            {
              "jd_hits": [
                {"requirement": "JD 要求点原句", "hit": true, "score": 80, "comment": "依据（引用转写原句或时间点）"}
              ]
            }""";
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl report-service test`（cwd: `springcloud-v2`）
Expected: `JdEnhancementTest` 10 用例、既有 `ReportServiceTest` 4 用例全部通过。

- [ ] **Step 5: 提交**

```powershell
git add springcloud-v2/services/report-service; git commit -m "feat(report): JD 命中分析与题目来源增强段的纯函数与提示词"
```

---

### Task 3: report-service 生成流程集成（career JD 上下文 + 缺省语义）

**Files:**
- Modify: `springcloud-v2/services/report-service/src/main/java/com/aiinterview/v2/report/ReportServiceApplication.java`
- Modify: `springcloud-v2/services/report-service/src/main/java/com/aiinterview/v2/report/client/InterviewClient.java`
- Modify: `springcloud-v2/services/report-service/src/main/java/com/aiinterview/v2/report/service/ReportService.java`
- Create: `springcloud-v2/services/report-service/src/test/java/com/aiinterview/v2/report/service/ReportJdEnhancementFlowTest.java`

**Interfaces:**
- Consumes: 计划① Task 2 `CareerInternalClient.applicationStatus(applicationId, userId)`（`position.analysis()` 为 JD 分析节点，`position`/`analysis` 可空）；Task 1 的 `InterviewDetailView.sources`（经 `GET /internal/interviews/{id}` 透出）；Task 2 `JdEnhancement` 与 `JD_HITS_SYSTEM`；现有 `ReportJson.extract`、`AiClient.ChatCommand`。
- Produces（跨计划合同）: `reportJson` 增强段最终 schema（Produces 汇总第 2 节）；`ReportService` 构造器 8 依赖形态（新增 `careerClient` 第 6 参）；`InterviewClient.Detail` 4 参 / `InterviewPayload` 6 参 record（report-service 侧反序列化合同）。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/report-service/src/test/java/com/aiinterview/v2/report/service/ReportJdEnhancementFlowTest.java`：

```java
package com.aiinterview.v2.report.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerApplicationStatusPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.report.client.AiClient;
import com.aiinterview.v2.report.client.InterviewClient;
import com.aiinterview.v2.report.client.InterviewClient.InterviewPayload;
import com.aiinterview.v2.report.client.InterviewClient.UtterancePayload;
import com.aiinterview.v2.report.client.KnowledgeClient;
import com.aiinterview.v2.report.client.QuotaClient;
import com.aiinterview.v2.report.client.QuotaClient.QuotaView;
import com.aiinterview.v2.report.messaging.ReportQueuePublisher;
import com.aiinterview.v2.report.repository.ReportRepository;
import com.aiinterview.v2.report.service.ReportService.ReportView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 报告增强段集成行为：关联申请 → JD 命中分析；任一环节失败 → 缺省且主报告不受影响（向后兼容）。 */
class ReportJdEnhancementFlowTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final ReportRepository reports = mock(ReportRepository.class);
    private final InterviewClient interviewClient = mock(InterviewClient.class);
    private final AiClient aiClient = mock(AiClient.class);
    private final KnowledgeClient knowledgeClient = mock(KnowledgeClient.class);
    private final QuotaClient quotaClient = mock(QuotaClient.class);
    private final CareerInternalClient careerClient = mock(CareerInternalClient.class);

    @SuppressWarnings("unchecked")
    private ReportService newService() {
        ObjectProvider<ReportQueuePublisher> publisher = mock(ObjectProvider.class);
        Mockito.doReturn(null).when(publisher).getIfAvailable();
        return new ReportService(reports, interviewClient, aiClient, knowledgeClient, quotaClient,
                careerClient, publisher, mapper, false, 20000, 4, "");
    }

    /** 关联申请的完成场面试：applicationId=app-1，metadata sources 一条 BANK 来源；转写一条候选人回答。 */
    private void stubLinkedInterview() throws Exception {
        when(reports.findById("i-1")).thenReturn(Optional.empty());
        when(reports.save(Mockito.any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(quotaClient.debit(anyString(), any())).thenReturn(ApiResponse.ok(new QuotaView(0, 1)));
        when(interviewClient.detail("i-1")).thenReturn(ApiResponse.ok(new InterviewClient.Detail(
                new InterviewPayload("i-1", "Java 后端模拟面试", "FINISHED", "", 600, "app-1"),
                List.of(new UtterancePayload("u1", 1, "me", "我用两阶段提交保证了分布式一致性", 0, 1000)),
                List.of(),
                List.of(Map.of("type", "BANK", "count", 3, "detail", "场景「Java 基础」推送 3 题")))));
    }

    private void stubCareerAnalysis() throws Exception {
        when(careerClient.applicationStatus("app-1", "u-1")).thenReturn(ApiResponse.ok(
                new CareerApplicationStatusPayload("app-1", "INTERVIEWING", null, null,
                        new CareerPositionPayload("p-1", "u-1", null, null, "Java 后端", "jd原文",
                                mapper.readTree("{\"requirements\":[{\"text\":\"熟悉分布式事务\",\"priority\":\"必须\"}]}"),
                                "OPEN"),
                        List.of(), List.of())));
    }

    /** 按调用顺序 stub chat：第 1 次为主评估，第 2 次（如有）为命中分析。 */
    private void stubAiSequence(String... contents) {
        ApiResponse<AiClient.ChatResponse>[] responses = new ApiResponse[contents.length];
        for (int i = 0; i < contents.length; i++) {
            responses[i] = ApiResponse.ok(new AiClient.ChatResponse(contents[i]));
        }
        when(aiClient.chat(any())).thenReturn(responses[0],
                Arrays.copyOfRange(responses, 1, responses.length));
    }

    @Test
    void 关联申请时报告包含jdHits与sources() throws Exception {
        stubLinkedInterview();
        stubCareerAnalysis();
        stubAiSequence(
                "{\"total_score\":80}",
                "{\"jd_hits\":[{\"requirement\":\"熟悉分布式事务（必须）\",\"hit\":true,\"score\":85,\"comment\":\"[00:01] 提到两阶段提交\"}]}");
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().at("/jdHits/0/requirement").asText()).isEqualTo("熟悉分布式事务（必须）");
        assertThat(view.report().at("/jdHits/0/hit").asBoolean()).isTrue();
        assertThat(view.report().at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void career不可用时仅缺省jdHits不影响主报告() throws Exception {
        stubLinkedInterview();
        when(careerClient.applicationStatus("app-1", "u-1")).thenThrow(new RuntimeException("career down"));
        stubAiSequence("{\"total_score\":75}");
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().has("jdHits")).isFalse();
        assertThat(view.report().at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void 职位无JD分析时跳过命中分析() throws Exception {
        stubLinkedInterview();
        when(careerClient.applicationStatus("app-1", "u-1")).thenReturn(ApiResponse.ok(
                new CareerApplicationStatusPayload("app-1", "INTERVIEWING", null, null,
                        new CareerPositionPayload("p-1", "u-1", null, null, "Java 后端", "jd原文", null, "OPEN"),
                        List.of(), List.of())));
        stubAiSequence("{\"total_score\":75}");
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().has("jdHits")).isFalse();
        assertThat(view.report().at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
        Mockito.verify(aiClient, Mockito.times(1)).chat(any());
    }

    @Test
    void 命中分析AI失败时缺省且主报告正常() throws Exception {
        stubLinkedInterview();
        stubCareerAnalysis();
        when(aiClient.chat(any()))
                .thenReturn(ApiResponse.ok(new AiClient.ChatResponse("{\"total_score\":75}")))
                .thenThrow(new RuntimeException("ai down"));
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().has("jdHits")).isFalse();
        assertThat(view.report().at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void 未关联申请时不调用career且无增强段() throws Exception {
        when(reports.findById("i-1")).thenReturn(Optional.empty());
        when(reports.save(Mockito.any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(quotaClient.debit(anyString(), any())).thenReturn(ApiResponse.ok(new QuotaView(0, 1)));
        when(interviewClient.detail("i-1")).thenReturn(ApiResponse.ok(new InterviewClient.Detail(
                new InterviewPayload("i-1", "自由面试", "FINISHED", "", 300, null),
                List.of(new UtterancePayload("u1", 1, "me", "自我介绍", 0, 1000)),
                List.of(), null)));
        stubAiSequence("{\"total_score\":70}");
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().has("jdHits")).isFalse();
        assertThat(view.report().has("sources")).isFalse();
        Mockito.verifyNoInteractions(careerClient);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl report-service test -Dtest="ReportJdEnhancementFlowTest"`（cwd: `springcloud-v2`）
Expected: 编译错误——`ReportService` 构造器无 8 参形态（缺 `careerClient`）、`InterviewClient.Detail` 无 4 参构造、`InterviewPayload` 无 6 参构造。

- [ ] **Step 3: 主类 Feign 扫描 + 客户端 record 扩展**

修改 `ReportServiceApplication.java`：

```java
@SpringBootApplication
@EnableDiscoveryClient
@EnableFeignClients(basePackages = {"com.aiinterview.v2.report", "com.aiinterview.v2.common.feign"})
public class ReportServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(ReportServiceApplication.class, args);
    }
}
```

修改 `InterviewClient.java` 的两个 record（按字段名反序列化 interview-service 响应，新增字段向后兼容）：

```java
    record Detail(InterviewPayload interview, List<UtterancePayload> utterances, List<AnswerPayload> answers,
                  List<Map<String, Object>> sources) {
    }

    record InterviewPayload(String id, String title, String status, String scenarioId, double durationSec,
                            String applicationId) {
    }
```

- [ ] **Step 4: ReportService 集成**

修改 `ReportService.java`：

1. imports 追加 `com.aiinterview.v2.common.feign.client.CareerInternalClient`（`InterviewPayload` 已有）。
2. 字段声明区（`quotaClient` 之后）追加，构造器插入参数（`quotaClient` 之后）并赋值：

```java
    private final CareerInternalClient careerClient;
```

```java
    public ReportService(ReportRepository reports, InterviewClient interviewClient, AiClient aiClient,
                         KnowledgeClient knowledgeClient, QuotaClient quotaClient,
                         CareerInternalClient careerClient,
                         ObjectProvider<ReportQueuePublisher> publisherProvider, ObjectMapper objectMapper,
                         @Value("${ai.mq.enabled:false}") boolean mqEnabled,
                         @Value("${ai.report.max-transcript-chars:20000}") int maxTranscriptChars,
                         @Value("${ai.report.rag-top-k:4}") int ragTopK,
                         @Value("${ai.report.model:}") String reportModel) {
        this.reports = reports;
        this.interviewClient = interviewClient;
        this.aiClient = aiClient;
        this.knowledgeClient = knowledgeClient;
        this.quotaClient = quotaClient;
        this.careerClient = careerClient;
        this.publisherProvider = publisherProvider;
        this.objectMapper = objectMapper;
        this.mqEnabled = mqEnabled;
        this.maxTranscriptChars = maxTranscriptChars;
        this.ragTopK = ragTopK;
        this.reportModel = reportModel;
    }
```

3. `chat` 方法参数化（system 由调用方传入），签名与实现替换为：

```java
    private String chat(String system, String userPrompt) {
        try {
            var response = aiClient.chat(new AiClient.ChatCommand(system, userPrompt, true,
                    4096, 0.2, reportModel == null || reportModel.isBlank() ? null : reportModel));
            if (response == null || !response.success() || response.data() == null
                    || response.data().content() == null || response.data().content().isBlank()) {
                throw new BusinessException(503, "AI_UNAVAILABLE", "AI 服务未返回有效内容");
            }
            return response.data().content();
        } catch (FeignException e) {
            throw new BusinessException(503, "AI_UNAVAILABLE", "AI 服务暂不可用（" + e.status() + "）");
        }
    }
```

4. `generateSync` 中（`String userPrompt = ...` 到 `report.markReady(...)` 一段）做两处替换——主评估调用改为传 system、JSON 提取后追加增强段调用：

```java
            String ragContext = scenarioBlock + (rag.context().isBlank() ? "（无）" : rag.context());
            String userPrompt = EVALUATION_USER_TMPL.formatted(position, transcript, ragContext);
            String raw = chat(EVALUATION_SYSTEM, userPrompt);

            JsonNode data = ReportJson.extract(objectMapper, raw);
            applyEnhancement(userId, interview, detail.sources(), transcript, data);
            int totalScore = data.path("total_score").asInt(0);
            report.markReady(totalScore, objectMapper.writeValueAsString(data),
                    reportModel == null || reportModel.isBlank() ? "default" : reportModel);
            reports.save(report);
            return toView(report);
```

5. 在 `chat` 方法之后追加三个私有方法：

```java
    /**
     * 追加可选增强段（jdHits/sources）：任一步失败仅缺省，不影响主报告（向后兼容）。
     * jdHits：面试关联申请时经 career-service 取 JD 分析 → 第二次 AI 调用生成命中分析；
     * sources：interview metadata 的题目来源透传为展示文案数组（不依赖 AI）。
     */
    private void applyEnhancement(String userId, InterviewPayload interview,
                                  List<Map<String, Object>> metadataSources, String transcript, JsonNode data) {
        String applicationId = interview == null ? null : interview.applicationId();
        try {
            JsonNode jdHits = null;
            if (applicationId != null && !applicationId.isBlank()) {
                JsonNode analysis = fetchJdAnalysis(applicationId, userId);
                List<String> requirements = JdEnhancement.extractRequirements(analysis);
                if (!requirements.isEmpty()) {
                    jdHits = generateJdHits(requirements, transcript);
                }
            }
            JdEnhancement.mergeEnhancement(objectMapper, data, jdHits,
                    JdEnhancement.formatSources(metadataSources));
        } catch (Exception e) {
            log.debug("报告增强段生成失败（缺省不影响主报告）interviewId={}: {}",
                    interview == null ? "" : interview.id(), e.getMessage());
        }
    }

    /** 关联申请的职位 JD 分析节点；申请不存在/无职位/未解析/career 不可用一律返回 null。 */
    private JsonNode fetchJdAnalysis(String applicationId, String userId) {
        try {
            var response = careerClient.applicationStatus(applicationId, userId);
            if (response == null || !response.success() || response.data() == null
                    || response.data().position() == null) {
                return null;
            }
            return response.data().position().analysis();
        } catch (Exception e) {
            log.debug("JD 分析读取失败 applicationId={}: {}", applicationId, e.getMessage());
            return null;
        }
    }

    /** 第二次 AI 调用生成命中分析并规整；AI 不可用或输出不可解析返回 null（缺省）。 */
    private JsonNode generateJdHits(List<String> requirements, String transcript) {
        try {
            String raw = chat(JD_HITS_SYSTEM, JdEnhancement.buildHitsUserPrompt(requirements, transcript));
            return JdEnhancement.normalizeHits(objectMapper, ReportJson.extract(objectMapper, raw));
        } catch (Exception e) {
            log.debug("JD 命中分析生成失败（报告保持缺省）: {}", e.getMessage());
            return null;
        }
    }
```

> 注意：申请被删除的场景不会走到 career 404——计划① Task 10 删申请时已调用 `POST /internal/interviews/detach-application` 置空 `applicationId`；此处对 career 不可用/数据缺失一律缺省。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl report-service test`（cwd: `springcloud-v2`）
Expected: `ReportJdEnhancementFlowTest` 5 用例、`JdEnhancementTest` 10 用例、既有 `ReportServiceTest` 4 用例全部通过。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/report-service; git commit -m "feat(report): 报告生成集成 JD 命中分析与题目来源增强段（失败缺省向后兼容）"
```

---

### Task 4: reportJson 增强段契约守护 + 全量回归

**Files:**
- Create: `springcloud-v2/services/report-service/src/test/java/com/aiinterview/v2/report/service/ReportEnhancementContractTest.java`
- 无其他文件修改（验证 Task）。

**Interfaces:**
- Consumes: Task 2/3 全部产出（`JdEnhancement` 常量与纯函数、`ReportService.JD_HITS_SYSTEM`）。
- Produces: 契约守护测试——`reportJson` 增强段字段名、元素键、sources 元素类型、提示词输出键一旦漂移立即失败（对齐计划① `InternalClientsContractTest`、计划② 端点契约守护风格）；本测试即"最终合同"的机器可读形态。

- [ ] **Step 1: 编写契约守护测试**

创建 `springcloud-v2/services/report-service/src/test/java/com/aiinterview/v2/report/service/ReportEnhancementContractTest.java`：

```java
package com.aiinterview.v2.report.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * reportJson 增强段契约守护（计划⑤ report 页渲染合同——最终版本）：
 * 字段名/元素键/sources 元素类型/提示词输出键一旦漂移，此测试立即失败。
 */
class ReportEnhancementContractTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 增强段字段名锁定() {
        assertThat(JdEnhancement.JD_HITS_FIELD).isEqualTo("jdHits");
        assertThat(JdEnhancement.SOURCES_FIELD).isEqualTo("sources");
    }

    @Test
    void 增强段JSON形状符合计划⑤渲染合同() throws Exception {
        var hits = JdEnhancement.normalizeHits(mapper, mapper.readTree(
                "{\"jd_hits\":[{\"requirement\":\"熟悉分布式事务\",\"hit\":true,\"score\":80,\"comment\":\"[01:00] 提到\"}]}"));
        var data = mapper.createObjectNode();
        JdEnhancement.mergeEnhancement(mapper, data, hits,
                JdEnhancement.formatSources(List.of(Map.of("type", "BANK", "detail", "场景「Java 基础」推送 3 题"))));
        assertThat(data.at("/jdHits/0").fieldNames())
                .containsExactlyInAnyOrder("requirement", "hit", "score", "comment");
        assertThat(data.at("/jdHits/0/hit").isBoolean()).isTrue();
        assertThat(data.at("/jdHits/0/score").isInt()).isTrue();
        assertThat(data.at("/sources/0").isTextual()).isTrue();
    }

    @Test
    void 命中分析提示词锁定输出键() {
        assertThat(ReportService.JD_HITS_SYSTEM)
                .contains("\"jd_hits\"")
                .contains("\"requirement\"")
                .contains("\"hit\"")
                .contains("\"score\"")
                .contains("\"comment\"");
    }
}
```

- [ ] **Step 2: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl report-service test -Dtest="ReportEnhancementContractTest"`（cwd: `springcloud-v2`）
Expected: 3 用例全部通过（守护的是 Task 2/3 已实现合同；若失败说明合同已被无意改动，回查实现）。

- [ ] **Step 3: 全量回归**

Run: `npm run java:test`（cwd: `springcloud-v2`）
Expected: 全部模块测试通过——重点确认 interview-service（计划①关联回归、本计划 metadata）、report-service（主评估路径不变）、common-feign（客户端契约未动）。

- [ ] **Step 4: 提交**

```powershell
git add springcloud-v2/services/report-service; git commit -m "test(report): 锁定报告增强段 jdHits/sources 契约并全量回归"
```

---

### Task 5: interview-service 面试中 AI 参考回答注入职位 JD 上下文

> 本任务仅依赖 Task 1 与计划①（CareerInternalClient），可与 Task 2~4 并行实施；实施后需重跑 Task 4 Step 3 的全量回归。

**Files:**
- Create: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/ai/CareerContext.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/ws/InterviewSession.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/ai/Coach.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/service/InterviewService.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/ws/InterviewWebSocketHandler.java`
- Modify: `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/InterviewServiceApplication.java`
- Test: `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/ai/CareerContextTest.java`
- Test: `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/service/InterviewCareerSourcesTest.java`

**Interfaces:**
- Consumes: 计划① `CareerInternalClient.applicationStatus(applicationId, userId)` → `ApiResponse<CareerApplicationStatusPayload>`（`position().analysis()` 为 JD 分析 JsonNode，schema 见计划② Produces §2.2：`requirements[].text/priority`、`techStack[]`、`focusPoints[]`）；Task 1 的 `QuestionSources.TYPE_JD_DRIVEN`、`InterviewService.parseSources`、`Interview.recordSources`。
- Produces: 见 Produces 汇总第 5 节。

- [ ] **Step 1: 编写失败测试**

创建 `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/ai/CareerContextTest.java`：

```java
package com.aiinterview.v2.interview.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** JD 上下文提取与合并的纯函数合同（Produces 第 5 节）。 */
class CareerContextTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 提取要求点技术栈与考察点() throws Exception {
        var analysis = mapper.readTree("""
                {"requirements":[{"text":"熟悉分布式事务","priority":"必须"},{"text":"英语读写","priority":"加分"}],
                 "techStack":["Java","Redis"],"focusPoints":["高并发场景设计"]}
                """);
        String context = CareerContext.build(analysis);
        assertThat(context)
                .contains("【职位要求】").contains("1. 熟悉分布式事务（必须）").contains("2. 英语读写（加分）")
                .contains("【技术栈】Java、Redis")
                .contains("【考察点】高并发场景设计");
    }

    @Test
    void 优先级缺失时只取要求文本() throws Exception {
        var analysis = mapper.readTree("{\"requirements\":[{\"text\":\"熟悉 JVM\"}]}");
        assertThat(CareerContext.build(analysis)).contains("1. 熟悉 JVM").doesNotContain("（");
    }

    @Test
    void 空节点或缺失键返回空串() {
        assertThat(CareerContext.build(null)).isEmpty();
        assertThat(CareerContext.build(mapper.createObjectNode())).isEmpty();
    }

    @Test
    void 输出截断至1600字符() throws Exception {
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            longText.append("这是一个非常长的要求点内容").append(i).append("；");
        }
        var analysis = mapper.readTree("{\"requirements\":[{\"text\":\"" + longText + "\"}]}");
        assertThat(CareerContext.build(analysis).length()).isLessThanOrEqualTo(1600);
    }

    @Test
    void 合并时空注入段保持RAG不变() {
        assertThat(CareerContext.combine("", "RAG上下文")).isEqualTo("RAG上下文");
        assertThat(CareerContext.combine(null, "RAG上下文")).isEqualTo("RAG上下文");
        assertThat(CareerContext.combine("【职位要求】x", "RAG上下文"))
                .isEqualTo("【职位要求】x\n\nRAG上下文");
    }
}
```

创建 `springcloud-v2/services/interview-service/src/test/java/com/aiinterview/v2/interview/service/InterviewCareerSourcesTest.java`：

```java
package com.aiinterview.v2.interview.service;

import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.repository.AnswerRepository;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.repository.UtteranceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** JD_DRIVEN 来源追加：追加语义（区别于 recordQuestionSources 的幂等跳过）、type 去重、no-op 条件。 */
class InterviewCareerSourcesTest {

    private final InterviewService service = new InterviewService(
            Mockito.mock(InterviewRepository.class), Mockito.mock(UtteranceRepository.class),
            Mockito.mock(AnswerRepository.class), Mockito.mock(QuotaGateway.class),
            Mockito.mock(ReportGateway.class), new ObjectMapper(), "./data/audio");

    @Test
    void 未记录来源时追加JD_DRIVEN() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        service.appendCareerSources(interview, true);
        List<Map<String, Object>> sources = service.parseSources(interview);
        assertThat(sources).hasSize(1);
        assertThat(sources.get(0)).containsEntry("type", QuestionSources.TYPE_JD_DRIVEN);
        assertThat(String.valueOf(sources.get(0).get("detail")))
                .isEqualTo("已按职位 JD 要求点增强 AI 参考回答");
    }

    @Test
    void 已有BANK来源时追加而非覆盖() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        service.recordQuestionSources(interview, "Java 基础", 3);
        service.appendCareerSources(interview, true);
        List<Map<String, Object>> sources = service.parseSources(interview);
        assertThat(sources).hasSize(2);
        assertThat(sources.get(0)).containsEntry("type", QuestionSources.TYPE_BANK);
        assertThat(sources.get(1)).containsEntry("type", QuestionSources.TYPE_JD_DRIVEN);
    }

    @Test
    void 重复追加按type去重() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        service.appendCareerSources(interview, true);
        service.appendCareerSources(interview, true);
        assertThat(service.parseSources(interview)).hasSize(1);
    }

    @Test
    void 未关联申请或标记为假时不写() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        service.appendCareerSources(interview, true);
        assertThat(interview.getMetadata()).isNull();
        Interview linked = Interview.start("i-2", "u-1", "模拟面试", "s-1", "app-1", null);
        service.appendCareerSources(linked, false);
        assertThat(linked.getMetadata()).isNull();
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -f services/pom.xml -pl interview-service test -Dtest="CareerContextTest,InterviewCareerSourcesTest"`（cwd: `springcloud-v2`）
Expected: 编译错误——`CareerContext` 类不存在、`InterviewService` 无 `appendCareerSources`。

- [ ] **Step 3: 实现 CareerContext**

创建 `springcloud-v2/services/interview-service/src/main/java/com/aiinterview/v2/interview/ai/CareerContext.java`：

```java
package com.aiinterview.v2.interview.ai;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 面试中 AI 参考回答的职位 JD 上下文（spec 第 4 节"模拟面试出题增强"）。
 * 纯函数：从 JD 分析 JSON（计划② Produces §2.2）提取要求点/技术栈/考察点摘要。
 * 简历 profile 摘要暂不注入（CareerApplicationStatusPayload 未携带 resumeId，见"范围边界"第 2 条）。
 */
public final class CareerContext {

    private static final int MAX_CHARS = 1600;

    private CareerContext() {
    }

    /** 提取 JD 摘要；analysis 为 null 或无有效内容时返回空串（不注入）。 */
    public static String build(JsonNode analysis) {
        if (analysis == null || !analysis.isObject()) {
            return "";
        }
        StringBuilder context = new StringBuilder();
        appendRequirements(context, analysis.path("requirements"));
        appendList(context, "【技术栈】", analysis.path("techStack"));
        appendList(context, "【考察点】", analysis.path("focusPoints"));
        String result = context.toString().trim();
        return result.length() > MAX_CHARS ? result.substring(0, MAX_CHARS) : result;
    }

    /** 合并 JD 段与 RAG 段；JD 段为空时保持 RAG 原样（旧行为）。 */
    public static String combine(String careerContext, String ragContext) {
        if (careerContext == null || careerContext.isBlank()) {
            return ragContext == null ? "" : ragContext;
        }
        return careerContext + "\n\n" + (ragContext == null ? "" : ragContext);
    }

    private static void appendRequirements(StringBuilder context, JsonNode requirements) {
        if (!requirements.isArray() || requirements.isEmpty()) {
            return;
        }
        StringBuilder line = new StringBuilder("【职位要求】");
        int index = 1;
        for (JsonNode requirement : requirements) {
            String text = requirement.path("text").asText("").trim();
            if (text.isEmpty()) {
                continue;
            }
            String priority = requirement.path("priority").asText("").trim();
            line.append("\n").append(index++).append(". ").append(text);
            if (!priority.isEmpty()) {
                line.append("（").append(priority).append("）");
            }
        }
        if (index > 1) {
            context.append(line).append("\n");
        }
    }

    private static void appendList(StringBuilder context, String title, JsonNode items) {
        if (!items.isArray() || items.isEmpty()) {
            return;
        }
        StringBuilder line = new StringBuilder(title);
        boolean first = true;
        for (JsonNode item : items) {
            String text = item.asText("").trim();
            if (text.isEmpty()) {
                continue;
            }
            line.append(first ? "" : "、").append(text);
            first = false;
        }
        if (!first) {
            context.append(line).append("\n");
        }
    }
}
```

- [ ] **Step 4: Coach 注入 + Session 字段 + WS 接线 + 来源追加 + 主类 Feign**

修改 `InterviewSession.java`：在 `coachTask` 字段声明之后追加：

```java
    private volatile String applicationId;

    /** 关联的求职申请（可空，null=未关联，行为与旧版一致）。 */
    public void applicationId(String value) {
        this.applicationId = value;
    }

    public String applicationId() {
        return applicationId;
    }
```

修改 `InterviewService.java`，在 `parseSources` 方法之后追加：

```java
    /**
     * 追加 JD_DRIVEN 来源（Coach 注入成功后调用）：与 recordQuestionSources 的整体幂等跳过不同，
     * 本方法按 type 去重后追加，可叠加在 BANK 来源之上；未关联申请或 jdDriven=false 时 no-op。
     */
    public void appendCareerSources(Interview interview, boolean jdDriven) {
        if (!jdDriven || interview.getApplicationId() == null) {
            return;
        }
        try {
            List<Map<String, Object>> sources = new ArrayList<>(parseSources(interview));
            boolean exists = sources.stream().anyMatch(item ->
                    QuestionSources.TYPE_JD_DRIVEN.equals(String.valueOf(item.get("type"))));
            if (exists) {
                return;
            }
            sources.add(Map.of("type", QuestionSources.TYPE_JD_DRIVEN,
                    "detail", "已按职位 JD 要求点增强 AI 参考回答"));
            interview.recordSources(objectMapper.writeValueAsString(QuestionSources.metadata(sources)));
        } catch (Exception e) {
            log.warn("追加 JD 来源失败 interviewId={}: {}", interview.getId(), e.getMessage());
        }
    }
```

修改 `Coach.java`：

1. imports 追加（`com.aiinterview.v2.common.api.ApiResponse` 原文件已导入，勿重复）：

```java
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.service.InterviewService;
import com.fasterxml.jackson.databind.JsonNode;
```

2. 构造器替换为（追加 3 个参数与字段）：

```java
    private final CareerInternalClient careerClient;
    private final InterviewRepository interviews;
    private final InterviewService interviewService;

    public Coach(AiClient aiClient, KnowledgeClient knowledgeClient, AnswerRepository answers,
                 ObjectMapper objectMapper, CareerInternalClient careerClient,
                 InterviewRepository interviews, InterviewService interviewService) {
        this.aiClient = aiClient;
        this.knowledgeClient = knowledgeClient;
        this.answers = answers;
        this.objectMapper = objectMapper;
        this.careerClient = careerClient;
        this.interviews = interviews;
        this.interviewService = interviewService;
    }
```

3. `answer()` 方法中，将：

```java
            RagContext rag = retrieveRag(session.userId(), question);
            ApiResponse<AnswerResult> response = aiClient.answer(new AnswerCommand(question, rag.context(), 800));
```

替换为：

```java
            RagContext rag = retrieveRag(session.userId(), question);
            String context = CareerContext.combine(careerContext(session), rag.context());
            ApiResponse<AnswerResult> response = aiClient.answer(new AnswerCommand(question, context, 800));
```

4. 在 `retrieveRag` 方法之前追加两个方法：

```java
    /**
     * 取职位 JD 摘要（best-effort）：面试关联申请且 career 可用且 JD 分析含有效内容时返回摘要并
     * 记录 JD_DRIVEN 来源；任一环节失败返回空串（参考回答退回纯 RAG 上下文，旧行为）。
     */
    private String careerContext(InterviewSession session) {
        if (session.applicationId() == null || session.applicationId().isBlank()) {
            return "";
        }
        try {
            ApiResponse<CareerInternalClient.CareerApplicationStatusPayload> status = careerClient
                    .applicationStatus(session.applicationId(), session.userId());
            CareerInternalClient.CareerApplicationStatusPayload data =
                    status == null || !status.success() ? null : status.data();
            if (data == null || data.position() == null || data.position().analysis() == null) {
                return "";
            }
            JsonNode analysis = data.position().analysis();
            String context = CareerContext.build(analysis);
            if (!context.isBlank()) {
                recordJdDriven(session);
            }
            return context;
        } catch (Exception e) {
            log.debug("JD 上下文获取不可用，跳过注入: {}", e.getMessage());
            return "";
        }
    }

    private void recordJdDriven(InterviewSession session) {
        try {
            Interview interview = interviews.findById(session.interviewId()).orElse(null);
            if (interview == null) {
                return;
            }
            interviewService.appendCareerSources(interview, true);
            if (interview.getMetadata() != null) {
                interviews.save(interview);
            }
        } catch (Exception e) {
            log.warn("记录 JD 注入来源失败 session={}: {}", session.interviewId(), e.getMessage());
        }
    }
```

修改 `InterviewWebSocketHandler.java` 的 `start` 方法：在 `InterviewSession session = new InterviewSession(interviewId, userId, wav);` 之后追加一行：

```java
            session.applicationId(interview.getApplicationId());
```

> **计划④先行实施时的合并说明**：④ Task 4 的 `start` 会话创建形如 `Interview interview = reuse != null ? reuse : Interview.start(...)`。此时该行插在 `new InterviewSession(...)` 之后不变，但取值改为 `session.applicationId(interview.getApplicationId());`（reuse 的 Interview 同样带关联字段，逻辑一致）。

修改 `InterviewServiceApplication.java` 的注解（此前 interview-service 不做 Feign 调用，本次启用 common-feign 扫描）：

```java
@EnableFeignClients(basePackages = {"com.aiinterview.v2.interview", "com.aiinterview.v2.common.feign"})
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -f services/pom.xml -pl interview-service test`（cwd: `springcloud-v2`）
Expected: `CareerContextTest` 5 用例、`InterviewCareerSourcesTest` 4 用例、Task 1 `InterviewSourcesTest` 7 用例与既有测试全部通过（未关联申请路径行为不变）。

- [ ] **Step 6: 提交**

```powershell
git add springcloud-v2/services/interview-service; git commit -m "feat(interview): 面试中 AI 参考回答注入职位 JD 要求点并记录 JD_DRIVEN 来源"
```

> 本任务完成后重跑 `npm run java:test` 全量回归（Task 4 Step 3 同款命令），确认 common-feign 契约测试与 report-service 不受影响。

---

## 最终验证（全部 Task 完成后）

- [ ] `mvn -q -f services/pom.xml -pl interview-service test`（cwd: `springcloud-v2`）通过。
- [ ] `mvn -q -f services/pom.xml -pl report-service test`（cwd: `springcloud-v2`）通过。
- [ ] `npm run java:test`（cwd: `springcloud-v2`）全量回归通过。
- [ ] 本地联调冒烟（可选，需本地 PG + Nacos；无 AI key 时命中分析走缺省路径同样是有效验证）：
  1. 建职位（贴 JD）→ AI 解析 → 建申请挂简历 → 面试准备页"关联模拟面试"→ live 开始（start 携带 `application_id`）→ 推送场景题。
  2. 查库 `interviews.metadata` 非空且 `sources[0].type=BANK`；结束面试后 `GET /internal/interviews/{id}`（带 X-Internal-Token）响应含 `sources`。
  3. 触发报告生成（force 或重生成）：有 JD 分析 + AI key → `reportJson` 含 `jdHits`（键 `requirement/hit/score/comment`）与 `sources`；无 AI key / career 不可用 → 报告仍 READY、两段缺省；未关联面试 → 报告与旧版一致（无两段）。
  4. 计划⑤ report 页（如已实施）：关联场出现来源徽章与命中列表，旧场区块隐藏。
  5. Task 5（Coach 注入）：关联申请的模拟面试中向面试官提问（AI key 已配置）→ 参考回答内容对准 JD 要求点；查库 `interviews.metadata.sources` 追加 `JD_DRIVEN` 项；未关联申请的面试回答行为与旧版一致、metadata 恒为 NULL。

## 实施者备注（Implementer Notes）

- **两段缺省语义的边界**：`sources` 不依赖 AI（metadata 透传），它的缺省条件是"出题时未记录 metadata"（未关联申请/无场景题/旧数据）；`jdHits` 的缺省条件是"关联申请但 JD 分析缺失或 AI 失败"。两段互不牵连，合并时分别判空。
- **为什么命中分析单独一次 AI 调用而非并入主评估 prompt**：主评估提示词（`EVALUATION_SYSTEM`）输出结构是所有存量报告的解析合同，扩字段会让无关联场次的报告也受 prompt 变化影响，且命中分析失败会连累主报告。独立调用（`JD_HITS_SYSTEM`）实现失败隔离——这是 spec 第 9 节"AI 失败不卡状态机"在报告侧的等价落地。
- **metadata 幂等**：`recordQuestionSources` 先 `parseSources` 判空再写入——复用接入（计划④ `interview_id` 复用路径）重复 start 不会覆盖首次记录；写入失败仅 warn，面试照常开始。
- **执行顺序守护**：Task 1 编译期依赖计划①的 `Interview.start` 六参重载与 `applicationId` 列；Task 3 编译期依赖计划①的 `CareerInternalClient`。计划①②未实施时本计划会在 Task 1 Step 2 编译失败，属于预期守护，勿绕过。
- **与计划⑤的合同关系**：⑤ Task 12 的 `ReportBody` 假设（`sources: string[]`、`jdHits: {requirement, hit, comment}`）与本计划最终 schema 完全兼容（`score` 为可选新增），⑤无需返工；若⑤想展示命中评分，读 `jdHits[i].score` 即可。
- **Task 5 的注入路径选择**：现网 ws 出题是场景题库静态推送，spec §4"出题上下文注入"落在 Coach 参考回答路径；简历 profile 摘要暂不注入（`CareerApplicationStatusPayload` 未携带 `resumeId`，扩展属计划①合同手术，见"范围边界"第 2 条）。`appendCareerSources` 的追加语义与 `recordQuestionSources` 的幂等跳过是刻意的两种行为：前者叠加在 BANK 之上、按 type 去重，后者保护首次来源不被复用接入覆盖。
- **报告详情对外出口不变**：`ReportView.report` 即 `reportJson` 整体（`JsonNode`），增强段随 JSON 自动透出，`ReportController/InternalReportController` 无需改动。
