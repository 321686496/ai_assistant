# 第 1 期：全局知识库文件化 + AI 配置组 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 全局知识库支持管理员上传文件（全员 RAG 可检索），AI 配置支持多组管理、热切换启用与试连通。

**Architecture:** knowledge-service 的 `documents` 表增加 `scope`（PERSONAL/GLOBAL），Qdrant 检索过滤改为 `user_id=me OR scope=global`；ai-service 新增 `ai.ai_config_group` 表（AES-GCM 加密密钥、partial unique index 保证仅一组启用），`AiGateway` 改从启用组读配置（60s TTL 缓存），knowledge-service 经 JdbcTemplate 直读同库 `ai.ai_config_group` 动态构建 embedding 模型；admin-service 移除旧的单组 AI 配置代理。

**Tech Stack:** Spring Boot 3.5 / LangChain4j 1.8 / Qdrant / PostgreSQL Flyway / Next.js 14

**Spec:** `docs/superpowers/specs/2026-12-10-v2-feature-expansion-design.md` 第 4 节

## Global Constraints

- Java 21，编译命令统一 `mvn -q -DskipTests package`（在 `springcloud-v2/services` 下执行）。
- 前端构建：`npm run build`（在 `springcloud-v2/web` 下执行）。
- 所有代码注释使用中文。
- 不新增微服务；JPA `ddl-auto: validate`，schema 变更必须走 Flyway 迁移文件。
- AI 配置明文密钥绝不入库、绝不经接口回传（仅掩码）。
- 各服务共库不同 schema：knowledge 表在 `knowledge`，AI 配置组表在 `ai`。
- 路由约定：`/api/v2/knowledge/**` → knowledge-service，`/api/v2/ai/**` → ai-service（网关已存在，无需改网关）。

---

### Task 1: common 模块新增 CryptoUtil（AES-GCM 加解密）

**Files:**
- Create: `springcloud-v2/services/common/src/main/java/com/aiinterview/v2/common/util/CryptoUtil.java`
- Create: `springcloud-v2/services/common/src/test/java/com/aiinterview/v2/common/util/CryptoUtilTest.java`
- Modify: `springcloud-v2/services/common/pom.xml`

**Interfaces:**
- Produces: `CryptoUtil.encrypt(String plain, String secret) -> String`（base64(iv||ciphertext)）、`CryptoUtil.decrypt(String encoded, String secret) -> String`；Task 4/6 的配置服务用它加解密 api_key。

- [ ] **Step 1: common/pom.xml 添加 JUnit 测试依赖**

在 `common/pom.xml` 的 `<dependencies>` 中追加（junit-bom 已在父 POM 管理，无需版本号）：

```xml
    <dependency>
      <groupId>org.junit.jupiter</groupId>
      <artifactId>junit-jupiter</artifactId>
      <scope>test</scope>
    </dependency>
```

- [ ] **Step 2: 编写失败测试**

创建 `springcloud-v2/services/common/src/test/java/com/aiinterview/v2/common/util/CryptoUtilTest.java`：

```java
package com.aiinterview.v2.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CryptoUtilTest {

    private static final String SECRET = "local-dev-internal-token-change-me";

    @Test
    void 加解密往返一致() {
        String plain = "sk-abc123XYZ";
        String enc = CryptoUtil.encrypt(plain, SECRET);
        assertNotEquals(plain, enc);
        assertEquals(plain, CryptoUtil.decrypt(enc, SECRET));
    }

    @Test
    void 相同明文两次加密结果不同_因随机IV() {
        String enc1 = CryptoUtil.encrypt("same", SECRET);
        String enc2 = CryptoUtil.encrypt("same", SECRET);
        assertNotEquals(enc1, enc2);
    }

    @Test
    void 错误密钥解密失败() {
        String enc = CryptoUtil.encrypt("secret", SECRET);
        assertThrows(Exception.class, () -> CryptoUtil.decrypt(enc, "wrong-secret"));
    }

    @Test
    void 空明文返回空串() {
        assertEquals("", CryptoUtil.encrypt("", SECRET));
        assertEquals("", CryptoUtil.decrypt("", SECRET));
    }
}
```

- [ ] **Step 3: 运行测试确认失败（类不存在）**

Run: `mvn -q -pl common test`（cwd: `springcloud-v2/services`）
Expected: 编译错误 `找不到符号: CryptoUtil`

- [ ] **Step 4: 实现 CryptoUtil**

创建 `springcloud-v2/services/common/src/main/java/com/aiinterview/v2/common/util/CryptoUtil.java`：

```java
package com.aiinterview.v2.common.util;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-GCM 对称加解密工具：密钥由内部令牌派生，输出 base64(iv || ciphertext)。
 * 用于 AI 配置组 api_key 的落库加密，密钥本身不入库。
 */
public final class CryptoUtil {

    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_LENGTH = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private CryptoUtil() {
    }

    public static String encrypt(String plain, String secret) {
        if (plain == null || plain.isEmpty()) {
            return "";
        }
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(secret), new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            byte[] cipherText = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(cipherText, 0, out, iv.length, cipherText.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("加密失败: " + e.getMessage(), e);
        }
    }

    public static String decrypt(String encoded, String secret) {
        if (encoded == null || encoded.isEmpty()) {
            return "";
        }
        try {
            byte[] all = Base64.getDecoder().decode(encoded);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(secret),
                    new GCMParameterSpec(GCM_TAG_LENGTH, all, 0, GCM_IV_LENGTH));
            byte[] plain = cipher.doFinal(all, GCM_IV_LENGTH, all.length - GCM_IV_LENGTH);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("解密失败: " + e.getMessage(), e);
        }
    }

    /** 密钥：对 secret 做 SHA-256 得到 32 字节 AES-256 密钥。 */
    private static SecretKeySpec key(String secret) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256")
                    .digest((secret == null ? "" : secret).getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(bytes, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("密钥派生失败", e);
        }
    }
}
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -pl common test`（cwd: `springcloud-v2/services`）
Expected: `Tests run: 4, Failures: 0`

- [ ] **Step 6: 提交**

```bash
git add springcloud-v2/services/common
git commit -m "feat(common): 新增 AES-GCM CryptoUtil 用于 AI 密钥加密落库"
```

---

### Task 2: knowledge-service 全局文档持久化与管理接口

**Files:**
- Create: `springcloud-v2/services/knowledge-service/src/main/resources/db/migration/V3__global_docs.sql`
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/entity/KnowledgeDocument.java`
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/dto/DocumentView.java`
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/repository/KnowledgeDocumentRepository.java`
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/service/KnowledgeService.java`
- Create: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/web/GlobalDocController.java`

**Interfaces:**
- Consumes: 现有 `KnowledgeService.upload(userId, file)`、`DocumentParser.supported/fileType`、`UserContext.requireAdmin()`。
- Produces:
  - `KnowledgeDocument.processing(id, userId, filename, fileType, sizeBytes, scope)`（新增 scope 参数，原 5 参方法删除）；
  - `KnowledgeService.uploadGlobal(MultipartFile)` / `listGlobal()` / `deleteGlobal(String)` / `reindexGlobal()`；
  - REST：`GET/POST /api/v2/knowledge/admin/documents`、`DELETE /api/v2/knowledge/admin/documents/{id}`、`POST /api/v2/knowledge/admin/documents/{id}/reindex`（Task 9 前端调用）；
  - `DocumentView` 新增 `scope` 字段（camelCase + snake_case 别名）。

- [ ] **Step 1: Flyway 迁移 V3__global_docs.sql**

```sql
-- 全局知识库：documents 增加 scope；全局文档 user_id 存空串，检索对全员可见
ALTER TABLE knowledge.documents ADD COLUMN IF NOT EXISTS scope VARCHAR(16) NOT NULL DEFAULT 'PERSONAL';
```

- [ ] **Step 2: 修改实体 KnowledgeDocument**

在 `scope` 常量与字段上：类内新增常量与字段、工厂方法加参、getter：

```java
    public static final String SCOPE_PERSONAL = "PERSONAL";
    public static final String SCOPE_GLOBAL = "GLOBAL";

    /** PERSONAL 用户私有；GLOBAL 管理员维护的全局知识，全员可检索 */
    @Column(nullable = false, length = 16)
    private String scope = SCOPE_PERSONAL;
