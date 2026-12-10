# v2 功能扩展整体设计：知识库增强 / AI 配置组 / 学习中心 / 深度复盘 / 数据看板

日期：2026-12-10
范围：springcloud-v2 全部微服务与 web 前端
前置文档：`2026-12-10-langchain4j-qdrant-dual-kb-design.md`（双知识库已实现，本设计在其上增量扩展）

## 1. 背景与目标

用户提出的 6 项扩展需求：

1. **知识库增强**：用户可添加个人知识库；管理员可添加全局知识库（行业专业知识、面试官专业度文件），让模型成为更专业的 AI 面试官。
2. **AI 配置组**：后台配置多组 AI 配置（base_url/key/model），选择性启用一组。
3. **数据可视化**：后台新增数据看板，支撑运营决策。
4. **学习功能**：知识文章查看（专业技能/面试注意点）+ 答题式刷题（面试题/专业题）。
5. **面试记录增强**：AI 智能复盘找薄弱点；可基于薄弱点发起针对性子模拟面试（挂载在父面试记录下）。
6. **对标成熟产品**：简历优化与 JD 匹配、知识文章专栏、面经分享、错题本、AI 生成题库。

## 2. 现状盘点（复用基础）

已实现、本次直接复用的能力：

| 能力 | 位置 | 说明 |
|---|---|---|
| 双知识库 RAG | knowledge-service（WikiService/DualSearchService） | 全局 wiki（文本条目）+ 用户私有文档，Qdrant 双 collection，关键词回退 |
| 文件解析 | DocumentParser + pdfbox/poi | txt/md/pdf/docx → 纯文本（docx 标题转 Markdown 层级） |
| 切片/向量化 | TextChunker + EmbeddingService + VectorStore | MQ 异步索引，READY/FAILED 状态 |
| 实时面试 RAG | interview-service → `/internal/knowledge/search` | 回答（Coach）已注入双库检索上下文 |
| AI 网关 | ai-service AiGateway（LangChain4j） | chat/embed/ASR，按 baseUrl/apiKey/model 缓存实例 |
| 复盘报告 | report-service（RabbitMQ 消费面试结束事件） | 已有基础报告生成 |
| 管理端 | web `/admin`（6 个 tab）+ admin-service | 概览/用户/方案/场景/配置/AI（单组，env 来源） |
| MinIO/RabbitMQ/Postgres/Qdrant | docker-compose | 全部就绪 |

**架构原则（方案 A）**：不新增微服务。学习/题库并入 knowledge-service；深度复盘扩展 report-service + ai-service；简历匹配放 ai-service；面经分享放 user-service；看板统计放 admin-service。

## 3. 分期规划

| 期 | 内容 | 部署验证 |
|---|---|---|
| 一 | 知识库扩展（全局库文件化 + 个人库增强）+ AI 配置组多组管理 | 期完成后部署验证 |
| 二 | 学习中心（文章专栏/题库刷题/错题本/AI 生成题）+ 简历 JD 匹配 + 面经分享 | 期完成后部署验证 |
| 三 | AI 深度复盘 + 薄弱点针对性子面试（训练树） | 期完成后部署验证 |
| 四 | 数据可视化看板 | 期完成后部署验证 |

每期走：实现 → 编译 → tar 上传服务器部署 → 冒烟验证 → git 提交推送。

## 4. 第 1 期：知识库扩展 + AI 配置组

### 4.1 知识库扩展（knowledge-service）

在双库基础上补齐"文件形态的全局库"与个人库增强：

- `documents` 表加 `scope` 列（`PERSONAL` / `GLOBAL`，存量数据回填 `PERSONAL`）：
  - **GLOBAL 文档**：管理员在后台上传行业专业知识/面试官专业度文件（复用现有上传+解析+索引管道），写入 Qdrant `interview_docs` collection 时 metadata 带 `scope=global`，检索对全员可见。
  - **PERSONAL**：现状不变（owner 过滤）。
- `DualSearchService` 检索合并逻辑：wiki（全局文本条目）+ docs（scope=global 的全局文档，全员可命中）+ docs（scope=personal 且 userId 匹配）。Hit 增加 `source` 取值 `doc`/`wiki` 不变，`doc` 命中即可来自全局或个人文档。
- 权限：全局文档上传/删除/列表管理仅 ADMIN（管理端新界面）；个人库继续用户自助（现有 `/kb` 页面增强展示解析状态与文件大小上限提示，上限 20MB）。
- **面试官专业度注入（新）**：interview-service 开场出题与 ai-service 追问/评价的提示词链路统一增加"全局库 RAG 上下文段"（场景 + 岗位关键词构造检索请求，取 top-5 片段注入系统提示词，标注"以下为行业专业知识参考"）；检索失败静默降级为空，不阻断面试。
- **学习中心复用（为第 2 期铺垫）**：文档与 wiki 条目正文可被文章生成读取（`source_type=KB`）。

