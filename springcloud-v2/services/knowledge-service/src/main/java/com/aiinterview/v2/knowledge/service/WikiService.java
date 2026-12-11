package com.aiinterview.v2.knowledge.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.dto.WikiEntryView;
import com.aiinterview.v2.knowledge.entity.WikiEntry;
import com.aiinterview.v2.knowledge.repository.WikiChunkRepository;
import com.aiinterview.v2.knowledge.repository.WikiEntryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * LLM Wiki（标准模式）：面向 LLM 的知识库。
 * 入库 = 上传文件解析 → LLM 深度理解整理成规范 md → 存 wiki_entries（AI 整理失败回退原文直存）；
 * 索引 = 标题/分类/关键词/摘要，由 {@link WikiRetrievalService} 拼装成 index 清单供 LLM 检索；
 * 取数 = LLM 查索引定位条目 → 读 md 全文（见 WikiRetrievalService）。
 */
@Service
public class WikiService {

    private static final Logger log = LoggerFactory.getLogger(WikiService.class);

    private final WikiEntryRepository entries;
    private final WikiChunkRepository chunks;
    private final DocumentParser parser;
    private final WikiOrganizer organizer;
    private final WikiRetrievalService retrievalService;
    private final int chunkSize;

    public WikiService(WikiEntryRepository entries, WikiChunkRepository chunks, DocumentParser parser,
                       WikiOrganizer organizer, WikiRetrievalService retrievalService,
                       @Value("${ai.knowledge.chunk-size:500}") int chunkSize) {
        this.entries = entries;
        this.chunks = chunks;
        this.parser = parser;
        this.organizer = organizer;
        this.retrievalService = retrievalService;
        this.chunkSize = chunkSize;
    }

    // ---------- 入库 ----------

    /**
     * 上传文件 → AI 解析整理成 md 条目；AI 不可用回退原文直存。
     */
    public WikiEntryView ingest(String filename, byte[] bytes) {
        String name = filename == null || filename.isBlank() ? "document.txt" : filename;
        try {
            name = Paths.get(name).getFileName().toString();
        } catch (Exception ignored) {
            // 非法路径时退回原始文件名
        }
        String type = DocumentParser.fileType(name);
        if (!DocumentParser.supported(type)) {
            throw BusinessException.badRequest("UNSUPPORTED_TYPE", "仅支持 txt、md、pdf、docx 文件");
        }
        String raw;
        try {
            raw = parser.extract(name, bytes);
        } catch (Exception e) {
            throw BusinessException.badRequest("PARSE_FAILED", "文档解析失败，请确认文件格式完整");
        }
        if (raw == null || raw.isBlank()) {
            throw BusinessException.badRequest("EMPTY_CONTENT", "文档没有可解析的文本内容");
        }
        WikiEntry entry = WikiEntry.processing(UUID.randomUUID().toString(), truncate(name, 200),
                "", "", raw);
        entries.save(entry);
        organizeAndSave(entry, raw);
        return WikiEntryView.of(entries.findById(entry.getId()).orElse(entry));
    }

    /**
     * 手工创建：content 会被 AI 整理成规范 md（AI 不可用时原文直存）。
     */
    public WikiEntryView create(String title, String category, String tags, String content) {
        validate(title, content);
        WikiEntry entry = WikiEntry.processing(UUID.randomUUID().toString(), title.trim(),
                category == null ? "" : category.trim(), tags == null ? "" : tags.trim(), content);
        entries.save(entry);
        organizeAndSave(entry, content);
        return WikiEntryView.of(entries.findById(entry.getId()).orElse(entry));
    }

    public WikiEntryView update(String id, String title, String category, String tags, String content) {
        validate(title, content);
        WikiEntry entry = entries.findById(id)
                .orElseThrow(() -> BusinessException.notFound("WIKI_NOT_FOUND", "Wiki 条目不存在"));
        entry.apply(title.trim(), category, tags, content);
        entries.save(entry);
        organizeAndSave(entry, content);
        return WikiEntryView.of(entries.findById(entry.getId()).orElse(entry));
    }

    @Transactional
    public void delete(String id) {
        WikiEntry entry = entries.findById(id)
                .orElseThrow(() -> BusinessException.notFound("WIKI_NOT_FOUND", "Wiki 条目不存在"));
        chunks.deleteByEntryId(entry.getId());
        entries.delete(entry);
    }

    /**
     * 全量重新整理：对既有条目重跑 LLM 整理（AI 不可用时保持原状）。
     */
    public int reindexAll() {
        List<WikiEntry> list = entries.findAllByOrderByUpdatedAtDesc();
        int count = 0;
        for (WikiEntry entry : list) {
            entry.indexed(entry.getChunkCount());
            entries.save(entry);
            organizeAndSave(entry, entry.getContent());
            count++;
        }
        return count;
    }

    // ---------- 查询 ----------

    public List<WikiEntryView> list(String category) {
        List<WikiEntry> list = category == null || category.isBlank()
                ? entries.findAllByOrderByUpdatedAtDesc()
                : entries.findByCategoryOrderByUpdatedAtDesc(category.trim());
        return WikiEntryView.of(list);
    }

    public WikiEntryView get(String id) {
        return WikiEntryView.of(entries.findById(id)
                .orElseThrow(() -> BusinessException.notFound("WIKI_NOT_FOUND", "Wiki 条目不存在")));
    }

    public SearchView search(String query, Integer topK) {
        return retrievalService.retrieve(query, topK);
    }

    public String indexFile() {
        return retrievalService.indexMarkdown();
    }

    public boolean aiAvailable() {
        return organizer.available() && retrievalService.aiAvailable();
    }

    public Map<String, Object> stats() {
        Map<String, Object> view = new HashMap<>();
        view.put("entries", entries.count());
        view.put("ready", entries.countByStatus(WikiEntry.READY));
        view.put("failed", entries.countByStatus(WikiEntry.FAILED));
        view.put("retrieval", retrievalService.aiAvailable() ? "wiki_index_llm" : "keyword");
        view.put("organizer", organizer.available() ? "llm" : "raw");
        return view;
    }

    // ---------- 内部实现 ----------

    private void organizeAndSave(WikiEntry entry, String rawText) {
        WikiOrganizer.Organized organized = organizer.organize(rawText);
        if (organized != null) {
            entry.applyOrganized(organized.title(), organized.category(), organized.keywords(),
                    organized.summary(), organized.keywords(), organized.content());
        }
        entry.ready(1);
        entries.save(entry);
    }

    private void validate(String title, String content) {
        if (title == null || title.isBlank()) {
            throw BusinessException.badRequest("EMPTY_TITLE", "标题不能为空");
        }
        if (content == null || content.isBlank()) {
            throw BusinessException.badRequest("EMPTY_CONTENT", "内容不能为空");
        }
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max);
    }
}