```

工厂方法改为（替换原 `processing` 方法签名，调用点在 Task 3 一并更新）：

```java
    public static KnowledgeDocument processing(String id, String userId, String filename,
                                               String fileType, long sizeBytes, String scope) {
        KnowledgeDocument document = new KnowledgeDocument();
        Instant now = Instant.now();
        document.id = id;
        document.userId = userId;
        document.filename = filename;
        document.fileType = fileType;
        document.sizeBytes = sizeBytes;
        document.chunkCount = 0;
        document.scope = SCOPE_GLOBAL.equals(scope) ? SCOPE_GLOBAL : SCOPE_PERSONAL;
        document.status = PROCESSING;
        document.error = "";
        document.createdAt = now;
        document.updatedAt = now;
        return document;
    }
```

getter 追加：

```java
    public String getScope() {
        return scope;
    }
```

- [ ] **Step 3: DocumentView 增加 scope**

record 首行改为（`createdAt` 之后追加 `scope`，工厂与别名同步）：

```java
public record DocumentView(String id, String filename, String fileType, long sizeBytes, int chunkCount,
                           String status, String error, Instant createdAt, String scope) {

    public static DocumentView of(KnowledgeDocument document) {
        return new DocumentView(document.getId(), document.getFilename(), document.getFileType(),
                document.getSizeBytes(), document.getChunkCount(), document.getStatus(), document.getError(),
                document.getCreatedAt(), document.getScope());
    }
```

别名区追加：

```java
    @JsonProperty("scope")
    public String scopeAlias() {
        return scope;
    }
```

- [ ] **Step 4: Repository 增加全局查询**

`KnowledgeDocumentRepository` 追加：

```java
    List<KnowledgeDocument> findByScopeOrderByCreatedAtDesc(String scope);
```

- [ ] **Step 5: KnowledgeService 增加全局文档方法**

类中追加（放在 `reindex` 方法之后）。同时把 `upload` 内的 `KnowledgeDocument.processing(UUID.randomUUID().toString(), userId, filename, type, file.getSize())` 改为 `..., file.getSize(), KnowledgeDocument.SCOPE_PERSONAL)`：

```java
    // ---------- 全局知识库（管理员维护，全员可检索） ----------

    public DocumentView uploadGlobal(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw BusinessException.badRequest("EMPTY_FILE", "请选择要上传的文件");
        }
        if (file.getSize() > 20L * 1024 * 1024) {
            throw BusinessException.badRequest("FILE_TOO_LARGE", "文件大小不能超过 20MB");
        }
        String filename = safeFilename(file.getOriginalFilename());
        String type = DocumentParser.fileType(filename);
        if (!DocumentParser.supported(type)) {
            throw BusinessException.badRequest("UNSUPPORTED_TYPE", "仅支持 txt、md、pdf、docx 文件");
        }
        // 全局文档 user_id 存空串，scope=GLOBAL
        KnowledgeDocument document = KnowledgeDocument.processing(UUID.randomUUID().toString(), "",
                filename, type, file.getSize(), KnowledgeDocument.SCOPE_GLOBAL);
        documents.save(document);
        try {
            String text = parser.extract(filename, file.getBytes());
            if (text == null || text.isBlank()) {
                throw BusinessException.badRequest("EMPTY_CONTENT", "文档没有可解析的文本内容");
            }
            List<TextChunker.Chunk> pieces = chunker.chunk(text, chunkSize, chunkOverlap);
            if (pieces.isEmpty()) {
                throw BusinessException.badRequest("EMPTY_CONTENT", "文档没有可索引的段落");
            }
            if (pieces.size() > maxChunksPerDoc) {
                pieces = pieces.subList(0, maxChunksPerDoc);
            }
            List<KnowledgeChunk> entities = new ArrayList<>(pieces.size());
            for (int i = 0; i < pieces.size(); i++) {
                entities.add(new KnowledgeChunk(document.getId(), i, pieces.get(i).content(),
                        pieces.get(i).heading()));
            }
            chunks.saveAll(entities);
            document.indexed(entities.size());
            documents.save(document);
            scheduleIndex(document);
            return DocumentView.of(document);
        } catch (BusinessException e) {
            document.failed(e.getMessage());
            documents.save(document);
            throw e;
        } catch (Exception e) {
            log.warn("全局文档解析失败 filename={}: {}", filename, e.getMessage());
            document.failed("文档解析失败：" + e.getMessage());
            documents.save(document);
            throw BusinessException.badRequest("PARSE_FAILED", "文档解析失败，请确认文件格式完整");
        }
    }

    public List<DocumentView> listGlobal() {
        return DocumentView.of(documents.findByScopeOrderByCreatedAtDesc(KnowledgeDocument.SCOPE_GLOBAL));
    }

    @Transactional
    public void deleteGlobal(String documentId) {
        KnowledgeDocument document = documents.findById(documentId)
                .filter(doc -> KnowledgeDocument.SCOPE_GLOBAL.equals(doc.getScope()))
                .orElseThrow(() -> BusinessException.notFound("DOCUMENT_NOT_FOUND", "全局文档不存在"));
        chunks.deleteByDocumentId(document.getId());
        documents.delete(document);
        vectorStore.removeDoc(document.getId());
    }

    public int reindexGlobal() {
        List<KnowledgeDocument> list = documents.findByScopeOrderByCreatedAtDesc(KnowledgeDocument.SCOPE_GLOBAL);
        for (KnowledgeDocument document : list) {
            document.indexed(document.getChunkCount());
            documents.save(document);
            scheduleIndex(document);
        }
        return list.size();
    }
```

- [ ] **Step 6: 新建 GlobalDocController**

创建 `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/web/GlobalDocController.java`：

```java
package com.aiinterview.v2.knowledge.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.knowledge.dto.DocumentView;
import com.aiinterview.v2.knowledge.service.KnowledgeService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 全局知识库管理入口（仅管理员）：上传行业专业知识/面试官资料，
 * 所有用户的面试检索与学习场景可见。
 */
@RestController
@RequestMapping(ApiPaths.KNOWLEDGE + "/admin")
public class GlobalDocController {

    private final KnowledgeService knowledgeService;

    public GlobalDocController(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    @GetMapping("/documents")
    public ApiResponse<List<DocumentView>> list() {
        UserContext.requireAdmin();
        return ApiResponse.ok(knowledgeService.listGlobal());
    }

    @PostMapping("/documents")
    public ApiResponse<DocumentView> upload(@RequestParam("file") MultipartFile file) {
        UserContext.requireAdmin();
        return ApiResponse.ok(knowledgeService.uploadGlobal(file));
    }

    @DeleteMapping("/documents/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        UserContext.requireAdmin();
        knowledgeService.deleteGlobal(id);
        return ApiResponse.ok(null);
    }

    @PostMapping("/documents/{id}/reindex")
    public ApiResponse<Map<String, Object>> reindex(@PathVariable String id) {
        UserContext.requireAdmin();
        KnowledgeDocument doc = knowledgeService.findGlobal(id);
        knowledgeService.reindexOne(doc.getId());
        return ApiResponse.ok(Map.of("reindexed", 1));
    }
}
```

对应在 `KnowledgeService` 再补两个小方法（供单文档重建索引）：

```java
    public KnowledgeDocument findGlobal(String documentId) {
        return documents.findById(documentId)
                .filter(doc -> KnowledgeDocument.SCOPE_GLOBAL.equals(doc.getScope()))
                .orElseThrow(() -> BusinessException.notFound("DOCUMENT_NOT_FOUND", "全局文档不存在"));
    }

