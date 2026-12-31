package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.dto.QuestionPageView;
import com.aiinterview.v2.question.dto.QuestionStatsView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.aiinterview.v2.question.repository.QuestionSpecs;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 题库管理：CRUD + 发布/下架 + 统计。对外管理端（requireAdmin）与 /internal/questions 内部接口共用本服务。
 * 仅 PUBLISHED 的题目会被推荐与刷题会话使用。
 */
@Service
public class QuestionAdminService {

    private static final int MAX_PAGE_SIZE = 100;

    private final QuestionRepository questionRepository;
    private final QuestionCategories categories;

    public QuestionAdminService(QuestionRepository questionRepository, QuestionCategories categories) {
        this.questionRepository = questionRepository;
        this.categories = categories;
    }

    @Transactional
    public QuestionView create(String operatorId, QuestionCommand command) {
        Question question = newQuestion(operatorId, command, parseStatus(command.status()));
        assignCategory(question, command.categoryId());
        return QuestionView.from(questionRepository.save(question), true);
    }

    private Question newQuestion(String operatorId, QuestionCommand command, QuestionStatus status) {
        return Question.create(UUID.randomUUID().toString(), operatorId, command.title().trim(), command.content(),
                parseType(command.type()), command.category(), parseDifficulty(command.difficulty()),
                command.tags(), command.referenceAnswer(), status);
    }

    public record BatchResult(int added, int skipped) {}

    @Transactional
    public BatchResult importDrafts(String operatorId, String categoryId, java.util.List<QuestionCommand> commands) {
        var category = categories.lock(categoryId);
        int added = 0;
        for (QuestionCommand command : commands) {
            if (questionRepository.existsByCategoryIdAndTitleIgnoreCase(categoryId, command.title().trim())) continue;
            Question question = newQuestion(operatorId, command, QuestionStatus.DRAFT);
            question.assignCategory(category.id(), category.name());
            question.markAiAdopted();
            questionRepository.save(question);
            added++;
        }
        return new BatchResult(added, commands.size() - added);
    }

    private void assignCategory(Question question, String categoryId) {
        if (categoryId == null) return;
        if (categoryId.isBlank()) {
            question.assignCategory(null, "");
            return;
        }
        var node = categories.require(categoryId);
        question.assignCategory(node.id(), node.name());
    }

    @Transactional
    public QuestionView update(String id, QuestionCommand command) {
        Question question = requireQuestion(id);
        // 传入 null（未提供该字段）时实体保持原值，实现 PATCH 的"null = 不改"语义
        question.update(command.title(), command.content(), parseType(command.type()),
                question.getCategoryId() == null ? command.category() : null, parseDifficulty(command.difficulty()),
                command.tags(), command.referenceAnswer());
        assignCategory(question, command.categoryId());
        return QuestionView.from(questionRepository.save(question), true);
    }

    @Transactional
    public void delete(String id) {
        Question question = requireQuestion(id);
        questionRepository.delete(question);
    }

    @Transactional
    public QuestionView publish(String id) {
        Question question = requireQuestion(id);
        question.publish();
        return QuestionView.from(questionRepository.save(question), true);
    }

    @Transactional
    public QuestionView disable(String id) {
        Question question = requireQuestion(id);
        question.disable();
        return QuestionView.from(questionRepository.save(question), true);
    }

    @Transactional(readOnly = true)
    public QuestionView get(String id) {
        return QuestionView.from(requireQuestion(id), true);
    }

    @Transactional(readOnly = true)
    public QuestionPageView list(QuestionStatus status, QuestionType type, String category,
                                 String keyword, int page, int size) {
        return list(status, type, category, keyword, page, size, null, null, null);
    }

    @Transactional(readOnly = true)
    public QuestionPageView list(QuestionStatus status, QuestionType type, String category,
                                 String keyword, int page, int size, String categoryId,
                                 Difficulty difficulty, com.aiinterview.v2.question.entity.QuestionSource source) {
        int safeSize = Math.min(Math.max(size <= 0 ? 20 : size, 1), MAX_PAGE_SIZE);
        boolean unclassified = "unclassified".equals(categoryId);
        var categoryIds = categoryId == null || categoryId.isBlank() || unclassified ? null : categories.subtree(categoryId);
        var filters = QuestionSpecs.withFilters(status, type, category, keyword, categoryIds, difficulty, source);
        if (unclassified) filters = filters.and((root, query, cb) -> cb.isNull(root.get("categoryId")));
        Page<Question> result = questionRepository.findAll(filters,
                PageRequest.of(Math.max(page, 0), safeSize, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        return new QuestionPageView(
                result.getContent().stream().map(q -> QuestionView.from(q, true)).toList(),
                result.getTotalElements(), result.getNumber(), safeSize);
    }

    @Transactional(readOnly = true)
    public QuestionStatsView stats() {
        Map<String, Long> byType = new LinkedHashMap<>();
        for (Object[] row : questionRepository.countByType()) {
            byType.put(((QuestionType) row[0]).name(), (Long) row[1]);
        }
        Map<String, Long> byCategory = new LinkedHashMap<>();
        for (Object[] row : questionRepository.countByCategory()) {
            String category = (String) row[0];
            byCategory.put(category == null || category.isBlank() ? "未分类" : category, (Long) row[1]);
        }
        return new QuestionStatsView(
                questionRepository.count(),
                questionRepository.countByStatus(QuestionStatus.DRAFT),
                questionRepository.countByStatus(QuestionStatus.PUBLISHED),
                questionRepository.countByStatus(QuestionStatus.DISABLED),
                byType, byCategory);
    }

    private Question requireQuestion(String id) {
        return questionRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("QUESTION_NOT_FOUND", "题目不存在或已删除"));
    }

    private QuestionStatus parseStatus(String value) {
        QuestionStatus status = QuestionStatus.DRAFT;
        if (value != null && !value.isBlank()) {
            try {
                status = QuestionStatus.valueOf(value.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw BusinessException.badRequest("INVALID_STATUS", "非法的题目状态：" + value);
            }
        }
        return status;
    }

    /** 类型/难度为空返回 null：创建时由实体兜底为 CONCEPT/MEDIUM，更新时保持原值不变。 */
    private QuestionType parseType(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return QuestionType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_TYPE", "非法的题目类型：" + value);
        }
    }

    private Difficulty parseDifficulty(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Difficulty.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_DIFFICULTY", "非法的难度：" + value);
        }
    }
}