### 4.2 AI 配置组（admin-service + ai/knowledge-service）

- 新表（admin schema）：`ai_config_group(id, name, base_url, api_key_enc, chat_model, answer_model, judge_model, asr_model, embed_model, embed_dim, enabled, remark, created_at, updated_at)`。
  - `enabled` 全平台仅一组为 true（启用新组时事务内关闭旧组）。
  - `api_key_enc`：AES-GCM 加密落库，密钥从 `INTERNAL_TOKEN` SHA-256 派生；接口回显只给掩码（`sk-***abc`）。
- admin-service API：`GET/POST/PUT/DELETE /api/v2/admin/ai-configs`、`POST /api/v2/admin/ai-configs/{id}/enable`、`POST /api/v2/admin/ai-configs/{id}/test`（试连通性：调一次 embed 或 chat 最小请求，返回成功/失败与耗时）。
- 消费方式：ai-service / knowledge-service 启动时 + 每 60s 定时从 DB 读 enabled 组（JdbcTemplate 直查共库，避免 Feign 环路），变更时重建 LangChain4j 模型实例（沿用现有按 baseUrl/apiKey/model 缓存，失效即重建）。运行中未启用任何组 → 沿用现有降级行为。
- 种子：首次启动无任何组时，从 `.env` 的 `AI_*` 变量播种一组"默认配置"（enabled=true），保证升级不中断。
- 管理端：`/admin` AI 配置 tab 重做为配置组列表卡片 + 启用开关 + 试连通按钮 + 编辑抽屉。
- `.env` 的 `AI_*` 变量保留作为种子来源，运行时以 DB 为准。

## 5. 第 2 期：学习中心 + 简历匹配 + 面经分享

### 5.1 知识文章专栏（knowledge-service + web `/learn`）

- 新表：`learn_article(id, title, category, tags, content_md, summary, source_type('ADMIN'|'KB'), source_ref_id, view_count, status('DRAFT'|'PUBLISHED'), publish_at, created_at, updated_at)`。
- 管理端新 tab「文章管理」：Markdown textarea + 预览；"从知识库生成"：选全局 wiki 条目或全局文档 → ai-service AI 整理成结构化文章草稿 → 人工审核发布。
- 用户端 `/learn`：文章列表（分类/搜索）+ 详情（Markdown 渲染、阅读计数 Redis 自增）。

### 5.2 题库刷题 + 错题本（knowledge-service + web `/learn/practice`）

- 新表：
  - `quiz_question(id, category, difficulty(1-5), type('SINGLE'|'MULTI'|'SHORT'), stem, options(jsonb), answer, explanation, source('ADMIN'|'AI_GEN'), source_ref_id, status('PENDING_REVIEW'|'PUBLISHED'|'REJECTED'), created_at)`。
  - `quiz_attempt(id, user_id, question_id, answer, correct, ai_score, ai_feedback, created_at)`。
  - `wrong_book(id, user_id, question_id, wrong_count, last_wrong_at, mastered, created_at)`；答错入本，重答正确累计 2 次自动 `mastered`。
- 练习页：顺序刷题 / 按分类 / 错题重刷三种模式；客观题即时判分展示解析；简答题走 ai-service `/internal/ai/quiz-judge`（0-100 分 + 参考答案对比 + 改进建议，≥60 判对）。
- AI 生成题库（管理端）：选全局库文档 → 指定数量/题型/难度 → ai-service 批量生成 → `PENDING_REVIEW` 审核列表（逐题编辑/通过/驳回）。

### 5.3 简历优化与 JD 匹配（ai-service + user-service 存档 + web `/resume`）

- 表：`resume_analysis(id, user_id, resume_doc_id, jd_text, result(jsonb), created_at)`，落在 knowledge-service（简历文档与解析管道在同服务，避免跨服务引用文件）。
- 流程：用户上传简历文件（自动进个人库，复用解析管道）+ 粘贴 JD → ai-service 检索个人库简历内容 + JD → 输出结构化 JSON（匹配总分、逐条匹配/缺口、优化建议）→ 落库展示 → 可一键"针对该 JD 发起模拟面试"（预填场景参数跳转）。