    public void reindexOne(String documentId) {
        KnowledgeDocument document = documents.findById(documentId).orElse(null);
        if (document == null) {
            return;
        }
        document.indexed(document.getChunkCount());
        documents.save(document);
        scheduleIndex(document);
    }
```

并在 `GlobalDocController` 顶部补 import：`import com.aiinterview.v2.knowledge.entity.KnowledgeDocument;`

- [ ] **Step 7: 编译验证**

Run: `mvn -q -DskipTests package -pl common,common-web,common-feign,knowledge-service -am`（cwd: `springcloud-v2/services`）
Expected: BUILD SUCCESS

- [ ] **Step 8: 提交**

```bash
git add springcloud-v2/services/knowledge-service
git commit -m "feat(kb): 全局知识库文档持久化与管理接口（scope=GLOBAL）"
```

---

### Task 3: 检索合并（向量 OR 过滤 + 关键词合并）

**Files:**
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/service/VectorStore.java`
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/service/KnowledgeService.java`
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/repository/KnowledgeChunkRepository.java`

**Interfaces:**
- Consumes: Task 2 的 `KnowledgeDocument.SCOPE_GLOBAL`。
- Produces: `VectorStore.indexDocChunks(documentId, userId, filename, scope, chunkIds, contents, headings, vectors)`（第 4 参新增 scope）；`VectorStore.searchDocs(queryVector, userId, limit)` 过滤变为 `user_id=me OR scope=GLOBAL`；`KnowledgeChunkRepository.findByUserOrGlobal(userId)`。

- [ ] **Step 1: VectorStore.indexDocChunks 增加 scope 元数据**

方法签名加第 4 参 `String scope`，meta 增加 `scope`：

```java
    public int indexDocChunks(String documentId, String userId, String filename, String scope,
                              List<Long> chunkIds, List<String> contents, List<String> headings,
                              List<float[]> vectors) {
        if (!enabled || chunkIds.isEmpty()) {
            return 0;
        }
        try {
            List<TextSegment> segments = new ArrayList<>(chunkIds.size());
            List<Embedding> embeddings = new ArrayList<>(chunkIds.size());
            List<String> ids = new ArrayList<>(chunkIds.size());
            for (int i = 0; i < chunkIds.size(); i++) {
                Map<String, Object> meta = new HashMap<>();
                meta.put("user_id", userId);
                meta.put("document_id", documentId);
                meta.put("filename", filename == null ? "" : filename);
                meta.put("scope", scope == null ? "PERSONAL" : scope);
                meta.put("chunk_index", i);
                meta.put("heading_path", headings.get(i) == null ? "" : headings.get(i));
                segments.add(TextSegment.from(contents.get(i), Metadata.from(meta)));
                embeddings.add(new Embedding(vectors.get(i)));
                ids.add(String.valueOf(chunkIds.get(i)));
            }
            docsStore.addAll(ids, embeddings, segments);
            return ids.size();
        } catch (Exception e) {
            throw new IllegalStateException("Qdrant 文档向量写入失败: " + e.getMessage(), e);
        }
    }
```

- [ ] **Step 2: VectorStore.searchDocs 过滤改为 用户 OR 全局**

```java
    public List<EmbeddingMatch<TextSegment>> searchDocs(float[] queryVector, String userId, int limit) {
        if (!enabled) {
            return List.of();
        }
        try {
            // 命中个人文档或全局文档（旧数据无 scope 元数据，仍按 user_id 命中）
            Filter filter = metadataKey("user_id").isEqualTo(userId)
                    .or(metadataKey("scope").isEqualTo("GLOBAL"));
            return search(docsStore, queryVector, filter, limit);
        } catch (Exception e) {
            log.warn("Qdrant 文档检索失败，回退关键词: {}", e.getMessage());
            return List.of();
        }
    }
```

（import 无需变化，`metadataKey` 静态导入已存在。）

- [ ] **Step 3: KnowledgeService 索引调用与检索适配**

`indexDocument` 中调用改为：

```java
                    vectorStore.indexDocChunks(documentId, document.getUserId(), document.getFilename(),
                            document.getScope(),
                            list.stream().map(KnowledgeChunk::getId).toList(),
                            list.stream().map(KnowledgeChunk::getContent).toList(),
                            list.stream().map(KnowledgeChunk::getHeadingPath).toList(),
                            vectors);
```

`keywordSearch` 改为合并个人 + 全局语料（整方法替换）：

```java
    private SearchView keywordSearch(String userId, String query, int limit) {
        // 个人语料 + 全局语料合并
        List<KnowledgeChunk> corpus = new ArrayList<>(chunks.findByUserOrGlobal(userId));
        if (corpus.isEmpty()) {
            return new SearchView(query, retrievalMode, List.of());
        }
        Map<String, KnowledgeDocument> documentMap = new HashMap<>();
        for (KnowledgeDocument document : documents.findVisible(userId)) {
            documentMap.put(document.getId(), document);
        }
        List<Scored> scored = new ArrayList<>();
        for (KnowledgeChunk chunk : corpus) {
            double score = KeywordScorer.score(query, chunk.getHeadingPath(), chunk.getContent());
            if (score >= minScore) {
                scored.add(new Scored(chunk, score));
            }
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<SearchView.Hit> hits = scored.stream().limit(limit).map(item -> {
            KnowledgeDocument document = documentMap.get(item.chunk().getDocumentId());
            String name = document == null ? "未知文档" : document.getFilename();
            String content = item.chunk().getContent();
            if (content.length() > MAX_CONTENT_CHARS) {
                content = content.substring(0, MAX_CONTENT_CHARS) + "…";
            }
            return new SearchView.Hit(item.chunk().getDocumentId(), name, item.chunk().getHeadingPath(),
                    content, Math.round(item.score() * 1000) / 1000.0, "doc");
        }).toList();
        return new SearchView(query, "keyword", hits);
    }
```

- [ ] **Step 4: Repository 查询**

`KnowledgeChunkRepository` 把 `findByUserId` 替换为：

```java
    @Query("select c from KnowledgeChunk c where c.documentId in "
            + "(select d.id from KnowledgeDocument d where d.userId = :userId or d.scope = 'GLOBAL')")
    List<KnowledgeChunk> findByUserOrGlobal(@Param("userId") String userId);
```

`KnowledgeDocumentRepository` 追加：

```java
    @Query("select d from KnowledgeDocument d where d.userId = :userId or d.scope = 'GLOBAL'")
    List<KnowledgeDocument> findVisible(@Param("userId") String userId);
```

（`findByUserId` 仅被旧 `list`/`reindex` 使用，保留不动。）

- [ ] **Step 5: 编译验证**

Run: `mvn -q -DskipTests package -pl knowledge-service -am`（cwd: `springcloud-v2/services`）
Expected: BUILD SUCCESS

- [ ] **Step 6: 提交**

```bash
git add springcloud-v2/services/knowledge-service
git commit -m "feat(kb): 检索合并个人与全局知识库（向量 OR 过滤 + 关键词合并）"
```

---

### Task 4: ai-service 配置组持久化与服务层

**Files:**
- Create: `springcloud-v2/services/ai-service/src/main/resources/db/migration/V2__ai_config_group.sql`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/entity/AiConfigGroup.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/repository/AiConfigGroupRepository.java`
- Create: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/service/AiConfigGroupService.java`
- Modify: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/service/AiGateway.java`（构造器类型替换，Task 5 删旧类）

**Interfaces:**
- Consumes: Task 1 `CryptoUtil`；现有 `AiProperties`（baseUrl/apiKey/chatModel/answerModel/judgeModel/asrModel/embeddingModel 访问器）、`AiSettingRepository`/`AiSetting`（key/value）。
- Produces:
  - `AiConfigGroupService.snapshot() -> Snapshot`（record 字段与原 `AiConfigService.Snapshot` 完全一致：provider, baseUrl, apiKey, chatModel, answerModel, judgeModel, asrModel, embeddingModel）——`AiGateway` 仅改注入类型即可；
  - `list() -> List<AiGroupView>`、`create(AiGroupCommand)`、`update(String id, AiGroupCommand)`、`delete(String id)`、`enable(String id)`、`test(String id) -> TestResult(ok, latencyMs, error)`；
  - record `AiGroupView(String id, String name, String baseUrl, String chatModel, String answerModel, String judgeModel, String asrModel, String embeddingModel, int embedDim, boolean enabled, String apiKeyMasked, String remark)`；record `AiGroupCommand(String name, String baseUrl, String apiKey, String chatModel, String answerModel, String judgeModel, String asrModel, String embeddingModel, Integer embedDim, String remark)`。

- [ ] **Step 1: Flyway 迁移 V2__ai_config_group.sql**

```sql
-- AI 配置组：多组配置，启用一组全局生效；partial unique index 保证仅一组 enabled
CREATE TABLE IF NOT EXISTS ai.ai_config_group (
  id VARCHAR(36) PRIMARY KEY,
  name VARCHAR(64) NOT NULL,
  base_url VARCHAR(255) NOT NULL DEFAULT '',
  api_key_enc TEXT NOT NULL DEFAULT '',
  chat_model VARCHAR(128) NOT NULL DEFAULT '',
  answer_model VARCHAR(128) NOT NULL DEFAULT '',
  judge_model VARCHAR(128) NOT NULL DEFAULT '',
  asr_model VARCHAR(128) NOT NULL DEFAULT '',
  embedding_model VARCHAR(128) NOT NULL DEFAULT '',
  embed_dim INT NOT NULL DEFAULT 1536,
  enabled BOOLEAN NOT NULL DEFAULT FALSE,
  remark VARCHAR(255) NOT NULL DEFAULT '',
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ai_config_group_enabled
  ON ai.ai_config_group (enabled) WHERE enabled;
```

- [ ] **Step 2: 实体 AiConfigGroup**

```java
package com.aiinterview.v2.ai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "ai_config_group")
public class AiConfigGroup {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 64)
    private String name;

    @Column(name = "base_url", nullable = false, length = 255)
    private String baseUrl = "";

    /** AES-GCM 加密后的 api_key（CryptoUtil），永不明文落库 */
    @Column(name = "api_key_enc", nullable = false, columnDefinition = "text")
    private String apiKeyEnc = "";

