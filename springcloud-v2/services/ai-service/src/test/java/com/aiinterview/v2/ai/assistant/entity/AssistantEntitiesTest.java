package com.aiinterview.v2.ai.assistant.entity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** assistant 领域对象默认值与状态机（会话协议降级、消息角色、确认动作状态）。 */
class AssistantEntitiesTest {

    @Test
    void 会话默认标题与协议() {
        AssistantSession session = AssistantSession.create("s-1", "u-1");
        assertThat(session.getUserId()).isEqualTo("u-1");
        assertThat(session.getTitle()).isEqualTo("新的对话");
        assertThat(session.getToolProtocol()).isEqualTo("NATIVE");
        assertThat(session.getCreatedAt()).isNotNull();
        assertThat(session.getUpdatedAt()).isNotNull();
    }

    @Test
    void 首条消息自动命名且后续不覆盖() {
        AssistantSession session = AssistantSession.create("s-1", "u-1");
        session.autoTitle("帮我准备字节的后端一面");
        assertThat(session.getTitle()).isEqualTo("帮我准备字节的后端一面");
        session.autoTitle("再来一次");
        assertThat(session.getTitle()).isEqualTo("帮我准备字节的后端一面");
    }

    @Test
    void 协议仅接受NATIVE与PROMPT() {
        AssistantSession session = AssistantSession.create("s-1", "u-1");
        session.applyToolProtocol("PROMPT");
        assertThat(session.getToolProtocol()).isEqualTo("PROMPT");
        session.applyToolProtocol("NATIVE");
        assertThat(session.getToolProtocol()).isEqualTo("NATIVE");
        session.applyToolProtocol(null);
        assertThat(session.getToolProtocol()).isEqualTo("NATIVE");
    }

    @Test
    void 消息角色与关联字段() {
        AssistantMessage user = AssistantMessage.user("m-1", "s-1", "req-1", "你好");
        assertThat(user.getRole()).isEqualTo("user");
        assertThat(user.getRequestId()).isEqualTo("req-1");
        assertThat(user.getReplyToId()).isNull();
        assertThat(user.getToolCallsJson()).isEqualTo("{}");
        assertThat(user.isAssistant()).isFalse();

        AssistantMessage assistant = AssistantMessage.assistant("m-2", "s-1", "m-1", "已为你查询",
                "{\"rounds\":1,\"calls\":[]}");
        assertThat(assistant.getRole()).isEqualTo("assistant");
        assertThat(assistant.getReplyToId()).isEqualTo("m-1");
        assertThat(assistant.getRequestId()).isNull();
        assertThat(assistant.isAssistant()).isTrue();
        assertThat(assistant.getStatus()).isEqualTo(AssistantMessage.STATUS_COMPLETE);
    }

    @Test
    void 流式占位回复可增量更新与封口() {
        AssistantMessage streaming = AssistantMessage.assistantStreaming("m-3", "s-1", "m-1");
        assertThat(streaming.isStreaming()).isTrue();
        assertThat(streaming.getContent()).isEmpty();
        streaming.updateStreaming("前半段", "{\"rounds\":1,\"thinking\":\"\",\"calls\":[]}");
        assertThat(streaming.isStreaming()).isTrue();
        assertThat(streaming.getContent()).isEqualTo("前半段");
        streaming.complete("完整回答", "{\"rounds\":0,\"thinking\":\"\",\"calls\":[]}");
        assertThat(streaming.isStreaming()).isFalse();
        assertThat(streaming.getContent()).isEqualTo("完整回答");
    }

    @Test
    void 确认动作状态机() {
        AssistantPendingAction action = AssistantPendingAction.create("pa-1", "s-1", "u-1",
                "create_mock_interview", "{\"applicationId\":\"app-1\"}", "{\"type\":\"create_mock_interview\"}");
        assertThat(action.getStatus()).isEqualTo("PENDING");
        assertThat(action.isPending()).isTrue();
        action.markExecuted("{\"ok\":true}");
        assertThat(action.getStatus()).isEqualTo("EXECUTED");
        assertThat(action.isPending()).isFalse();
        assertThat(action.getExecutedAt()).isNotNull();
        assertThat(action.getResultJson()).isEqualTo("{\"ok\":true}");

        AssistantPendingAction failed = AssistantPendingAction.create("pa-2", "s-1", "u-1",
                "create_mock_interview", "{}", "{}");
        failed.markFailed("{\"ok\":false}");
        assertThat(failed.getStatus()).isEqualTo("FAILED");
    }
}