### 5.4 面经分享（user-service + web `/community`）

- 表：`share_post(id, user_id, title, content_md, interview_id(null), view_count, like_count, status('PUBLISHED'|'TAKEN_DOWN'), created_at)`。
- 复盘报告页「生成面经」：AI 将报告整理为面经初稿 → 用户编辑发布；社区页列表/详情/点赞；管理端可下架违规内容。

## 6. 第 3 期：AI 深度复盘 + 薄弱点子面试

### 6.1 深度复盘（report-service + ai-service）

- 新表：`review_finding(id, interview_id, user_id, dimension, tag, severity(1-5), evidence, suggestion, resolved, created_at)`；dimension ∈ {专业知识, 表达逻辑, 深度思考, 项目理解, 反问环节}。
- ai-service 新增 `/internal/ai/review/deep`：输入完整对话 + 场景信息，输出结构化 JSON（逐维度评分、薄弱点列表，每条含 tag/severity/evidence/suggestion）。无 AI key 时降级为启发式规则（按 answer 评分维度生成基础 finding）。
- report-service 复盘流程升级：生成基础报告（保留）+ 解析 deep 结果落 `review_finding`；报告页新增「薄弱点卡片」区块（severity 颜色分级、证据引用、改进建议）。

### 6.2 薄弱点针对性子面试（interview-service）

- `interview` 表加列：`parent_interview_id(null)`、`focus_tags(jsonb)`、`type('NORMAL'|'TARGETED')`；支持多级训练树。
- 入口：复盘报告页薄弱点卡片「针对训练」按钮（单个或全部薄弱点）→ 创建 `TARGETED` 子面试。
- 面试官提示词注入：父面试薄弱点证据对话（"上轮候选人以下回答不理想，本轮重点考察"）+ 全局库 RAG 相关专业片段。
- 报告页「训练树」视图：父 → 子链路、各节点维度评分对比；子面试同维度评分达标（≥80）时自动将父面试对应 finding 置 `resolved=true`（report-service 判定）。

## 7. 第 4 期：数据可视化看板（admin-service + web `/admin` 新 tab）

- admin-service 新增聚合查询接口（直查共库 SQL 聚合，避免跨服务）：
  - 用户：近 30 天注册趋势、活跃用户、会员 plan 占比；
  - 面试：场次趋势、完成率、场景使用 TOP、全平台维度得分；
  - 学习：文章阅读 TOP、刷题量趋势、正确率分布、高频错题 TOP10；
  - 收入：订单趋势、累计收入、ARPU；
  - 面经：发布量、互动量。
- 前端：`/admin` 新增「数据看板」tab；图表用轻量自绘 SVG 组件（折线/柱状/饼/雷达，集中在 `app/admin/components/charts.tsx`），不引外部图表库。

## 8. 错误处理与降级

- AI 不可用（未启用配置组/调用失败）：面试降级启发式（现有）、复盘降级规则 finding、刷题简答标记"待 AI 批改"后重试、文章/题目 AI 生成直接报错返回。
- Qdrant/embedding 不可用：关键词回退（现有）。
- 文件解析失败：文档 FAILED 状态 + 错误信息可见，可重传。
- 所有新增异步链路（索引、复盘、AI 生成）沿用 MQ 或带状态的轮询模式，失败可重试。

## 9. 测试与验收（按期）

1. 每期 `mvn -q -DskipTests package` 全模块编译通过；web `npm run build` 通过。
2. 期一：管理员上传全局 PDF → 检索命中 `source=doc`；AI 配置组切换后 ai-service 60s 内用新模型；试连通返回真实结果。
3. 期二：刷题判分/AI 批改/错题本流转正确；AI 生成题审核通过后可刷；简历匹配返回结构化结果；面经发布可浏览点赞。
4. 期三：面试结束生成 review_finding；发起针对性子面试挂 parent_id；训练树与 resolved 自动更新正确。
5. 期四：看板各图数据与 DB 实际数据抽查一致。
6. 每期部署服务器后走冒烟清单（登录 → 核心路径 → 管理端）。

## 10. 明确不做

- 新增微服务 / 合并服务重构（方案 A 已定）。
- 外部图表库、重型 Markdown 编辑器。
- pgvector/Milvus、混合检索 reranker、多租户知识库分组。
- 面经评论/私信等社交扩展（本期仅浏览+点赞）。
- AI 流式输出改造。