    @Column(name = "chat_model", nullable = false, length = 128)
    private String chatModel = "";

    @Column(name = "answer_model", nullable = false, length = 128)
    private String answerModel = "";

    @Column(name = "judge_model", nullable = false, length = 128)
    private String judgeModel = "";

    @Column(name = "asr_model", nullable = false, length = 128)
    private String asrModel = "";

    @Column(name = "embedding_model", nullable = false, length = 128)
    private String embeddingModel = "";

    @Column(name = "embed_dim", nullable = false)
    private int embedDim = 1536;

    @Column(nullable = false)
    private boolean enabled = false;

    @Column(nullable = false, length = 255)
    private String remark = "";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AiConfigGroup() {
    }

    public void touch() {
        this.updatedAt = Instant.now();
    }

    // getters/setters 略——按标准 JavaBean 生成全部字段的 getter 与可变字段的 setter
    // （id/name/createdAt 仅有 getter；其余字段提供 getter+setter）
}
```

（实现时生成完整 getter/setter，不要写"略"。）

- [ ] **Step 3: Repository**

```java
package com.aiinterview.v2.ai.repository;

import com.aiinterview.v2.ai.entity.AiConfigGroup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AiConfigGroupRepository extends JpaRepository<AiConfigGroup, String> {

    Optional<AiConfigGroup> findByEnabledTrue();

    List<AiConfigGroup> findAllByOrderByCreatedAtAsc();

    long countByEnabledTrue();
}
```

- [ ] **Step 4: AiConfigGroupService**

```java
package com.aiinterview.v2.ai.service;

import com.aiinterview.v2.ai.config.AiProperties;
import com.aiinterview.v2.ai.entity.AiConfigGroup;
import com.aiinterview.v2.ai.entity.AiSetting;
import com.aiinterview.v2.ai.repository.AiConfigGroupRepository;
import com.aiinterview.v2.ai.repository.AiSettingRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.util.CryptoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * AI 配置组：多组配置管理，仅一组启用全局生效。
 * 启用组读取带 60s TTL 缓存；首次启动从环境变量与旧 ai_settings 播种"默认配置"。
 */
@Service
public class AiConfigGroupService {

    private static final Logger log = LoggerFactory.getLogger(AiConfigGroupService.class);
    private static final long CACHE_TTL_MS = 60_000;

    private final AiConfigGroupRepository repository;
    private final AiSettingRepository settingRepository;
    private final AiProperties defaults;
    private final String internalToken;
    /** 启用组快照缓存（60s TTL），配置变更时主动失效 */
    private volatile Snapshot cached;
    private volatile long cachedAt;
    private volatile AiConfigGroup cachedGroup;

    public AiConfigGroupService(AiConfigGroupRepository repository, AiSettingRepository settingRepository,
                                AiProperties defaults,
                                @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken) {
        this.repository = repository;
        this.settingRepository = settingRepository;
        this.defaults = defaults;
        this.internalToken = internalToken;
    }

    // ---------- 运行时快照（AiGateway 消费） ----------

    public Snapshot snapshot() {
        AiConfigGroup group = currentGroup();
        return new Snapshot(
                "openai-compatible",
                firstNonBlank(group.getBaseUrl(), defaults.baseUrl()),
                CryptoUtil.decrypt(group.getApiKeyEnc(), internalToken),
                firstNonBlank(group.getChatModel(), defaults.chatModel()),
                firstNonBlank(group.getAnswerModel(), defaults.answerModel()),
                firstNonBlank(group.getJudgeModel(), defaults.judgeModel()),
                firstNonBlank(group.getAsrModel(), defaults.asrModel()),
                firstNonBlank(group.getEmbeddingModel(), defaults.embeddingModel()));
    }

    private AiConfigGroup currentGroup() {
        long now = System.currentTimeMillis();
        AiConfigGroup group = cachedGroup;
        if (group != null && now - cachedAt < CACHE_TTL_MS) {
            return group;
        }
        synchronized (this) {
            if (cachedGroup != null && System.currentTimeMillis() - cachedAt < CACHE_TTL_MS) {
                return cachedGroup;
            }
            AiConfigGroup latest = repository.findByEnabledTrue().orElse(null);
            if (latest == null) {
                seedIfEmpty();
                latest = repository.findByEnabledTrue().orElse(null);
            }
            cachedGroup = latest;
            cachedAt = System.currentTimeMillis();
            return latest;
        }
    }

    /** 无任何配置组时：环境变量 + 旧 ai_settings 播种"默认配置"并启用，保证升级平滑。 */
    @Transactional
    public void seedIfEmpty() {
        if (repository.count() > 0) {
            return;
        }
        Map<String, String> legacy = new LinkedHashMap<>();
        settingRepository.findAll().forEach(setting -> legacy.put(setting.getKey(), setting.getValue()));
        AiConfigGroup group = new AiConfigGroup();
        applyFields(group, new AiGroupCommand("默认配置",
                legacy.getOrDefault("base_url", defaults.baseUrl()), legacy.get("api_key"),
                legacy.getOrDefault("chat_model", defaults.chatModel()),
                legacy.getOrDefault("answer_model", defaults.answerModel()),
                legacy.getOrDefault("judge_model", defaults.judgeModel()),
                legacy.getOrDefault("asr_model", defaults.asrModel()),
                legacy.getOrDefault("embedding_model", defaults.embeddingModel()),
                null, "首次启动自动播种"));
        group.setEnabled(true);
        save(group);
        log.info("已从环境变量/旧配置播种默认 AI 配置组 id={}", group.getId());
    }

    // ---------- 管理端 CRUD ----------

    public List<AiGroupView> list() {
        seedIfEmpty();
        List<AiGroupView> views = new ArrayList<>();
        for (AiConfigGroup group : repository.findAllByOrderByCreatedAtAsc()) {
            views.add(toView(group));
        }
        return views;
    }

    @Transactional
    public AiGroupView create(AiGroupCommand command) {
        AiConfigGroup group = new AiConfigGroup();
        applyFields(group, command);
        save(group);
        return toView(group);
    }

