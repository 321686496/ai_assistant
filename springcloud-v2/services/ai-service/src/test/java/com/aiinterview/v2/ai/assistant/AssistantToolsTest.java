package com.aiinterview.v2.ai.assistant;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 工具注册表契约：8 个工具定义、高危拦截、参数校验与异常转文本（会话不中断）。 */
class AssistantToolsTest {

    private final AssistantTools tools = AssistantToolsTestSupport.tools();

    @Test
    void 工具清单含8个且高危仅create_mock_interview() {
        assertThat(tools.specifications()).extracting("name").containsExactlyInAnyOrder(
                "search_knowledge", "get_position", "get_resume_profile", "get_application_status",
                "generate_question_set", "recommend_questions", "create_mock_interview", "generate_briefing");
        assertThat(tools.isHighRisk("create_mock_interview")).isTrue();
        assertThat(tools.isHighRisk("search_knowledge")).isFalse();
    }

    @Test
    void 未知工具返回失败不抛异常() {
        var outcome = tools.execute("u-1", "s-1", "delete_everything",
                AssistantToolsTestSupport.objectNode());
        assertThat(outcome.ok()).isFalse();
        assertThat(outcome.modelResult()).contains("未知工具");
    }

    @Test
    void get_application_status无id时查全部摘要() {
        AssistantToolsTestSupport.CareerStub career = AssistantToolsTestSupport.career();
        when(career.client().applicationSummaries("u-1")).thenReturn(
                com.aiinterview.v2.common.api.ApiResponse.ok(java.util.List.of(
                        new com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerApplicationSummaryPayload(
                                "app-1", "INTERVIEWING", "字节跳动", "Java 后端", null, 2, "TECH1", null))));

        var outcome = AssistantToolsTestSupport.tools(career.client(), null, null).execute(
                "u-1", "s-1", "get_application_status", AssistantToolsTestSupport.objectNode());

        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.summary()).contains("1 个申请").contains("INTERVIEWING");
    }

    @Test
    void create_mock_interview首轮只建确认卡片不调创建接口() {
        AssistantToolsTestSupport.CareerStub career = AssistantToolsTestSupport.career();
        AssistantToolsTestSupport.InterviewStub interviews = AssistantToolsTestSupport.interviews();
        var actions = AssistantToolsTestSupport.actions();
        var args = AssistantToolsTestSupport.objectNode();
        args.put("applicationId", "app-1");
        args.put("roundId", "round-1");
        args.put("title", "模拟面试");

        var outcome = AssistantToolsTestSupport.tools(career.client(), interviews.client(), actions.service())
                .execute("u-1", "s-1", "create_mock_interview", args);

        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.pendingActionId()).isNotBlank();
        assertThat(outcome.preview().path("type").asText()).isEqualTo("create_mock_interview");
        assertThat(outcome.modelResult()).contains("actionId=").contains("等待用户确认");
        Mockito.verifyNoInteractions(interviews.client());
        Mockito.verify(actions.service()).createPending(Mockito.eq("u-1"), Mockito.eq("s-1"),
                Mockito.eq("create_mock_interview"), Mockito.any(), Mockito.any());
    }

    @Test
    void 工具异常转为失败文本不抛出() {
        AssistantToolsTestSupport.CareerStub career = AssistantToolsTestSupport.career();
        when(career.client().position("pos-1", "u-1")).thenThrow(new RuntimeException("connect timeout"));

        var outcome = AssistantToolsTestSupport.tools(career.client(), null, null).execute(
                "u-1", "s-1", "get_position", AssistantToolsTestSupport.nodeWith("positionId", "pos-1"));

        assertThat(outcome.ok()).isFalse();
        assertThat(outcome.modelResult()).startsWith("工具执行失败：");
    }

    @Test
    void search_knowledge命中结果附带参考资料() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://localhost:8085/internal/knowledge/search"))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"query":"Java 并发","mode":"hybrid","hits":[
                          {"documentId":"d-1","documentName":"Java 并发笔记","heading":"线程池",
                           "content":"线程池参数与拒绝策略是高频考点……","score":0.87,"source":"doc"},
                          {"documentId":"d-2","documentName":"JVM 调优","heading":"G1",
                           "content":"G1 回收流程……","score":0.62}
                        ]}}
                        """, MediaType.APPLICATION_JSON));
        AssistantTools tools = new AssistantTools(mock(com.aiinterview.v2.common.feign.client.CareerInternalClient.class),
                mock(com.aiinterview.v2.common.feign.client.QuestionInternalClient.class),
                mock(com.aiinterview.v2.common.feign.client.InterviewInternalClient.class),
                mock(AssistantActionService.class),
                mock(com.aiinterview.v2.ai.career.RoundBriefingAgent.class),
                new com.fasterxml.jackson.databind.ObjectMapper(), builder,
                "http://localhost:8085", "test-token");

        var outcome = tools.execute("u-1", "s-1", "search_knowledge",
                AssistantToolsTestSupport.nodeWith("query", "Java 并发"));

        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.summary()).contains("知识库命中 2 条").contains("《Java 并发笔记》");
        assertThat(outcome.references()).isNotNull().hasSize(2);
        var first = outcome.references().get(0);
        assertThat(first.path("documentId").asText()).isEqualTo("d-1");
        assertThat(first.path("title").asText()).isEqualTo("Java 并发笔记");
        assertThat(first.path("heading").asText()).isEqualTo("线程池");
        assertThat(first.path("snippet").asText()).contains("线程池参数");
        assertThat(first.path("score").asDouble()).isEqualTo(0.87);
        assertThat(first.path("source").asText()).isEqualTo("doc");
        assertThat(outcome.references().get(1).path("source").asText()).isEqualTo("doc");
        server.verify();
    }
}
