package com.aiinterview.v2.interview.ws;

import com.aiinterview.v2.interview.ai.Coach;
import com.aiinterview.v2.interview.client.AiClient;
import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.repository.UtteranceRepository;
import com.aiinterview.v2.interview.service.InterviewService;
import com.aiinterview.v2.interview.service.QuotaGateway;
import com.aiinterview.v2.interview.service.ReportGateway;
import com.aiinterview.v2.interview.service.ScenarioService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ws start 指令的向后兼容与复用回归：
 * 不传 interview_id 时行为与旧版一致（新建行并 save）；传 interview_id 时复用既有 LIVE 行（不新建、沿用 id）。
 */
class InterviewStartCommandReuseTest {

    @TempDir
    Path tempDir;

    private final InterviewRepository interviews = mock(InterviewRepository.class);
    private final InterviewService interviewService = mock(InterviewService.class);
    private final ScenarioService scenarioService = mock(ScenarioService.class);
    private final QuotaGateway quotaGateway = mock(QuotaGateway.class);
    private final SessionManager sessions = new SessionManager();
    private final WebSocketSession socket = mock(WebSocketSession.class);
    private final ObjectMapper mapper = new ObjectMapper();

    /** 组装被测 handler：关闭 ASR，音频写到临时目录，其余依赖用 mock。 */
    private InterviewWebSocketHandler handler() {
        when(socket.isOpen()).thenReturn(true);
        when(socket.getAttributes()).thenReturn(new HashMap<>());
        when(interviewService.audioDir()).thenReturn(tempDir);
        return new InterviewWebSocketHandler(mapper, mock(com.aiinterview.v2.common.security.JwtService.class),
                interviews, mock(UtteranceRepository.class), scenarioService, quotaGateway,
                mock(ReportGateway.class), mock(AiClient.class), mock(Coach.class), sessions,
                interviewService, Duration.ofMinutes(2), 6, false);
    }

    private void send(InterviewWebSocketHandler handler, String commandJson) throws Exception {
        socket.getAttributes().put("userId", "u-1");
        handler.handleTextMessage(socket, new TextMessage(commandJson));
    }

    private List<String> sentEvents() throws Exception {
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(socket, atLeast(0)).sendMessage(captor.capture());
        List<String> payloads = new ArrayList<>();
        for (TextMessage message : captor.getAllValues()) {
            payloads.add(message.getPayload());
        }
        return payloads;
    }

    @Test
    void 不传interviewId时新建面试行保持旧版行为() throws Exception {
        InterviewWebSocketHandler handler = handler();

        send(handler, "{\"type\":\"start\",\"title\":\"我的面试\"}");

        ArgumentCaptor<Interview> saved = ArgumentCaptor.forClass(Interview.class);
        verify(interviews).save(saved.capture());
        Interview row = saved.getValue();
        assertThat(row.getUserId()).isEqualTo("u-1");
        assertThat(row.getTitle()).isEqualTo("我的面试");
        assertThat(row.getStatus()).isEqualTo("LIVE");
        assertThat(row.getId()).hasSize(32);
        verify(interviewService).resolveStartReuse("u-1", null);
        List<String> events = sentEvents();
        assertThat(events).anyMatch(item -> item.contains("\"session_started\"")
                && item.contains(row.getId()) && item.contains("\"attached\":false"));
        assertThat(sessions.get(row.getId())).isNotNull();
    }

    @Test
    void 传interviewId复用既有LIVE面试不新建行() throws Exception {
        Interview existing = Interview.start("i-9", "u-1", "字节跳动 模拟面试", "", "app-1", "round-1");
        when(interviewService.resolveStartReuse("u-1", "i-9")).thenReturn(existing);
        InterviewWebSocketHandler handler = handler();

        send(handler, "{\"type\":\"start\",\"interview_id\":\"i-9\"}");

        // 无题目推送、来源 metadata 无变化 → 复用路径不额外写库
        verify(interviews, never()).save(any(Interview.class));
        List<String> events = sentEvents();
        assertThat(events).anyMatch(item -> item.contains("\"session_started\"") && item.contains("i-9"));
        assertThat(sessions.get("i-9")).isNotNull();
        assertThat(sessions.get("i-9").applicationId()).isEqualTo("app-1");
    }

    @Test
    void 面试Id不可复用时下发错误不建会话() throws Exception {
        when(interviewService.resolveStartReuse("u-1", "gone"))
                .thenThrow(com.aiinterview.v2.common.error.BusinessException
                        .notFound("INTERVIEW_NOT_REUSABLE", "指定面试不存在、已结束或不属于当前用户"));
        InterviewWebSocketHandler handler = handler();

        send(handler, "{\"type\":\"start\",\"interview_id\":\"gone\"}");

        verify(interviews, never()).save(any(Interview.class));
        List<String> events = sentEvents();
        assertThat(events).anyMatch(item -> item.contains("\"code\":\"interview_not_reusable\""));
    }
}