    @Transactional
    public AiGroupView update(String id, AiGroupCommand command) {
        AiConfigGroup group = repository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("GROUP_NOT_FOUND", "配置组不存在"));
        applyFields(group, command);
        group.touch();
        repository.save(group);
        invalidate();
        return toView(group);
    }

    @Transactional
    public void delete(String id) {
        AiConfigGroup group = repository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("GROUP_NOT_FOUND", "配置组不存在"));
        if (group.isEnabled()) {
            throw BusinessException.badRequest("GROUP_ENABLED", "启用中的配置组不可删除，请先启用其他配置组");
        }
        repository.delete(group);
    }

    @Transactional
    public AiGroupView enable(String id) {
        AiConfigGroup target = repository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("GROUP_NOT_FOUND", "配置组不存在"));
        // 先全部下线再启用目标，避免 partial unique index 冲突
        for (AiConfigGroup group : repository.findAll()) {
            if (group.isEnabled()) {
                group.setEnabled(false);
                group.touch();
                repository.save(group);
            }
        }
        target.setEnabled(true);
        target.touch();
        repository.save(target);
        invalidate();
        return toView(target);
    }

    /** 试连通：用该组配置发一次最小对话请求，返回耗时与错误信息。 */
    public TestResult test(String id) {
        AiConfigGroup group = repository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("GROUP_NOT_FOUND", "配置组不存在"));
        String apiKey = CryptoUtil.decrypt(group.getApiKeyEnc(), internalToken);
        if (apiKey.isBlank()) {
            return new TestResult(false, 0, "未配置 API Key");
        }
        long start = System.currentTimeMillis();
        try {
            dev.langchain4j.model.openai.OpenAiChatModel probe = dev.langchain4j.model.openai.OpenAiChatModel.builder()
                    .baseUrl(normalize(group.getBaseUrl()))
                    .apiKey(apiKey)
                    .modelName(firstNonBlank(group.getChatModel(), defaults.chatModel()))
                    .temperature(0.0)
                    .maxTokens(16)
                    .timeout(java.time.Duration.ofSeconds(20))
                    .build();
            String reply = probe.chat("ping");
            long latency = System.currentTimeMillis() - start;
            return new TestResult(reply != null && !reply.isBlank(), latency,
                    reply == null || reply.isBlank() ? "模型返回为空" : "");
        } catch (Exception e) {
            return new TestResult(false, System.currentTimeMillis() - start, e.getMessage());
        }
    }

    // ---------- 内部工具 ----------

    private void applyFields(AiConfigGroup group, AiGroupCommand command) {
        if (command.name() == null || command.name().isBlank()) {
            throw BusinessException.badRequest("EMPTY_NAME", "配置组名称不能为空");
        }
        group.setId(group.getId() == null ? UUID.randomUUID().toString() : group.getId());
        group.setName(command.name().trim());
        group.setBaseUrl(command.baseUrl() == null ? "" : command.baseUrl().trim());
        group.setChatModel(orDefault(command.chatModel(), defaults.chatModel()));
        group.setAnswerModel(orDefault(command.answerModel(), defaults.answerModel()));
        group.setJudgeModel(orDefault(command.judgeModel(), defaults.judgeModel()));
        group.setAsrModel(orDefault(command.asrModel(), defaults.asrModel()));
        group.setEmbeddingModel(orDefault(command.embeddingModel(), defaults.embeddingModel()));
        group.setEmbedDim(command.embedDim() == null || command.embedDim() <= 0 ? 1536 : command.embedDim());
        group.setRemark(command.remark() == null ? "" : command.remark().trim());
        // apiKey 仅在非空时覆盖（留空保持不变）
        if (command.apiKey() != null && !command.apiKey().isBlank()) {
            group.setApiKeyEnc(CryptoUtil.encrypt(command.apiKey().trim(), internalToken));
        }
        Instant now = Instant.now();
        if (group.getCreatedAt() == null) {
            group.setCreatedAt(now);
        }
        group.setUpdatedAt(now);
    }

    private void save(AiConfigGroup group) {
        repository.save(group);
        invalidate();
    }

    private void invalidate() {
        cachedGroup = null;
        cachedAt = 0;
    }

    private AiGroupView toView(AiConfigGroup group) {
        String plain = CryptoUtil.decrypt(group.getApiKeyEnc(), internalToken);
        String masked = plain.isBlank() ? "" : "***" + plain.substring(Math.max(0, plain.length() - 4));
        return new AiGroupView(group.getId(), group.getName(), group.getBaseUrl(),
                group.getChatModel(), group.getAnswerModel(), group.getJudgeModel(), group.getAsrModel(),
                group.getEmbeddingModel(), group.getEmbedDim(), group.isEnabled(), masked, group.getRemark());
    }

    private static String normalize(String baseUrl) {
        String root = firstNonBlank(baseUrl, "https://api.openai.com/v1").trim();
        return root.endsWith("/") ? root.substring(0, root.length() - 1) : root;
    }

    private static String firstNonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String orDefault(String value, String fallback) {
        return firstNonBlank(value, fallback);
    }

    public record Snapshot(String provider, String baseUrl, String apiKey, String chatModel,
                           String answerModel, String judgeModel, String asrModel, String embeddingModel) {
    }

    public record AiGroupView(String id, String name, String baseUrl, String chatModel, String answerModel,
                              String judgeModel, String asrModel, String embeddingModel, int embedDim,
                              boolean enabled, String apiKeyMasked, String remark) {
    }

    public record AiGroupCommand(String name, String baseUrl, String apiKey, String chatModel,
                                 String answerModel, String judgeModel, String asrModel,
                                 String embeddingModel, Integer embedDim, String remark) {
    }

    public record TestResult(boolean ok, long latencyMs, String error) {
    }
}
```

- [ ] **Step 5: AiGateway 切换到新服务**

`AiGateway.java` 两处修改：
1. 字段与构造器：`private final AiConfigService configService;` → `private final AiConfigGroupService configService;`，构造器参数类型同步；
2. 方法内 `AiConfigService.Snapshot config = configService.snapshot();`（共 3 处：judge/answer/transcribe/embed/chat）→ `AiConfigGroupService.Snapshot config = configService.snapshot();`（record 字段名不变，无需其他改动）。

- [ ] **Step 6: 删除旧 AiConfigService**

删除文件 `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/service/AiConfigService.java`（Task 5 会同步修好所有引用后编译）。

- [ ] **Step 7: 提交（编译在 Task 5 一并验证）**

```bash
git add springcloud-v2/services/ai-service
git commit -m "feat(ai): AI 配置组实体/仓库/服务（加密落库、启用热切换、试连通、播种迁移）"
```

---

### Task 5: ai-service 管理端点 + 旧引用修复

**Files:**
- Modify: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/web/AiAdminController.java`（整体重写）
- Modify: `springcloud-v2/services/ai-service/src/main/java/com/aiinterview/v2/ai/web/InternalAiController.java`（构造器类型 + /config GET 改造、删除 PUT /config）
- Modify: `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/AdminController.java`（删除 aiConfig/updateAiConfig 与 /config 的 ai 合并）
- Delete: `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/client/AiAdminClient.java`
- Delete: `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/dto/AiConfigView.java`
- Delete: `springcloud-v2/services/admin-service/src/main/java/com/aiinterview/v2/admin/dto/AiConfigCommand.java`

**Interfaces:**
- Consumes: Task 4 `AiConfigGroupService`（list/create/update/delete/enable/test/snapshot）。
- Produces: REST `GET/POST /api/v2/ai/config-groups`、`PUT/DELETE /api/v2/ai/config-groups/{id}`、`POST /api/v2/ai/config-groups/{id}/enable`、`POST /api/v2/ai/config-groups/{id}/test`（Task 8 前端调用）。

- [ ] **Step 1: 重写 AiAdminController**

```java
package com.aiinterview.v2.ai.web;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 配置组管理入口（仅管理员）：多组配置的增删改查、启用切换与试连通。
 */
@RestController
@RequestMapping(ApiPaths.API_V2 + "/ai")
public class AiAdminController {

    private final AiConfigGroupService configGroups;

    public AiAdminController(AiConfigGroupService configGroups) {
        this.configGroups = configGroups;
    }

    @GetMapping("/config-groups")
    public ApiResponse<List<AiConfigGroupService.AiGroupView>> list() {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.list());
    }

    @PostMapping("/config-groups")
    public ApiResponse<AiConfigGroupService.AiGroupView> create(
            @RequestBody AiConfigGroupService.AiGroupCommand command) {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.create(command));
    }

    @PutMapping("/config-groups/{id}")
    public ApiResponse<AiConfigGroupService.AiGroupView> update(
            @PathVariable String id, @RequestBody AiConfigGroupService.AiGroupCommand command) {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.update(id, command));
    }

    @DeleteMapping("/config-groups/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        UserContext.requireAdmin();
        configGroups.delete(id);
        return ApiResponse.ok(null);
    }

    @PostMapping("/config-groups/{id}/enable")
    public ApiResponse<AiConfigGroupService.AiGroupView> enable(@PathVariable String id) {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.enable(id));
    }

    @PostMapping("/config-groups/{id}/test")
    public ApiResponse<AiConfigGroupService.TestResult> test(@PathVariable String id) {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.test(id));
    }
}
```

- [ ] **Step 2: 修 InternalAiController**

构造器：`AiConfigService configService` → `AiConfigGroupService configService`；

`/config` GET 改为返回启用组视图（保留给运维观测），删除 PUT `/config` 方法：

```java
    @GetMapping("/config")
    public ApiResponse<AiConfigGroupService.AiGroupView> config() {
        AiConfigGroupService.Snapshot snapshot = configService.snapshot();
        // 快照不含组 id，这里仅返回运行时生效配置摘要
        return ApiResponse.ok(new AiConfigGroupService.AiGroupView("", "运行中配置",
                snapshot.baseUrl(), snapshot.chatModel(), snapshot.answerModel(), snapshot.judgeModel(),
                snapshot.asrModel(), snapshot.embeddingModel(), 0, true,
                snapshot.apiKey().isBlank() ? "" : "***configured", ""));
    }
```

同时删除原 `updateConfig` 方法与 `AiConfigService.ConfigCommand/ConfigView` 相关引用。

- [ ] **Step 3: 清理 admin-service 旧代理**

1. 删除 `AiAdminClient.java`、`AiConfigView.java`、`AiConfigCommand.java` 三个文件；
2. `AdminController.java`：删除 import `AiAdminClient`/`AiConfigCommand`/`AiConfigView`、字段 `aiAdminClient`、构造器参数、`aiConfig()`、`updateAiConfig()` 两个方法；`config()` 方法中删除 `try { ApiResponse<AiConfigView> ai = ... } ... result.put("ai", ...)` 段落（`config()` 只返回 `configService.all()`）。

- [ ] **Step 4: 全量编译验证**

Run: `mvn -q -DskipTests package -pl ai-service,admin-service -am`（cwd: `springcloud-v2/services`）
Expected: BUILD SUCCESS（若有遗漏引用按报错逐一清理）

- [ ] **Step 5: 提交**

