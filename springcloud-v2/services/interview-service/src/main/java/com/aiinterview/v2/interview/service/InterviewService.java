package com.aiinterview.v2.interview.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.interview.client.ReportClient.ReportPayload;
import com.aiinterview.v2.interview.dto.AnswerView;
import com.aiinterview.v2.interview.dto.InterviewDetailView;
import com.aiinterview.v2.interview.dto.InterviewView;
import com.aiinterview.v2.interview.dto.UtteranceView;
import com.aiinterview.v2.interview.entity.Answer;
import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.entity.Utterance;
import com.aiinterview.v2.interview.repository.AnswerRepository;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.repository.UtteranceRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 面试历史、详情、音频、报告相关的领域服务。
 */
@Service
public class InterviewService {

    private static final Logger log = LoggerFactory.getLogger(InterviewService.class);

    private final InterviewRepository interviews;
    private final UtteranceRepository utterances;
    private final AnswerRepository answers;
    private final QuotaGateway quotaGateway;
    private final ReportGateway reportGateway;
    private final ObjectMapper objectMapper;
    private final Path audioDir;

    public InterviewService(InterviewRepository interviews, UtteranceRepository utterances,
                            AnswerRepository answers, QuotaGateway quotaGateway, ReportGateway reportGateway,
                            ObjectMapper objectMapper,
                            @Value("${ai.storage.audio-dir:./data/audio}") String audioDir) {
        this.interviews = interviews;
        this.utterances = utterances;
        this.answers = answers;
        this.quotaGateway = quotaGateway;
        this.reportGateway = reportGateway;
        this.objectMapper = objectMapper;
        this.audioDir = Paths.get(audioDir).toAbsolutePath().normalize();
    }

    public void precheck(String userId) {
        quotaGateway.assertCanStart(userId);
    }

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

    @Transactional(readOnly = true)
    public InterviewDetailView detail(String userId, String interviewId) {
        Interview interview = requireOwned(userId, interviewId);
        List<UtteranceView> utteranceViews = utterances
                .findByInterviewIdOrderByStartMsAsc(interviewId).stream()
                .map(UtteranceView::of).toList();
        List<AnswerView> answerViews = answers.findByInterviewIdOrderByCreatedAtAsc(interviewId).stream()
                .map(this::toAnswerView).toList();
        long count = utteranceViews.size();
        boolean hasReport = reportGateway.exists(List.of(interviewId)).contains(interviewId);
        return new InterviewDetailView(InterviewView.of(interview, count, hasReport), utteranceViews, answerViews,
                sourcesOrNull(interview));
    }

    @Transactional
    public void rename(String userId, String interviewId, String title) {
        Interview interview = requireOwned(userId, interviewId);
        interview.rename(title == null ? "" : title.trim());
    }

    @Transactional
    public void delete(String userId, String interviewId) {
        Interview interview = requireOwned(userId, interviewId);
        utterances.deleteByInterviewId(interviewId);
        answers.deleteByInterviewId(interviewId);
        interviews.delete(interview);
        reportGateway.deleteQuietly(interviewId);
        deleteAudio(interview.getAudioPath());
    }

    @Transactional(readOnly = true)
    public Resource audio(String userId, String interviewId) {
        Interview interview = requireOwned(userId, interviewId);
        if (interview.getAudioPath() == null || interview.getAudioPath().isBlank()) {
            throw BusinessException.notFound("AUDIO_NOT_FOUND", "音频不存在");
        }
        Path path = Paths.get(interview.getAudioPath());
        if (!Files.exists(path)) {
            throw BusinessException.notFound("AUDIO_NOT_FOUND", "音频不存在");
        }
        return new FileSystemResource(path);
    }

