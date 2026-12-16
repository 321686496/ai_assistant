package com.aiinterview.v2.interview.ws;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.JwtClaims;
import com.aiinterview.v2.common.security.JwtService;
import com.aiinterview.v2.interview.ai.Coach;
import com.aiinterview.v2.interview.client.AiClient;
import com.aiinterview.v2.interview.client.AiClient.AsrResult;
import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.entity.Utterance;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.repository.UtteranceRepository;
import com.aiinterview.v2.interview.service.InterviewService;
import com.aiinterview.v2.interview.service.QuotaGateway;
import com.aiinterview.v2.interview.service.ReportGateway;
import com.aiinterview.v2.interview.service.ScenarioService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 面试实时协议：上行 JSON 控制 + 二进制 PCM，下行事件与原版保持一致。
 */
@Component
public class InterviewWebSocketHandler extends AbstractWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(InterviewWebSocketHandler.class);
    private static final DateTimeFormatter TITLE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String ATTR_USER = "userId";
    private static final String ATTR_INTERVIEW = "interviewId";

    private final ObjectMapper objectMapper;
    private final JwtService jwtService;
    private final InterviewRepository interviews;
    private final UtteranceRepository utterances;
    private final ScenarioService scenarioService;
    private final QuotaGateway quotaGateway;
    private final ReportGateway reportGateway;
    private final AiClient aiClient;
    private final Coach coach;
    private final SessionManager sessions;
    private final InterviewService interviewService;
    private final java.nio.file.Path audioDir;
    private final Duration keepalive;
    private final int asrChunkBytes;
    private final boolean asrEnabled;

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "interview-scheduler");
        thread.setDaemon(true);
        return thread;
    });

    public InterviewWebSocketHandler(ObjectMapper objectMapper, JwtService jwtService,
                                     InterviewRepository interviews, UtteranceRepository utterances,
                                     ScenarioService scenarioService, QuotaGateway quotaGateway,
                                     ReportGateway reportGateway, AiClient aiClient, Coach coach,
                                     SessionManager sessions, InterviewService interviewService,
                                     @Value("${ai.interview.keepalive:2m}") Duration keepalive,
                                     @Value("${ai.interview.asr-chunk-seconds:6}") int asrChunkSeconds,
                                     @Value("${ai.interview.asr-enabled:true}") boolean asrEnabled) {
        this.objectMapper = objectMapper;
        this.jwtService = jwtService;
        this.interviews = interviews;
        this.utterances = utterances;
        this.scenarioService = scenarioService;
        this.quotaGateway = quotaGateway;
        this.reportGateway = reportGateway;
        this.aiClient = aiClient;
        this.coach = coach;
        this.sessions = sessions;
        this.interviewService = interviewService;
        this.audioDir = interviewService.audioDir();
        this.keepalive = keepalive;
        this.asrChunkBytes = Math.max(1, asrChunkSeconds) * WavWriter.SAMPLE_RATE * 2;
        this.asrEnabled = asrEnabled;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession socket) throws Exception {
        String token = UriComponentsBuilder.fromUri(socket.getUri()).build().getQueryParams().getFirst("token");
        try {
            JwtClaims claims = jwtService.verify(token);
            socket.getAttributes().put(ATTR_USER, claims.userId());
        } catch (Exception e) {
            sendError(socket, "unauthorized", "登录状态无效或已过期");
            socket.close(CloseStatus.NOT_ACCEPTABLE.withReason("unauthorized"));
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage message) {
        String userId = userId(socket);
        if (userId == null) {
            sendError(socket, "unauthorized", "登录状态无效或已过期");
            return;
        }
        InterviewCommand command;
        try {
            command = objectMapper.readValue(message.getPayload(), InterviewCommand.class);
        } catch (Exception e) {
            sendError(socket, "bad_command", "无法解析控制消息");
            return;
        }
        switch (command.typeOrUnknown()) {
            case "start" -> start(socket, userId, command);
            case "attach" -> attach(socket, userId, command);
            case "ping" -> sendRaw(socket, Map.of("type", "pong"));
            case "pause" -> withSession(socket, session -> {
                session.pause();
                session.send("paused", Map.of());
            });
            case "resume" -> withSession(socket, session -> {
                session.resume();
                session.send("resumed", Map.of());
            });
            case "stop" -> withSession(socket, session -> finalizeSession(session, "FINISHED", "stopped", true));
            case "ask_now" -> withSession(socket, coach::askNow);
            case "scenario_next" -> withSession(socket, this::pushNextQuestion);
            case "mark_speaker" -> withSession(socket, session ->
                    markSpeaker(session, command.utteranceIds(), command.speaker()));
            default -> sendError(socket, "unknown_command", "不支持的控制指令：" + command.typeOrUnknown());
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession socket, BinaryMessage message) {
        InterviewSession session = currentSession(socket);
        if (session == null || session.ended() || session.paused()) {
            return;
        }
        byte[] pcm = new byte[message.getPayloadLength()];
        message.getPayload().get(pcm);
        try {
            session.wav().write(pcm);
        } catch (Exception e) {
            log.warn("写入音频失败 session={}: {}", session.interviewId(), e.getMessage());
            return;
        }
        if (!asrEnabled) {
            return;
        }
        InterviewSession.AsrChunk chunk;
        while ((chunk = session.takeAsrChunk(asrChunkBytes)) != null) {
            transcribeAsync(session, chunk);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
        InterviewSession session = currentSession(socket);
        if (session == null || session.ended()) {
            return;
        }
        session.bind(null);
        session.keepalive(scheduler.schedule(
                () -> finalizeSession(session, "FINISHED", "keepalive", false),
                keepalive.toMillis(), TimeUnit.MILLISECONDS));
    }

    // ---------- 指令处理 ----------

    private void start(WebSocketSession socket, String userId, InterviewCommand command) {
        // 智能体已创建的 LIVE 面试可凭 interview_id 复用接入；不传时走新建路径（行为与旧版一致）
        Interview reuse;
        try {
            reuse = interviewService.resolveStartReuse(userId, command.interviewId());
        } catch (BusinessException e) {
            sendError(socket, e.getCode().toLowerCase(), e.getMessage());
            return;
        }
        String requestedScenario = command.scenarioId() == null ? "" : command.scenarioId().trim();
        // 复用既有面试且未显式指定场景时，沿用该行原场景出题
        String scenarioId = reuse != null && requestedScenario.isEmpty() ? reuse.getScenarioId() : requestedScenario;
        List<Map<String, Object>> questions;
        try {
            questions = scenarioId.isEmpty() ? List.of() : scenarioService.activeQuestions(scenarioId);
            quotaGateway.assertCanStart(userId);
        } catch (BusinessException e) {
            sendError(socket, e.getCode().toLowerCase(), e.getMessage());
            return;
        }
        String interviewId = reuse != null ? reuse.getId() : UUID.randomUUID().toString().replace("-", "");
        String title = reuse != null ? reuse.getTitle()
                : command.title() == null || command.title().isBlank()
                    ? "面试 " + LocalDateTime.now().format(TITLE_FORMAT) : command.title().trim();
        Interview interview = reuse != null ? reuse
                : Interview.start(interviewId, userId, title, scenarioId,
                        command.applicationId(), command.roundId());
        String sourcesBefore = interview.getMetadata();
        if (!questions.isEmpty()) {
            interviewService.recordQuestionSources(interview,
                    scenarioService.activeScenarioTitle(scenarioId), questions.size());
        }
        try {
            WavWriter wav = new WavWriter(audioDir.resolve(interviewId + ".wav"));
            // 新建分支保持旧版无条件 save；复用分支只在来源 metadata 真实变化时落库，
            // 否则复用行上 recordQuestionSources 的内存改动会丢失（无变化时不多写一次数据库）。
            if (reuse == null || !java.util.Objects.equals(sourcesBefore, interview.getMetadata())) {
                interviews.save(interview);
            }
            InterviewSession session = new InterviewSession(interviewId, userId, wav);
            session.applicationId(interview.getApplicationId());
            session.questions(questions);
            session.bind(socket);
            socket.getAttributes().put(ATTR_INTERVIEW, interviewId);
            sessions.put(session, (old, reason) -> finalizeSession(old, "FAILED", reason, false));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("interview_id", interviewId);
            payload.put("asr_ready", asrEnabled);
            payload.put("attached", false);
            session.send("session_started", payload);
            if (!questions.isEmpty()) {
                pushNextQuestion(session);
            }
        } catch (Exception e) {
            log.error("创建面试会话失败", e);
            sendError(socket, "session_create_failed", "创建面试会话失败");
        }
    }

    private void attach(WebSocketSession socket, String userId, InterviewCommand command) {
        if (command.interviewId() == null) {
            sendError(socket, "interview_required", "缺少 interview_id");
            return;
        }
        InterviewSession session = sessions.get(command.interviewId());
        if (session == null) {
            sendError(socket, "session_not_found", "会话已结束或不存在");
            return;
        }
        if (!session.userId().equals(userId)) {
            sendError(socket, "forbidden", "无权接入该会话");
            return;
        }
        session.cancelKeepalive();
        session.bind(socket);
        socket.getAttributes().put(ATTR_INTERVIEW, session.interviewId());
        Map<String, Object> started = new LinkedHashMap<>();
        started.put("interview_id", session.interviewId());
        started.put("asr_ready", asrEnabled);
        started.put("attached", true);
        session.send("session_started", started);

        int lastSeq = command.lastUtteranceSeq() == null ? 0 : command.lastUtteranceSeq();
        for (Utterance missed : utterances
                .findByInterviewIdAndSeqGreaterThanOrderBySeqAsc(session.interviewId(), lastSeq)) {
            session.send("utterance", utteranceEvent(missed));
        }
        List<Map<String, Object>> questions = session.questions();
        if (!questions.isEmpty()) {
            int index = session.scenarioIndex();
            if (index < questions.size()) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("index", index + 1);
                payload.put("total", questions.size());
                payload.put("text", String.valueOf(questions.get(index).getOrDefault("q", "")));
                session.send("scenario_question", payload);
            }
        }
    }

    private void markSpeaker(InterviewSession session, List<String> ids, String speaker) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String normalized = speaker == null || speaker.isBlank() ? "unknown" : speaker;
        interviewService.updateSpeaker(session.interviewId(), ids, normalized);
        List<Utterance> recent = session.recentUtterances(Integer.MAX_VALUE);
        for (Utterance utterance : recent) {
            if (ids.contains(utterance.getId())) {
                utterance.changeSpeaker(normalized);
            }
        }
    }

    private void pushNextQuestion(InterviewSession session) {
        if (session.ended()) {
            return;
        }
        List<Map<String, Object>> questions = session.questions();
        int index = session.scenarioIndex();
        if (questions.isEmpty()) {
            return;
        }
        if (index >= questions.size()) {
            session.send("scenario_done", Map.of("total", questions.size()));
            return;
        }
        String text = String.valueOf(questions.get(index).getOrDefault("q", "")).trim();
        int nowMs = (int) session.elapsedMs();
        Utterance utterance = appendUtterance(session, text, "interviewer", nowMs, nowMs);
        session.scenarioIndex(index + 1);
        Map<String, Object> question = new LinkedHashMap<>();
        question.put("index", index + 1);
        question.put("total", questions.size());
        question.put("text", text);
        question.put("utterance_id", utterance.getId());
        session.send("scenario_question", question);
    }

    // ---------- 音频与转写 ----------

    private void transcribeAsync(InterviewSession session, InterviewSession.AsrChunk chunk) {
        if (chunk.pcm().length < WavWriter.SAMPLE_RATE) {
            return;
        }
        Thread.ofVirtual().name("asr-" + session.interviewId()).start(() -> {
            String text = transcribe(chunk.pcm());
            if (text == null || text.isBlank() || session.ended()) {
                return;
            }
            String speaker = session.questions().isEmpty() ? "me" : "unknown";
            Utterance utterance = appendUtterance(session, text, speaker, chunk.startMs(), chunk.endMs());
            if (utterance != null && session.questions().isEmpty()) {
                coach.schedule(session);
            }
        });
    }

    private String transcribe(byte[] pcm) {
        try {
            ApiResponse<AsrResult> response = aiClient.transcribe(WavWriter.wrap(pcm), WavWriter.SAMPLE_RATE);
            if (response != null && response.success() && response.data() != null) {
                return response.data().text();
            }
        } catch (Exception e) {
            log.debug("转写失败: {}", e.getMessage());
        }
        return null;
    }

    private Utterance appendUtterance(InterviewSession session, String text, String speaker, int startMs, int endMs) {
        if (session.ended() || text == null || text.isBlank()) {
            return null;
        }
        synchronized (session) {
            Utterance utterance = new Utterance(UUID.randomUUID().toString().replace("-", ""),
                    session.interviewId(), session.nextSeq(), speaker, text, startMs, endMs);
            try {
                utterances.save(utterance);
            } catch (Exception e) {
                log.warn("保存转写失败 session={}: {}", session.interviewId(), e.getMessage());
            }
            session.addRecent(utterance);
            session.send("utterance", utteranceEvent(utterance));
            return utterance;
        }
    }

    private Map<String, Object> utteranceEvent(Utterance utterance) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("utterance_id", utterance.getId());
        payload.put("seq", utterance.getSeq());
        payload.put("text", utterance.getText());
        payload.put("start_ms", utterance.getStartMs());
        payload.put("end_ms", utterance.getEndMs());
        payload.put("speaker", utterance.getSpeaker());
        payload.put("final", true);
        return payload;
    }

    // ---------- 收尾 ----------

    private void finalizeSession(InterviewSession session, String status, String reason, boolean notify) {
        if (!session.markEnded()) {
            return;
        }
        session.cancelKeepalive();
        session.cancelCoach();
        if (asrEnabled && "FINISHED".equals(status)) {
            InterviewSession.AsrChunk tail = session.drainAsr();
            if (tail != null) {
                String text = transcribe(tail.pcm());
                if (text != null && !text.isBlank()) {
                    appendUtterance(session, text, session.questions().isEmpty() ? "me" : "unknown",
                            tail.startMs(), tail.endMs());
                }
            }
        }
        long audioBytes = session.wav().finish();
        double durationSec = 0;
        try {
            Interview interview = interviews.findById(session.interviewId()).orElse(null);
            if (interview != null && !interview.isFinished() && !"FAILED".equals(interview.getStatus())) {
                Instant endedAt = Instant.now();
                durationSec = Math.max(0, Duration.between(interview.getStartedAt(), endedAt).toMillis() / 1000d);
                interview.finish(status, endedAt, durationSec, audioBytes);
                interview.setAudioPath(session.wav().path().toString());
                interviews.save(interview);
                if ("FINISHED".equals(status)) {
                    settleQuota(interview);
                    String userId = interview.getUserId();
                    Thread.ofVirtual().start(() -> reportGateway.generateQuietly(userId, interview.getId()));
                }
            }
        } catch (Exception e) {
            log.error("面试收尾失败 session={}", session.interviewId(), e);
        } finally {
            sessions.remove(session.interviewId());
        }
        if (notify) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("interview_id", session.interviewId());
            payload.put("duration_sec", Math.round(durationSec * 10) / 10d);
            session.send("stopped", payload);
        }
        log.info("面试结束 session={} status={} reason={} durationSec={} audioBytes={}",
                session.interviewId(), status, reason, durationSec, audioBytes);
    }

    private void settleQuota(Interview interview) {
        try {
            quotaGateway.debit(interview.getUserId(), "interview:" + interview.getId(),
                    interview.getMinutesBilled(), 0, "面试时长结算");
        } catch (BusinessException e) {
            log.warn("面试结算扣减失败 session={} code={}: {}", interview.getId(), e.getCode(), e.getMessage());
        }
    }

    // ---------- 工具 ----------

    private String userId(WebSocketSession socket) {
        Object value = socket.getAttributes().get(ATTR_USER);
        return value instanceof String userId ? userId : null;
    }

    private InterviewSession currentSession(WebSocketSession socket) {
        Object value = socket.getAttributes().get(ATTR_INTERVIEW);
        return value instanceof String interviewId ? sessions.get(interviewId) : null;
    }

    private void withSession(WebSocketSession socket, java.util.function.Consumer<InterviewSession> action) {
        InterviewSession session = currentSession(socket);
        if (session == null) {
            sendError(socket, "session_not_found", "会话不存在或已结束");
            return;
        }
        action.accept(session);
    }

    private void sendError(WebSocketSession socket, String code, String message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "error");
        payload.put("code", code);
        payload.put("message", message);
        sendRaw(socket, payload);
    }

    private void sendRaw(WebSocketSession socket, Map<String, Object> payload) {
        if (socket == null || !socket.isOpen()) {
            return;
        }
        try {
            socket.sendMessage(new TextMessage(objectMapper.writeValueAsString(payload)));
        } catch (Exception ignored) {
            // 连接已断开
        }
    }
}