```bash
git add -A springcloud-v2/services/ai-service springcloud-v2/services/admin-service
git commit -m "feat(ai): AI 配置组管理端点；admin-service 移除单组配置代理"
```

---

### Task 6: knowledge-service 动态读取启用配置组

**Files:**
- Create: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/config/AiGroupConfigProvider.java`
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/service/EmbeddingService.java`
- Modify: `springcloud-v2/services/knowledge-service/src/main/java/com/aiinterview/v2/knowledge/config/VectorStoreConfig.java`（删除静态 embeddingModel bean）

**Interfaces:**
- Consumes: `ai.ai_config_group` 表（Task 4）、`CryptoUtil`（Task 1）。
- Produces: `AiGroupConfigProvider.current() -> GroupConfig(baseUrl, apiKey, embeddingModel, embedDim, enabled)`，60s TTL 缓存；`EmbeddingService` 改为按配置指纹动态构建 `OpenAiEmbeddingModel`。

- [ ] **Step 1: AiGroupConfigProvider**

```java
package com.aiinterview.v2.knowledge.config;

import com.aiinterview.v2.common.util.CryptoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 读取 ai-service 库中启用中的 AI 配置组（60s TTL），
 * knowledge-service 据此动态构建 embedding 模型；读取失败回退本服务环境变量。
 */
@Component
public class AiGroupConfigProvider {

    private static final Logger log = LoggerFactory.getLogger(AiGroupConfigProvider.class);
    private static final long CACHE_TTL_MS = 60_000;

    private final JdbcTemplate jdbcTemplate;
    private final String internalToken;
    private final String envBaseUrl;
    private final String envApiKey;
    private final String envModel;
    private final int envDim;
    private volatile GroupConfig cached;
    private volatile long cachedAt;

    public AiGroupConfigProvider(JdbcTemplate jdbcTemplate,
                                 @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken,
                                 @Value("${ai.knowledge.ai-base-url:https://api.openai.com/v1}") String envBaseUrl,
                                 @Value("${ai.knowledge.ai-api-key:}") String envApiKey,
                                 @Value("${ai.knowledge.embedding-model:text-embedding-3-small}") String envModel,
                                 @Value("${ai.knowledge.embed-dim:1536}") int envDim) {
        this.jdbcTemplate = jdbcTemplate;
        this.internalToken = internalToken;
        this.envBaseUrl = envBaseUrl;
        this.envApiKey = envApiKey;
        this.envModel = envModel;
        this.envDim = envDim;
    }

    public GroupConfig current() {
        long now = System.currentTimeMillis();
        GroupConfig snapshot = cached;
        if (snapshot != null && now - cachedAt < CACHE_TTL_MS) {
            return snapshot;
        }
        synchronized (this) {
            if (cached != null && System.currentTimeMillis() - cachedAt < CACHE_TTL_MS) {
                return cached;
            }
            cached = load();
            cachedAt = System.currentTimeMillis();
            return cached;
        }
    }

    private GroupConfig load() {
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT base_url, api_key_enc, embedding_model, embed_dim "
                            + "FROM ai.ai_config_group WHERE enabled = TRUE LIMIT 1");
            if (!rows.isEmpty()) {
                Map<String, Object> row = rows.get(0);
                String apiKey = CryptoUtil.decrypt(String.valueOf(row.getOrDefault("api_key_enc", "")), internalToken);
                return new GroupConfig(
                        String.valueOf(row.getOrDefault("base_url", envBaseUrl)),
                        apiKey,
                        String.valueOf(row.getOrDefault("embedding_model", envModel)),
                        row.get("embed_dim") instanceof Number number ? number.intValue() : envDim,
                        !apiKey.isBlank());
            }
        } catch (Exception e) {
            log.debug("读取 AI 配置组失败，回退环境变量: {}", e.getMessage());
        }
        return new GroupConfig(envBaseUrl, envApiKey, envModel, envDim, !envApiKey.isBlank());
    }

    public record GroupConfig(String baseUrl, String apiKey, String embeddingModel, int embedDim,
                              boolean enabled) {
    }
}
```

- [ ] **Step 2: EmbeddingService 改为动态模型**

整类中替换构造器与模型获取逻辑（其余 embed/embedOne/embedViaFeign 不变）：

```java
    private final ObjectProvider<EmbeddingModel> localModel; // 删除该字段
```

改为：

```java
    private final AiGroupConfigProvider configProvider;
    private final AiClient aiClient;
    /** 按配置指纹缓存模型实例，配置组切换后自动重建 */
    private final ConcurrentHashMap<String, EmbeddingModel> models = new ConcurrentHashMap<>();
```

构造器：

```java
    public EmbeddingService(AiGroupConfigProvider configProvider, AiClient aiClient) {
        this.configProvider = configProvider;
        this.aiClient = aiClient;
    }

    public boolean enabled() {
        return configProvider.current().enabled();
    }

    public String model() {
        return configProvider.current().embeddingModel();
    }

    private EmbeddingModel localModel() {
        AiGroupConfigProvider.GroupConfig config = configProvider.current();
        if (!config.enabled()) {
            return null;
        }
        String root = config.baseUrl().trim();
        if (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        String fingerprint = root + "|" + config.apiKey() + "|" + config.embeddingModel();
        return models.computeIfAbsent(fingerprint, ignored -> OpenAiEmbeddingModel.builder()
                .baseUrl(root)
                .apiKey(config.apiKey())
                .modelName(config.embeddingModel())
                .timeout(Duration.ofSeconds(60))
                .build());
    }
```

`embed` 方法内 `EmbeddingModel model = localModel.getIfAvailable();` → `EmbeddingModel model = localModel();`。
import 调整：删除 `ObjectProvider`、`@Value` 相关 import，新增 `AiGroupConfigProvider`、`dev.langchain4j.model.openai.OpenAiEmbeddingModel`、`java.time.Duration`、`java.util.concurrent.ConcurrentHashMap`。

- [ ] **Step 3: VectorStoreConfig 删除静态 embeddingModel bean**

删除 `embeddingModel(...)` 方法及其 `@ConditionalOnExpression`，删除不再使用的 import（`EmbeddingModel`、`OpenAiEmbeddingModel`、`Duration`）。Qdrant 相关 bean 保留。同时给 `docsEmbeddingStore`/`wikiEmbeddingStore` 的 dim 参数加运行时校验日志：dim 仍取 `${ai.knowledge.embed-dim:1536}`（集合维度在启动时固定，切换不同维度模型需重建集合——在 `ensureCollection` 中不改行为，仅注释说明）。

- [ ] **Step 4: 编译验证**

Run: `mvn -q -DskipTests package -pl knowledge-service -am`（cwd: `springcloud-v2/services`）
Expected: BUILD SUCCESS

- [ ] **Step 5: 提交**

```bash
git add springcloud-v2/services/knowledge-service
git commit -m "feat(kb): embedding 模型跟随 AI 配置组动态构建（60s TTL 配置缓存）"
```

---

### Task 7: 前端管理端——AI 配置组界面

**Files:**
- Create: `springcloud-v2/web/app/admin/AiConfigGroupsSection.tsx`
- Modify: `springcloud-v2/web/app/admin/page.tsx`（AiConfig 接口/EMPTY_AI/AiSection 删除，tab 指向新组件；SECTIONS 的 ai 文案更新）

**Interfaces:**
- Consumes: `lib/api` 的 `get/post/put/del`、`asRecord/asArray`、`showToast`；Task 5 REST 端点。
- Produces: 导出 `AiConfigGroupsSection` 组件，供 `page.tsx` 在 `tab === "ai"` 时渲染。

- [ ] **Step 1: 新建 AiConfigGroupsSection.tsx**