    public Map<String, Object> report(String userId, String interviewId) {
        requireOwned(userId, interviewId);
        Optional<ReportPayload> payload = reportGateway.get(interviewId);
        Map<String, Object> body = new LinkedHashMap<>();
        if (payload.isEmpty()) {
            body.put("status", "none");
            return body;
        }
        ReportPayload report = payload.get();
        body.put("status", report.status());
        body.put("total_score", report.totalScore());
        body.put("report", report.report());
        body.put("error", report.error());
        body.put("created_at", report.createdAt());
        return body;
    }

    public Map<String, Object> regenerateReport(String userId, String interviewId) {
        Interview interview = requireOwned(userId, interviewId);
        if (!interview.isFinished()) {
            throw BusinessException.badRequest("INTERVIEW_NOT_FINISHED", "面试尚未结束");
        }
        ReportPayload payload = reportGateway.generate(userId, interviewId, true);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ready");
        body.put("total_score", payload.totalScore());
        body.put("report", payload.report());
        return body;
    }

    @Transactional
    public void markSpeaker(String userId, String interviewId, List<String> utteranceIds, String speaker) {
        requireOwned(userId, interviewId);
        updateSpeaker(interviewId, utteranceIds, speaker);
    }

    /**
     * 实时会话内部使用：已完成归属校验后直接更新发言人。
     */
    @Transactional
    public void updateSpeaker(String interviewId, List<String> utteranceIds, String speaker) {
        if (utteranceIds == null || utteranceIds.isEmpty()) {
            return;
        }
        String normalized = speaker == null || speaker.isBlank() ? "unknown" : speaker;
        utterances.updateSpeaker(interviewId, utteranceIds, normalized);
    }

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

    /** 详情组装用：无来源时返回 null（JSON 中该字段缺省），有则透出结构化数组。 */
    private List<Map<String, Object>> sourcesOrNull(Interview interview) {
        List<Map<String, Object>> parsed = parseSources(interview);
        return parsed.isEmpty() ? null : parsed;
    }

    /**
     * 报告服务等内部调用：不校验归属，只按 id 取详情。
     */
    @Transactional(readOnly = true)
    public InterviewDetailView detailInternal(String interviewId) {
        Interview interview = interviews.findById(interviewId)
                .orElseThrow(() -> BusinessException.notFound("INTERVIEW_NOT_FOUND", "面试不存在"));
        List<UtteranceView> utteranceViews = utterances
                .findByInterviewIdOrderBySeqAsc(interviewId).stream()
                .map(UtteranceView::of).toList();
        List<AnswerView> answerViews = answers.findByInterviewIdOrderByCreatedAtAsc(interviewId).stream()
                .map(this::toAnswerView).toList();
        return new InterviewDetailView(InterviewView.of(interview, utteranceViews.size(), false),
                utteranceViews, answerViews, sourcesOrNull(interview));
    }

    @Transactional(readOnly = true)
    public Interview requireOwned(String userId, String interviewId) {
        return interviews.findByIdAndUserId(interviewId, userId)
                .orElseThrow(() -> BusinessException.notFound("INTERVIEW_NOT_FOUND", "面试不存在"));
    }

    public Path audioDir() {
        return audioDir;
    }

    private AnswerView toAnswerView(Answer answer) {
        return new AnswerView(answer.getId(), readJsonArray(answer.getQuestionRefs()), answer.getQuestionText(),
                answer.getAnswerText(), readJsonArray(answer.getRagRefs()), answer.getLatencyMs(),
                answer.getCreatedAt());
    }

    private JsonNode readJsonArray(String raw) {
        try {
            JsonNode node = objectMapper.readTree(raw == null || raw.isBlank() ? "[]" : raw);
            return node == null || node.isNull() ? objectMapper.createArrayNode() : node;
        } catch (Exception e) {
            ArrayNode empty = objectMapper.createArrayNode();
            return empty;
        }
    }

    private void deleteAudio(String audioPath) {
        if (audioPath == null || audioPath.isBlank()) {
            return;
        }
        try {
            Files.deleteIfExists(Paths.get(audioPath));
        } catch (IOException e) {
            log.warn("删除音频失败 path={}: {}", audioPath, e.getMessage());
        }
    }
}
