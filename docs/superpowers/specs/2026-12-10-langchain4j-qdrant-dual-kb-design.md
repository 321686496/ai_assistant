# LangChain4j + Qdrant 落地与 LLM Wiki 双知识库设计

日期：2026-12-10
范围：springcloud-v2 微服务后端（ai-service / knowledge-service / interview-service / deploy）

## 背景与目标

当前实现的局限：
1. ai-service 用手写 `AiGateway`（RestClient）直调 OpenAI 兼容 REST，无 AI 框架抽象。
2. knowledge-service 的向量检索是"应用层模拟"：embedding 以 JSON 文本存 PostgreSQL `chunks.embedding`，检索时全量载入内存算余弦，无向量库。
3. RAG 上下文只接入了报告生成链路；实时面试回答（Coach）传空 RAG。
4. 知识库只有用户私有文档一种，缺少平台级 LLM 知识沉淀。

目标：
1. 引入 **LangChain4j（1.8.0 BOM）** 作为 AI 框架：ai-service 对话/向量化走 `OpenAiChatModel`/`OpenAiEmbeddingModel`；knowledge-service 向量化与向量存储走 LangChain4j。
2. 引入 **Qdrant** 作为向量库（`langchain4j-qdrant` EmbeddingStore），PostgreSQL 保留为元数据/关键词回退存储。
3. 新增 **LLM Wiki 知识库**（全局、管理员维护的 LLM/AI 知识条目），与用户私有 RAG 文档库构成**双知识库模式**；检索时合并两库。
4. 实时面试回答接入双库 RAG。

## 架构决策

| 决策点 | 选择 | 理由 |
|---|---|---|
| AI 框架版本 | langchain4j-bom 1.8.0 | 1.x 稳定线，模块化按需引入 |
| 模型接入 | `langchain4j-open-ai`（兼容任意 OpenAI 协议网关） | 与现有 `AI_BASE_URL`/`AI_API_KEY` 配置完全兼容 |
| 向量库 | Qdrant（docker-compose 新增，gRPC 6334） | langchain4j 官方 embedding store 模块，支持 metadata 过滤 |
| embedding 生成位置 | knowledge-service 本地 LangChain4j | 去除向量化对 ai-service 的 Feign 依赖，索引链路更短 |
| PG 角色 | 保留 documents/chunks/wiki 表存元数据与正文，`embedding` 列不再写入 | 向量真源为 Qdrant；关键词回退仍查 PG 正文 |
| 集合划分 | `interview_docs`（用户文档）与 `llm_wiki`（全局 wiki）两个 collection | 生命周期、权限模型不同；按 metadata userId/documentId 过滤 |
| Wiki 权限 | 写：ADMIN（UserContext.requireAdmin）；读/检索：登录用户 | 平台级知识沉淀 |
| 实时 RAG | interview-service 经 Feign 调 `/internal/knowledge/search`（双库合并结果），拼 ragContext 后调 answer | AnswerCommand 契约不变，rag_refs 由 Coach 侧填充 |
| 降级 | Qdrant/embedding 不可用 → 关键词检索（PG 正文，KeywordScorer）；未配 AI key → 全关键词模式 | 延续现有降级哲学 |

## 组件与数据流

### 索引流（文档）
上传 → PG documents/chunks 落库 →（MQ 或同步）`indexDocument` → LangChain4j `OpenAiEmbeddingModel.embedAll` → `QdrantEmbeddingStore.addAll(chunkId, embedding, TextSegment+metadata)` → document READY。

### 索引流（Wiki）
管理员建/改条目 → PG wiki_entries 落库 → 切片（复用 TextChunker）→ wiki_chunks 落库 → 同步 embed → 写入 `llm_wiki` collection（metadata: wikiId, entryId, chunkIndex）。

### 检索流（双库合并）
`POST /internal/knowledge/search`（或 `GET /api/v2/knowledge/search`）→
1. docs：Qdrant `interview_docs` 按 `userId` filter 检索 top-k；
2. wiki：Qdrant `llm_wiki` 全局检索 top-k；
3. 按 score 归并、截断 top-k，Hit 增加 `source`（doc/wiki）字段；
4. 任一环节失败 → PG 关键词回退。

### 实时回答流（新增 RAG 接线）
Coach 去抖触发 → judge 判定为问题 → Feign 调双库检索（best-effort，失败置空）→ 拼 ragContext（标题+来源+片段）→ `aiClient.answer(question, ragContext, 800)` → answer_done 事件与 Answer 表携带 rag_refs。