```tsx
"use client";

/**
 * AI 配置组管理：多组配置卡片 + 启用/试连通/编辑/删除。
 */
import { useCallback, useEffect, useState } from "react";
import { asArray, asRecord, del, get, post, put } from "@/lib/api";
import { showToast } from "../components/Toast";

interface AiGroup {
  id: string;
  name: string;
  baseUrl: string;
  chatModel: string;
  answerModel: string;
  judgeModel: string;
  asrModel: string;
  embeddingModel: string;
  embedDim: number;
  enabled: boolean;
  apiKeyMasked: string;
  remark: string;
}

interface GroupForm {
  name: string;
  baseUrl: string;
  apiKey: string;
  chatModel: string;
  answerModel: string;
  judgeModel: string;
  asrModel: string;
  embeddingModel: string;
  embedDim: string;
  remark: string;
}

const EMPTY_FORM: GroupForm = {
  name: "", baseUrl: "", apiKey: "", chatModel: "", answerModel: "",
  judgeModel: "", asrModel: "", embeddingModel: "", embedDim: "1536", remark: "",
};

function normalize(raw: unknown): AiGroup[] {
  return asArray(asRecord(raw).items ?? raw).map((item) => ({
    id: String(item.id ?? ""),
    name: String(item.name ?? ""),
    baseUrl: String(item.baseUrl ?? item.base_url ?? ""),
    chatModel: String(item.chatModel ?? item.chat_model ?? ""),
    answerModel: String(item.answerModel ?? item.answer_model ?? ""),
    judgeModel: String(item.judgeModel ?? item.judge_model ?? ""),
    asrModel: String(item.asrModel ?? item.asr_model ?? ""),
    embeddingModel: String(item.embeddingModel ?? item.embedding_model ?? ""),
    embedDim: Number(item.embedDim ?? item.embed_dim ?? 1536) || 1536,
    enabled: Boolean(item.enabled),
    apiKeyMasked: String(item.apiKeyMasked ?? item.api_key_masked ?? ""),
    remark: String(item.remark ?? ""),
  }));
}

export default function AiConfigGroupsSection() {
  const [groups, setGroups] = useState<AiGroup[]>([]);
  const [editingId, setEditingId] = useState<string | null>(null); // null=列表态，"new"=新建
  const [form, setForm] = useState<GroupForm>(EMPTY_FORM);
  const [saving, setSaving] = useState(false);
  const [testing, setTesting] = useState<string | null>(null);

  const reload = useCallback(() => {
    get<unknown>("/ai/config-groups")
      .then((raw) => setGroups(normalize(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(reload, [reload]);

  function startCreate() {
    setForm(EMPTY_FORM);
    setEditingId("new");
  }

  function startEdit(group: AiGroup) {
    setForm({
      name: group.name, baseUrl: group.baseUrl, apiKey: "",
      chatModel: group.chatModel, answerModel: group.answerModel,
      judgeModel: group.judgeModel, asrModel: group.asrModel,
      embeddingModel: group.embeddingModel, embedDim: String(group.embedDim),
      remark: group.remark,
    });
    setEditingId(group.id);
  }

  async function save() {
    setSaving(true);
    try {
      const payload = {
        name: form.name,
        baseUrl: form.baseUrl,
        apiKey: form.apiKey || undefined, // 留空表示不修改密钥
        chatModel: form.chatModel, answerModel: form.answerModel,
        judgeModel: form.judgeModel, asrModel: form.asrModel,
        embeddingModel: form.embeddingModel,
        embedDim: Number(form.embedDim) || 1536,
        remark: form.remark,
      };
      if (editingId === "new") {
        await post("/ai/config-groups", payload);
        showToast("配置组已创建");
      } else if (editingId) {
        await put(`/ai/config-groups/${editingId}`, payload);
        showToast("配置组已保存，60 秒内全局生效");
      }
      setEditingId(null);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setSaving(false);
    }
  }

  async function enable(group: AiGroup) {
    try {
      await post(`/ai/config-groups/${group.id}/enable`, {});
      showToast(`已启用「${group.name}」`);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function remove(group: AiGroup) {
    try {
      await del(`/ai/config-groups/${group.id}`);
      showToast("已删除");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function test(group: AiGroup) {
    setTesting(group.id);
    try {
      const raw = await post<unknown>(`/ai/config-groups/${group.id}/test`, {});
      const body = asRecord(raw);
      if (body.ok) {
        showToast(`连通成功，耗时 ${body.latencyMs}ms`);
      } else {
        showToast(`连通失败：${body.error || "未知错误"}`, true);
      }
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setTesting(null);
    }
  }

  if (editingId !== null) {
    return (
      <>
        <div className="section-title">{editingId === "new" ? "新建 AI 配置组" : "编辑 AI 配置组"}</div>
        <div className="card" style={{ marginTop: 12 }}>
          <div className="form-grid">
            {([
              ["name", "配置组名称（如：生产-DeepSeek）"],
              ["baseUrl", "API Base URL"],
              ["apiKey", "API Key（编辑时留空表示不修改）"],
              ["chatModel", "对话模型"],
              ["answerModel", "实时回答模型"],
              ["judgeModel", "评分模型"],
              ["asrModel", "语音识别模型"],
              ["embeddingModel", "向量模型"],
              ["embedDim", "向量维度"],
              ["remark", "备注"],
            ] as [keyof GroupForm, string][]).map(([key, label]) => (
              <div key={key}>
                <label>{label}</label>
                <input
                  type={key === "apiKey" ? "password" : "text"}
                  value={form[key]}
                  autoComplete="off"
                  onChange={(e) => setForm({ ...form, [key]: e.target.value })}
                />
              </div>
            ))}
          </div>
          <div style={{ marginTop: 12, display: "flex", gap: 8 }}>
            <button className="btn-sm" disabled={saving} onClick={save}>{saving ? "保存中…" : "保存"}</button>
            <button className="btn-sm" onClick={() => setEditingId(null)}>取消</button>
          </div>
        </div>
      </>
    );
  }

  return (
    <>
      <div className="section-title" style={{ display: "flex", justifyContent: "space-between" }}>
        <span>AI 配置组</span>
        <button className="btn-sm" onClick={startCreate}>+ 新建配置组</button>
      </div>
      <div className="hint" style={{ marginTop: 4 }}>
        启用其中一组即全平台生效（60 秒内热切换）；向量维度变更需与 Qdrant 集合维度一致（默认 1536）。
      </div>
      {groups.map((group) => (
        <div key={group.id} className="card" style={{ marginTop: 12 }}>
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
            <strong>{group.name}</strong>
            <span className={`badge ${group.enabled ? "green" : ""}`}>{group.enabled ? "已启用" : "未启用"}</span>
          </div>
          <div className="hint" style={{ marginTop: 6 }}>
            {group.baseUrl || "（未填 Base URL，用默认）"} · 对话 {group.chatModel} · 向量 {group.embeddingModel}
            (dim={group.embedDim}) · Key {group.apiKeyMasked || "未配置"}
            {group.remark && <> · {group.remark}</>}
          </div>
          <div style={{ marginTop: 10, display: "flex", gap: 8, flexWrap: "wrap" }}>
            {!group.enabled && <button className="btn-sm" onClick={() => enable(group)}>启用</button>}
            <button className="btn-sm" disabled={testing === group.id} onClick={() => test(group)}>
              {testing === group.id ? "测试中…" : "试连通"}
            </button>
            <button className="btn-sm" onClick={() => startEdit(group)}>编辑</button>
            {!group.enabled && <button className="btn-sm" onClick={() => remove(group)}>删除</button>}
          </div>
        </div>
      ))}
      {groups.length === 0 && <div className="hint" style={{ marginTop: 12 }}>暂无配置组，点击右上角新建</div>}
    </>
  );
}
```

注意：实现时先确认 `lib/api.ts` 导出了 `del`；若导出名不同（如 `del`/`deleteFn`），以实际为准统一。

- [ ] **Step 2: page.tsx 接线**

1. 删除 `interface AiConfig`、`const EMPTY_AI`、`function AiSection()` 及其内部常量（约 835-940 行区域）；
2. import 新组件：`import AiConfigGroupsSection from "./AiConfigGroupsSection";`
3. `SECTIONS` 中 ai 项文案改为 `{ key: "ai", label: "AI 配置", desc: "多组模型配置，启用一组全局生效" }`；
4. 渲染处 `{tab === "ai" && <AiSection />}` → `{tab === "ai" && <AiConfigGroupsSection />}`。

- [ ] **Step 3: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过、无 TS 错误

- [ ] **Step 4: 提交**

```bash
git add springcloud-v2/web/app/admin
git commit -m "feat(web-admin): AI 配置组管理界面（多组/启用/试连通）"
```

---

### Task 8: 前端管理端——全局知识库界面

**Files:**
- Create: `springcloud-v2/web/app/admin/GlobalKbSection.tsx`
- Modify: `springcloud-v2/web/app/admin/page.tsx`（新增 tab `gkb`）

**Interfaces:**
- Consumes: Task 2 REST 端点 `/knowledge/admin/documents`；`lib/api`、`showToast`。
- Produces: 导出 `GlobalKbSection` 组件。

- [ ] **Step 1: 新建 GlobalKbSection.tsx**

