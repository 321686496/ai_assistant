package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerResumeProfilePayload;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 题库推荐：按申请职位（career-service position 的 AI 分析 category/techStack 等）+ 简历技能标签
 * 与题目 tags 匹配打分排序；无职位/简历或下游不可用时全局热门兜底（作答次数 desc → 发布时间 desc）。
 * 推荐失败永不阻塞刷题：任何下游异常都降级为热门排序。
 */
@Service
public class RecommendService {

    private static final Logger log = LoggerFactory.getLogger(RecommendService.class);
    static final int DEFAULT_SIZE = 10;
    static final int MAX_SIZE = 20;
    /** category 相等视为强匹配，额外加 2 分（相当于两个 tag 命中）。 */
    private static final long CATEGORY_BONUS = 2;

    private final QuestionRepository questionRepository;
    private final PracticeRecordRepository practiceRecordRepository;
    private final CareerInternalClient careerInternalClient;

    public RecommendService(QuestionRepository questionRepository,
                            PracticeRecordRepository practiceRecordRepository,
                            CareerInternalClient careerInternalClient) {
        this.questionRepository = questionRepository;
        this.practiceRecordRepository = practiceRecordRepository;
        this.careerInternalClient = careerInternalClient;
    }

    record PositionKeywords(String category, Set<String> tags) {

        boolean isEmpty() {
            return (category == null || category.isBlank()) && (tags == null || tags.isEmpty());
        }
    }

    public List<Question> recommend(String userId, String positionId, String resumeId, Integer size) {
        int limit = Math.min(size == null || size <= 0 ? DEFAULT_SIZE : size, MAX_SIZE);
        PositionKeywords keywords = extractKeywords(userId, positionId, resumeId);
        List<Question> candidates = questionRepository.findByStatus(QuestionStatus.PUBLISHED);
        if (keywords.isEmpty()) {
            return popular(candidates, limit);
        }
        // 关键词存在时全候选按得分排序（category 相等 +2 / 每 tag 命中 +1；得分为 0 的题按 id 稳定垫底，
        // 不做热门补齐——避免把无关题混进针对性推荐稀释命中）
        return candidates.stream()
                .sorted(Comparator.comparingLong((Question q) -> score(q, keywords)).reversed()
                        .thenComparing(Question::getId))
                .limit(limit)
                .toList();
    }

    /** 热门排序：先按真实作答次数 desc，再按发布时间 desc（从未作答的新题排在其发布批次前部）。 */
    List<Question> popular(List<Question> candidates, int limit) {
        Map<String, Long> counts = answerCounts();
        return candidates.stream()
                .sorted(Comparator
                        .comparingLong((Question q) -> counts.getOrDefault(q.getId(), 0L)).reversed()
                        .thenComparing(q -> q.getPublishedAt() == null ? Instant.EPOCH : q.getPublishedAt(),
                                Comparator.reverseOrder()))
                .limit(Math.max(limit, 0))
                .toList();
    }

    private Map<String, Long> answerCounts() {
        Map<String, Long> counts = new HashMap<>();
        for (Object[] row : practiceRecordRepository.countAnsweredByQuestionId()) {
            counts.put((String) row[0], ((Number) row[1]).longValue());
        }
        return counts;
    }

    private long score(Question question, PositionKeywords keywords) {
        long s = question.tagList().stream().filter(keywords.tags()::contains).count();
        if (!keywords.category().isBlank() && keywords.category().equals(question.getCategory())) {
            s += CATEGORY_BONUS;
        }
        return s;
    }

    /** 宽容提取：analysis/profile 字段缺失、类型不符、下游异常一律吞掉，返回尽力而为的关键词。 */
    PositionKeywords extractKeywords(String userId, String positionId, String resumeId) {
        Set<String> tags = new LinkedHashSet<>();
        String category = "";
        try {
            if (positionId != null && !positionId.isBlank()) {
                CareerPositionPayload position = careerInternalClient.position(positionId, userId).data();
                if (position != null) {
                    JsonNode analysis = position.analysis();
                    if (analysis != null && analysis.isObject()) {
                        category = firstText(analysis, "category", "jobCategory", "positionCategory");
                        collectArrayTexts(analysis,
                                List.of("techStack", "focusPoints", "keywords", "requirements", "tags"), tags);
                    }
                    if (category.isBlank() && position.title() != null && !position.title().isBlank()) {
                        category = position.title().trim();
                    }
                }
            }
            if (resumeId != null && !resumeId.isBlank()) {
                CareerResumeProfilePayload resume = careerInternalClient.resumeProfile(resumeId, userId).data();
                if (resume != null && resume.profile() != null && resume.profile().isObject()) {
                    collectSkills(resume.profile().path("skills"), tags);
                }
            }
        } catch (Exception e) {
            log.warn("提取职位/简历关键词失败，降级为全局热门 userId={}: {}", userId, e.getMessage());
        }
        return new PositionKeywords(category, tags);
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.path(field);
            if (!value.isMissingNode() && !value.isNull() && value.isTextual() && !value.asText().isBlank()) {
                return value.asText().trim();
            }
        }
        return "";
    }

    private void collectArrayTexts(JsonNode node, List<String> fields, Set<String> target) {
        for (String field : fields) {
            JsonNode array = node.path(field);
            if (array.isArray()) {
                array.forEach(item -> addTagText(item, target));
            }
        }
    }

    /** skills 数组元素兼容字符串与对象（取 name 字段）两种形态。 */
    private void collectSkills(JsonNode skills, Set<String> target) {
        if (skills.isArray()) {
            skills.forEach(item -> addTagText(item, target));
        }
    }

    private void addTagText(JsonNode item, Set<String> target) {
        String text;
        if (item.isTextual()) {
            text = item.asText();
        } else if (item.isObject() && item.has("name") && item.get("name").isTextual()) {
            text = item.get("name").asText();
        } else {
            return;
        }
        if (text != null && !text.isBlank()) {
            target.add(text.trim());
        }
    }
}
