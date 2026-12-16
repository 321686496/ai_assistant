package com.aiinterview.v2.interview.ai;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.interview.client.AiClient;
import com.aiinterview.v2.interview.client.AiClient.AnswerCommand;
import com.aiinterview.v2.interview.client.AiClient.AnswerResult;
import com.aiinterview.v2.interview.client.AiClient.JudgeCommand;
import com.aiinterview.v2.interview.client.AiClient.JudgeResult;
import com.aiinterview.v2.interview.client.KnowledgeClient;
import com.aiinterview.v2.interview.client.KnowledgeClient.Hit;
import com.aiinterview.v2.interview.client.KnowledgeClient.SearchView;
import com.aiinterview.v2.interview.entity.Answer;
import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.entity.Utterance;
import com.aiinterview.v2.interview.repository.AnswerRepository;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.service.InterviewService;
import com.aiinterview.v2.interview.ws.InterviewSession;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 实时参考回答：判断最近发言是否为问题，是则调用 AI 生成答案并流式下发。
 * 通过短延迟去抖，避免每句话都触发一次判定。
 */
@Component
public class Coach {

    private static final Logger log = LoggerFactory.getLogger(Coach.class);
    private static final int DELTA_SIZE = 24;
    private static final int RAG_TOP_K = 4;
    private static final int MAX_RAG_CHARS = 2000;

    private final AiClient aiClient;
    private final KnowledgeClient knowledgeClient;
    private final AnswerRepository answers;
    private final ObjectMapper objectMapper;
    private final CareerInternalClient careerClient;
    private final InterviewRepository interviews;
    private final InterviewService interviewService;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "coach-scheduler");
        thread.setDaemon(true);
        return thread;
    });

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

    /**
     * 去抖后触发一次判定；同一会话只保留最后一个待执行任务。
     */
    public void schedule(InterviewSession session) {
        if (session.ended() || session.paused()) {
            return;
        }
        session.coachTask(scheduler.schedule(() -> trigger(session), 700, TimeUnit.MILLISECONDS));
    }

    public void askNow(InterviewSession session) {
        scheduler.execute(() -> trigger(session));
    }

    private void trigger(InterviewSession session) {
        if (session.ended() || session.paused()) {
            return;
        }
        List<Utterance> recent = session.recentUtterances(8);
        List<String> lines = new ArrayList<>();
        List<String> refs = new ArrayList<>();
        for (Utterance utterance : recent) {
            if ("interviewer".equals(utterance.getSpeaker()) || utterance.getText().isBlank()) {
                continue;
            }
            lines.add(utterance.getText());
            refs.add(utterance.getId());
        }
        if (lines.isEmpty()) {
            return;
        }
        String transcript = String.join("\n", lines);
        try {
            ApiResponse<JudgeResult> judged = aiClient.judge(new JudgeCommand(transcript));
            JudgeResult result = judged == null || !judged.success() ? null : judged.data();
            if (result == null || !result.question() || result.questionText() == null
                    || result.questionText().isBlank()) {
                return;
            }
            answer(session, result.questionText(), refs);
        } catch (Exception e) {
            log.warn("问题判定失败 session={}: {}", session.interviewId(), e.getMessage());
            session.send("judge_failed", Map.of("message", "AI 判定暂不可用"));
        }
    }

    private void answer(InterviewSession session, String question, List<String> refs) {
        String answerId = UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> start = new LinkedHashMap<>();
        start.put("answer_id", answerId);
        start.put("question_text", question);
        start.put("question_refs", refs);
        session.send("answer_start", start);

        try {
            RagContext rag = retrieveRag(session.userId(), question);
            String context = CareerContext.combine(careerContext(session), rag.context());
            ApiResponse<AnswerResult> response = aiClient.answer(new AnswerCommand(question, context, 800));
            AnswerResult result = response == null || !response.success() ? null : response.data();
            if (result == null || result.answer() == null) {
                session.send("error", Map.of("code", "ANSWER_FAILED", "message", "AI 回答失败"));
                return;
            }
            String text = result.answer();
            for (int index = 0; index < text.length(); index += DELTA_SIZE) {
                String delta = text.substring(index, Math.min(text.length(), index + DELTA_SIZE));
                Map<String, Object> event = new LinkedHashMap<>();
                event.put("answer_id", answerId);
                event.put("delta", delta);
                session.send("answer_delta", event);
                Thread.sleep(25);
            }
            String ragRefs = objectMapper.writeValueAsString(rag.refs());
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("answer_id", answerId);
            done.put("answer_text", text);
            done.put("rag_refs", objectMapper.readTree(ragRefs));
            session.send("answer_done", done);

            answers.save(new Answer(answerId, session.interviewId(),
                    objectMapper.writeValueAsString(refs), question, text, ragRefs, 0, Instant.now()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("生成参考回答失败 session={}: {}", session.interviewId(), e.getMessage());
            session.send("error", Map.of("code", "ANSWER_FAILED", "message", "AI 回答暂不可用"));
        }
    }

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

    /**
     * 双知识库检索（用户文档 + LLM Wiki）：best-effort，失败置空不阻塞回答。
     */
    private RagContext retrieveRag(String userId, String question) {
        try {
            ApiResponse<SearchView> response = knowledgeClient.search(
                    new KnowledgeClient.SearchCommand(userId, question, RAG_TOP_K));
            SearchView view = response == null || !response.success() ? null : response.data();
            if (view == null || view.hits() == null || view.hits().isEmpty()) {
                return RagContext.EMPTY;
            }
            StringBuilder context = new StringBuilder();
            List<Object> refs = new ArrayList<>();
            for (Hit hit : view.hits()) {
                if (context.length() >= MAX_RAG_CHARS) {
                    break;
                }
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("source", hit.source() == null ? "doc" : hit.source());
                ref.put("name", hit.documentName());
                ref.put("heading", hit.heading());
                ref.put("score", hit.score());
                refs.add(ref);
                if (context.length() > 0) {
                    context.append("\n\n");
                }
                context.append("【").append(hit.source() == null ? "doc" : hit.source())
                        .append("·").append(hit.documentName()).append("】");
                if (hit.heading() != null && !hit.heading().isBlank()) {
                    context.append(hit.heading()).append("\n");
                }
                context.append(hit.content());
            }
            return new RagContext(context.toString(), refs);
        } catch (Exception e) {
            log.debug("知识库检索不可用，跳过 RAG: {}", e.getMessage());
            return RagContext.EMPTY;
        }
    }

    private record RagContext(String context, List<Object> refs) {
        static final RagContext EMPTY = new RagContext("", List.of());
    }
}