```tsx
"use client";

/**
 * 全局知识库管理：上传行业专业知识/面试官资料，全员面试检索可见。
 */
import { useCallback, useEffect, useRef, useState } from "react";
import { asArray, asRecord, del, get } from "@/lib/api";
import { showToast } from "../components/Toast";

interface GlobalDoc {
  id: string;
  filename: string;
  fileType: string;
  sizeBytes: number;
  chunkCount: number;
  status: string;
  error: string;
  createdAt: number;
}

function fmtSize(bytes: number): string {
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

const STATUS_TEXT: Record<string, string> = {
  PROCESSING: "解析中", INDEXING: "索引中", READY: "就绪", FAILED: "失败",
};

export default function GlobalKbSection() {
  const [docs, setDocs] = useState<GlobalDoc[]>([]);
  const [uploading, setUploading] = useState(false);
  const fileRef = useRef<HTMLInputElement>(null);

  const reload = useCallback(() => {
    get<unknown>("/knowledge/admin/documents")
      .then((raw) => {
        const items = asArray(asRecord(raw).items ?? raw);
        setDocs(items.map((item) => ({
          id: String(item.id ?? ""),
          filename: String(item.filename ?? ""),
          fileType: String(item.fileType ?? item.file_type ?? ""),
          sizeBytes: Number(item.sizeBytes ?? item.size_bytes ?? 0) || 0,
          chunkCount: Number(item.chunkCount ?? item.chunk_count ?? 0) || 0,
          status: String(item.status ?? ""),
          error: String(item.error ?? ""),
          createdAt: Number(item.createdAt ?? item.created_at ?? 0) || 0,
        })));
      })
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(() => {
    reload();
    // 解析/索引异步进行，10s 轮询刷新状态
    const timer = setInterval(reload, 10_000);
    return () => clearInterval(timer);
  }, [reload]);

  async function upload(file: File) {
    setUploading(true);
    try {
      const form = new FormData();
      form.append("file", file);
      const res = await fetch("/api/v2/knowledge/admin/documents", {
        method: "POST",
        headers: authHeaders(),
        body: form,
      });
      if (!res.ok) throw new Error((await res.json())?.message || "上传失败");
      showToast("已上传，解析索引中…");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setUploading(false);
      if (fileRef.current) fileRef.current.value = "";
    }
  }

  async function remove(doc: GlobalDoc) {
    try {
      await del(`/knowledge/admin/documents/${doc.id}`);
      showToast("已删除");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  return (
    <>
      <div className="section-title">全局知识库</div>
      <div className="card" style={{ marginTop: 12 }}>
        <div className="hint" style={{ marginBottom: 12 }}>
          上传行业专业知识、面试官专业度资料（txt/md/pdf/docx，≤20MB）。内容将向量入库，
          所有用户的面试助手检索与复盘都会参考；仅管理员可管理。
        </div>
        <input
          ref={fileRef}
          type="file"
          accept=".txt,.md,.markdown,.pdf,.docx"
          style={{ display: "none" }}
          onChange={(e) => e.target.files?.[0] && upload(e.target.files[0])}
        />
        <button className="btn-sm" disabled={uploading} onClick={() => fileRef.current?.click()}>
          {uploading ? "上传中…" : "上传文件"}
        </button>
      </div>
      {docs.map((doc) => (
        <div key={doc.id} className="card" style={{ marginTop: 12 }}>
          <div style={{ display: "flex", justifyContent: "space-between" }}>
            <strong>{doc.filename}</strong>
            <span className={`badge ${doc.status === "READY" ? "green" : doc.status === "FAILED" ? "red" : ""}`}>
              {STATUS_TEXT[doc.status] ?? doc.status}
            </span>
          </div>
          <div className="hint" style={{ marginTop: 6 }}>
            {fmtSize(doc.sizeBytes)} · {doc.chunkCount} 个分块 · {doc.error && <span style={{ color: "red" }}>{doc.error}</span>}
          </div>
          <div style={{ marginTop: 10 }}>
            <button className="btn-sm" onClick={() => remove(doc)}>删除</button>
          </div>
        </div>
      ))}
      {docs.length === 0 && <div className="hint" style={{ marginTop: 12 }}>暂无全局文档</div>}
    </>
  );
}
```

说明：上传走 `fetch` + `FormData`（`lib/api` 的 post 默认 JSON，不适合 multipart）。实现时按 `lib/api.ts` 中鉴权头的实际取法补齐 `authHeaders()`（如 `localStorage` token → `Authorization: Bearer ...`，以现有代码为准，可内联到 upload 内）。

- [ ] **Step 2: page.tsx 新增 tab**

1. `SectionKey` 联合类型加 `"gkb"`；
2. `SECTIONS` 在 ai 之后插入 `{ key: "gkb", label: "全局知识库", desc: "行业专业知识与面试官资料，全员检索" }`；
3. import `GlobalKbSection`，渲染处加 `{tab === "gkb" && <GlobalKbSection />}`。

- [ ] **Step 3: 构建验证**

Run: `npm run build`（cwd: `springcloud-v2/web`）
Expected: 编译通过

- [ ] **Step 4: 提交**

```bash
git add springcloud-v2/web/app/admin
git commit -m "feat(web-admin): 全局知识库管理界面（上传/列表/删除/状态轮询）"
```

---

### Task 9: 部署与冒烟验证

**Files:** 无代码改动；服务器 `59.80.19.15`，部署目录 `/opt/ai-interview-v2`。

- [ ] **Step 1: 本地全量编译**

Run: `mvn -q -DskipTests package`（cwd: `springcloud-v2/services`）
Expected: BUILD SUCCESS

- [ ] **Step 2: 上传源码到服务器并重建**

使用既有工具 `%TEMP%\ssh_put.py` / `%TEMP%\ssh_run.py`（密码读 `$env:SSH_PASSWORD`），流程与此前一致：

```bash
git archive --format=tar.gz -o "$env:TEMP\springcloud-v2.tgz" HEAD
# ssh_put.py 上传到 /opt/ai-interview-v2/src/，ssh_run.py 解压覆盖
# 服务器执行：
cd /opt/ai-interview-v2/src/springcloud-v2/deploy
docker compose -p ai-interview-v2 --env-file /opt/ai-interview-v2/.env build ai-service knowledge-service admin-service web
docker compose -p ai-interview-v2 --env-file /opt/ai-interview-v2/.env up -d ai-service knowledge-service admin-service web
```

- [ ] **Step 3: 验证迁移与健康**

```bash
# Flyway 迁移成功（两表结构）
docker exec ai-interview-v2-postgres-1 psql -U ai_interview -d ai_interview_v2 -c "\d ai.ai_config_group" -c "\d knowledge.documents"
# 服务健康
docker compose -p ai-interview-v2 --env-file /opt/ai-interview-v2/.env ps
```

Expected: `ai_config_group` 存在、`documents` 含 `scope` 列、容器全部 Up（个别服务因 Nacos 竞态重启属已知现象，等待 1-2 分钟后复查）。

- [ ] **Step 4: 冒烟清单（浏览器 http://59.80.19.15:18080）**

1. admin 登录（admin@ai-interview.local）→ 管理端出现「AI 配置」「全局知识库」两个 tab；
2. AI 配置 tab：能看到播种的「默认配置」组且为已启用；新建一个配置组（可填真实可用的 base_url/key/model）→ 试连通返回成功/失败与耗时 → 启用新组 → 60s 后上传知识库文档走向量化成功；
3. 全局知识库 tab：上传一个 md/pdf → 状态变「就绪」；
4. 用户端 `/kb` 上传个人文档 → 搜索能同时命中全局与个人内容（`/api/v2/knowledge/search` 命中里含全局文档文件名）；
5. 发起一场模拟面试 → 实时助手回答正常（引用全局库内容为加分项）；
6. 回滚预案：若 ai-service 起不来，`docker compose logs ai-service` 定位；迁移问题回滚 = 恢复上一版镜像 tag 重新 up（V3/V2 迁移只加列/加表，可共存）。

- [ ] **Step 5: 提交（如冒烟有小修）并推送**

```bash
git push origin master
```

---

## 自审记录

- **Spec 覆盖**：spec 第 4.1（scope/上传/RAG 检索合并/学习中心复用铺垫）→ Task 2/3；4.2（配置组表/加密/启用/试连通/播种/管理端 UI/知识服务动态消费）→ Task 4-8。spec 中"面试官专业度注入提示词"一段：当前架构无 AI 出题链路（场景题为管理员预置、Coach 已走双库 RAG），全局文档入库后自动被 Coach 与报告检索命中，无需改 interview-service——符合现状，不添加臆造接口。
- **类型一致性**：`AiConfigGroupService.Snapshot` 字段与原 `AiConfigService.Snapshot` 完全一致，`AiGateway` 仅改类型；`AiGroupView/AiGroupCommand/TestResult` 在 Task 4 定义、Task 5/7/8 使用一致。
- **风险点**：partial unique index 在 enable 先清后启的同一事务内操作，顺序正确；Qdrant 集合维度固定为启动时 env，UI 已提示维度需一致。