### ai-service LangChain4j 改造
- `AiGateway` 内部：`chat` 走 `OpenAiChatModel`（按 baseUrl/apiKey/model 缓存实例，jsonMode 用 response_format，400 时降级重试一次）；`embed` 走 `OpenAiEmbeddingModel`；ASR multipart 保留 RestClient（LangChain4j 不覆盖 whisper 转写）。
- `/internal/ai/*` 契约、降级行为（无 key → 启发式判定/devAnswer）不变。

## 数据模型（Flyway V2__init_wiki.sql）

```sql
knowledge.wiki_entries(id, title, category, tags, content, chunk_count, status, error, created_at, updated_at)
knowledge.wiki_chunks(id, entry_id, chunk_index, content, heading_path, created_at)
```

wiki_chunks 不再需要 embedding/dim 列（向量全在 Qdrant）。docs 的 chunks 表保留原结构，仅停止写入 embedding。

## API 变更

新增（knowledge-service）：
- `POST /api/v2/knowledge/wiki`（ADMIN）创建条目
- `GET /api/v2/knowledge/wiki` 列表；`GET /api/v2/knowledge/wiki/{id}` 详情
- `PUT /api/v2/knowledge/wiki/{id}`（ADMIN）更新；`DELETE /api/v2/knowledge/wiki/{id}`（ADMIN）删除
- `POST /api/v2/knowledge/wiki/search` 语义检索（全局 wiki）
- `POST /api/v2/knowledge/wiki/reindex`（ADMIN）全量重建向量
- `POST /api/v2/knowledge/search` 登录用户双库合并检索

变更：
- `SearchView.Hit` 增加 `source` 字段（"doc" | "wiki"），JSON 向后兼容。
- `mode()` 返回值增加 `vector_store`（qdrant/disabled）与 `embedding_enabled`。

部署（deploy/docker-compose.yml）：
- 新增 qdrant 服务（6333 REST / 6334 gRPC，volume qdrant_data）。
- knowledge-service 增加 `QDRANT_HOST/QDRANT_GRPC_PORT/QDRANT_COLLECTION_*`、`AI_BASE_URL/AI_API_KEY/AI_EMBED_MODEL/AI_EMBED_DIM` 环境变量。

## 错误处理

- Qdrant 连接失败：检索回退关键词；索引任务失败按现有 failed 状态落库，可 reindex 重试。
- 未配 AI key：embedding model bean 不装配，全关键词模式（现有行为延续）。
- 实时 RAG 检索失败：Coach 记 debug 日志、ragContext 置空，回答流程不中断。

## 测试与验收

1. `mvn -q -DskipTests package` 全模块编译通过。
2. 本地 docker 起 qdrant 后启动 knowledge-service：上传文档 → Qdrant 集合出现向量点 → `/internal/knowledge/search` 命中 `source=doc`。
3. 管理员创建 wiki 条目 → `/api/v2/knowledge/wiki/search` 命中 `source=wiki`。
4. 双库合并检索：文档与 wiki 各自命中并按分数归并。
5. 实时面试回答（有 AI key）rag_refs 非空。

## 明确不做

- web/mobile 前端 Wiki 管理界面（后端 API 先行，前端另行迭代）。
- Milvus/pgvector 兼容层、混合检索 reranker、多租户 wiki 分组。
- ai-service 对外流式输出改造。

## 修订（2026-12-10 二次评审）：LLM Wiki 改为"AI 整理 md + index 索引"模式

初版将 Wiki 实现为向量库检索，与需求方确认后按标准 LLM Wiki 模式重做：

**入库**：`POST /api/v2/knowledge/wiki/ingest` 上传文件 → 解析文本 → LLM 深度理解重写成规范 md（title/category/keywords/summary/content，JSON 输出）→ 存 `wiki_entries`（AI 失败回退原文直存）→ 自动纳入 index。Flyway `V3__wiki_ai_index.sql` 增加 summary/keywords 字段。

**取数**：提问 → `WikiRetrievalService` 构建 index 索引清单（每行 `id | 标题 | 分类 | 关键词 | 摘要`）→ LLM 读索引选出相关条目 id → 读取 md 全文作为 Hit（source=wiki）返回 → 上层回答模型整理后响应。`GET /wiki/index` 可查看索引文件。AI 不可用时降级关键词匹配。

**边界调整**：Qdrant 仅服务 RAG 文档库（`interview_docs`）；Wiki 不再切片入向量库，`wiki_chunks` 表保留但仅作历史兼容，检索不依赖。knowledge-service 对话模型经 `WikiChatClient` 从 AI 配置组（`AiGroupConfigProvider`）动态构建，与 EmbeddingService 同源，配置组切换自动生效。
