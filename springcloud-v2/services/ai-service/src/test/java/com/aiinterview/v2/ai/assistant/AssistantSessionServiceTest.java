package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantMessage;
import com.aiinterview.v2.ai.assistant.entity.AssistantSession;
import com.aiinterview.v2.ai.assistant.repository.AssistantMessageRepository;
import com.aiinterview.v2.ai.assistant.repository.AssistantSessionRepository;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 会话编排：创建/归属校验/requestId 幂等/协议降级持久化/AI 失败兜底落库。 */
class AssistantSessionServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AssistantSessionRepository sessionRepository;
    private AssistantMessageRepository messageRepository;
    private AssistantAgent agent;
    private AssistantSessionService service;
    private AssistantSession session;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(AssistantSessionRepository.class);
        messageRepository = mock(AssistantMessageRepository.class);
        agent = mock(AssistantAgent.class);
        service = new AssistantSessionService(sessionRepository, messageRepository, agent, MAPPER);
        session = AssistantSession.create("s-1", "u-1");
        when(sessionRepository.findByIdForUpdate("s-1")).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(messageRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc("s-1")).thenReturn(List.of());
    }

    @Test
    void 创建会话归属当前用户() {
        when(sessionRepository.findById("s-9")).thenReturn(Optional.empty());
        AssistantSessionService.SessionView view = service.create("u-1", null);
        assertThat(view.title()).isEqualTo("新的对话");
        assertThatThrownBy(() -> service.messages("u-1", "s-9"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SESSION_NOT_FOUND"));
    }

    @Test
    void 发消息落库用户与助手消息并回填协议降级() throws Exception {
        when(agent.reply(eq("u-1"), eq("s-1"), anyList(), eq("NATIVE")))
                .thenReturn(new AssistantAgent.Reply("已为你查询申请进度",
                        MAPPER.readTree("{\"rounds\":1,\"calls\":[]}"), "PROMPT"));

        AssistantSessionService.SendMessageView view = service.send("u-1", "s-1", "req-1", "我的申请进展如何");

        assertThat(view.userMessage().role()).isEqualTo("user");
        assertThat(view.assistantMessage().toolCalls().path("rounds").asInt()).isEqualTo(1);
        assertThat(session.getToolProtocol()).isEqualTo("PROMPT");
        ArgumentCaptor<AssistantMessage> captor = ArgumentCaptor.forClass(AssistantMessage.class);
        verify(messageRepository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertThat(captor.getAllValues().get(0).getRequestId()).isEqualTo("req-1");
        assertThat(captor.getAllValues().get(1).getReplyToId())
                .isEqualTo(captor.getAllValues().get(0).getId());
    }

    @Test
    void 同requestId重放返回既有消息不调模型() {
        AssistantMessage existingUser = AssistantMessage.user("m-1", "s-1", "req-1", "第一条");
        AssistantMessage existingAssistant = AssistantMessage.assistant("m-2", "s-1", "m-1", "首次回答",
                "{\"rounds\":0,\"calls\":[]}");
        when(messageRepository.findBySessionIdAndRequestId("s-1", "req-1"))
                .thenReturn(Optional.of(existingUser));
        when(messageRepository.findByReplyToId("m-1")).thenReturn(Optional.of(existingAssistant));

        AssistantSessionService.SendMessageView view = service.send("u-1", "s-1", "req-1", "第一条");

        assertThat(view.userMessage().id()).isEqualTo("m-1");
        assertThat(view.assistantMessage().content()).isEqualTo("首次回答");
        verify(agent, org.mockito.Mockito.never()).reply(anyString(), anyString(), anyList(), anyString());
    }

    @Test
    void 模型不可用时兜底助手消息落库() {
        when(agent.reply(eq("u-1"), eq("s-1"), anyList(), eq("NATIVE")))
                .thenThrow(new AiGateway.AiUnavailableException("connection refused"));

        AssistantSessionService.SendMessageView view = service.send("u-1", "s-1", "req-2", "你好");

        assertThat(view.assistantMessage().content())
                .isEqualTo(AssistantSessionService.AI_DOWN_REPLY);
        assertThat(view.assistantMessage().toolCalls().path("rounds").asInt()).isZero();
    }

    /**
     * 历史顺序按「时间正序、本轮消息在末位」断言（对齐 prepare 包 buildHistory 与 AssistantAgent
     * 的三个消费点：addAll 给模型、renderPlain 顺序平铺、lastUserText 取末位 UserMessage）。
     */
    @Test
    void 历史预算内构建对话上下文含本轮消息() throws Exception {
        AssistantMessage priorUser = AssistantMessage.user("m-1", "s-1", "req-0", "上一问");
        AssistantMessage priorAssistant = AssistantMessage.assistant("m-2", "s-1", "m-1", "上一答",
                "{\"rounds\":0,\"calls\":[]}");
        when(messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc("s-1"))
                .thenReturn(List.of(priorUser, priorAssistant));
        when(sessionRepository.findByIdForUpdate("s-1")).thenReturn(Optional.of(session));
        ArgumentCaptor<List<dev.langchain4j.data.message.ChatMessage>> historyCaptor =
                ArgumentCaptor.forClass(List.class);
        when(agent.reply(eq("u-1"), eq("s-1"), historyCaptor.capture(), eq("NATIVE")))
                .thenReturn(new AssistantAgent.Reply("好的", MAPPER.readTree("{\"rounds\":0,\"calls\":[]}"),
                        "NATIVE"));

        service.send("u-1", "s-1", "req-3", "本轮问题");

        List<dev.langchain4j.data.message.ChatMessage> history = historyCaptor.getValue();
        assertThat(history).hasSize(3);
        assertThat(history.get(0)).isInstanceOf(UserMessage.class);
        assertThat(((UserMessage) history.get(0)).singleText()).isEqualTo("上一问");
        assertThat(history.get(1)).isInstanceOf(AiMessage.class);
        assertThat(((AiMessage) history.get(1)).text()).isEqualTo("上一答");
        assertThat(history.get(2)).isInstanceOf(UserMessage.class);
        assertThat(((UserMessage) history.get(2)).singleText()).isEqualTo("本轮问题");
    }
}
