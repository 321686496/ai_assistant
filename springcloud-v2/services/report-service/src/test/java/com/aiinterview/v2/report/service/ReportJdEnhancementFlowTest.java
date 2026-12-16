package com.aiinterview.v2.report.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerApplicationStatusPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.report.client.AiClient;
import com.aiinterview.v2.report.client.InterviewClient;
import com.aiinterview.v2.report.client.InterviewClient.InterviewPayload;
import com.aiinterview.v2.report.client.InterviewClient.UtterancePayload;
import com.aiinterview.v2.report.client.KnowledgeClient;
import com.aiinterview.v2.report.client.QuotaClient;
import com.aiinterview.v2.report.client.QuotaClient.QuotaView;
import com.aiinterview.v2.report.messaging.ReportQueuePublisher;
import com.aiinterview.v2.report.repository.ReportRepository;
import com.aiinterview.v2.report.service.ReportService.ReportView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 报告增强段集成行为：关联申请 → JD 命中分析；任一环节失败 → 缺省且主报告不受影响（向后兼容）。 */
class ReportJdEnhancementFlowTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final ReportRepository reports = mock(ReportRepository.class);
    private final InterviewClient interviewClient = mock(InterviewClient.class);
    private final AiClient aiClient = mock(AiClient.class);
    private final KnowledgeClient knowledgeClient = mock(KnowledgeClient.class);
    private final QuotaClient quotaClient = mock(QuotaClient.class);
    private final CareerInternalClient careerClient = mock(CareerInternalClient.class);

    @SuppressWarnings("unchecked")
    private ReportService newService() {
        ObjectProvider<ReportQueuePublisher> publisher = mock(ObjectProvider.class);
        Mockito.doReturn(null).when(publisher).getIfAvailable();
        return new ReportService(reports, interviewClient, aiClient, knowledgeClient, quotaClient,
                careerClient, publisher, mapper, false, 20000, 4, "");
    }

    /** 关联申请的完成场面试：applicationId=app-1，metadata sources 一条 BANK 来源；转写一条候选人回答。 */
    private void stubLinkedInterview() throws Exception {
        when(reports.findById("i-1")).thenReturn(Optional.empty());
        when(reports.save(Mockito.any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(quotaClient.debit(anyString(), any())).thenReturn(ApiResponse.ok(new QuotaView(0, 1)));
        when(interviewClient.detail("i-1")).thenReturn(ApiResponse.ok(new InterviewClient.Detail(
                new InterviewPayload("i-1", "Java 后端模拟面试", "FINISHED", "", 600, "app-1"),
                List.of(new UtterancePayload("u1", 1, "me", "我用两阶段提交保证了分布式一致性", 0, 1000)),
                List.of(),
                List.of(Map.of("type", "BANK", "count", 3, "detail", "场景「Java 基础」推送 3 题")))));
    }

    private void stubCareerAnalysis() throws Exception {
        when(careerClient.applicationStatus("app-1", "u-1")).thenReturn(ApiResponse.ok(
                new CareerApplicationStatusPayload("app-1", "INTERVIEWING", null, null,
                        new CareerPositionPayload("p-1", "u-1", null, null, "Java 后端", "jd原文",
                                mapper.readTree("{\"requirements\":[{\"text\":\"熟悉分布式事务\",\"priority\":\"必须\"}]}"),
                                "OPEN"),
                        List.of(), List.of())));
    }

    /** 按调用顺序 stub chat：第 1 次为主评估，第 2 次（如有）为命中分析。 */
    private void stubAiSequence(String... contents) {
        ApiResponse<AiClient.ChatResponse>[] responses = new ApiResponse[contents.length];
        for (int i = 0; i < contents.length; i++) {
            responses[i] = ApiResponse.ok(new AiClient.ChatResponse(contents[i]));
        }
        when(aiClient.chat(any())).thenReturn(responses[0],
                Arrays.copyOfRange(responses, 1, responses.length));
    }

    @Test
    void 关联申请时报告包含jdHits与sources() throws Exception {
        stubLinkedInterview();
        stubCareerAnalysis();
        stubAiSequence(
                "{\"total_score\":80}",
                "{\"jd_hits\":[{\"requirement\":\"熟悉分布式事务（必须）\",\"hit\":true,\"score\":85,\"comment\":\"[00:01] 提到两阶段提交\"}]}");
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().at("/jdHits/0/requirement").asText()).isEqualTo("熟悉分布式事务（必须）");
        assertThat(view.report().at("/jdHits/0/hit").asBoolean()).isTrue();
        assertThat(view.report().at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void career不可用时仅缺省jdHits不影响主报告() throws Exception {
        stubLinkedInterview();
        when(careerClient.applicationStatus("app-1", "u-1")).thenThrow(new RuntimeException("career down"));
        stubAiSequence("{\"total_score\":75}");
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().has("jdHits")).isFalse();
        assertThat(view.report().at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void 职位无JD分析时跳过命中分析() throws Exception {
        stubLinkedInterview();
        when(careerClient.applicationStatus("app-1", "u-1")).thenReturn(ApiResponse.ok(
                new CareerApplicationStatusPayload("app-1", "INTERVIEWING", null, null,
                        new CareerPositionPayload("p-1", "u-1", null, null, "Java 后端", "jd原文", null, "OPEN"),
                        List.of(), List.of())));
        stubAiSequence("{\"total_score\":75}");
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().has("jdHits")).isFalse();
        assertThat(view.report().at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
        Mockito.verify(aiClient, Mockito.times(1)).chat(any());
    }

    @Test
    void 命中分析AI失败时缺省且主报告正常() throws Exception {
        stubLinkedInterview();
        stubCareerAnalysis();
        when(aiClient.chat(any()))
                .thenReturn(ApiResponse.ok(new AiClient.ChatResponse("{\"total_score\":75}")))
                .thenThrow(new RuntimeException("ai down"));
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().has("jdHits")).isFalse();
        assertThat(view.report().at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void 未关联申请时不调用career且无增强段() throws Exception {
        when(reports.findById("i-1")).thenReturn(Optional.empty());
        when(reports.save(Mockito.any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(quotaClient.debit(anyString(), any())).thenReturn(ApiResponse.ok(new QuotaView(0, 1)));
        when(interviewClient.detail("i-1")).thenReturn(ApiResponse.ok(new InterviewClient.Detail(
                new InterviewPayload("i-1", "自由面试", "FINISHED", "", 300, null),
                List.of(new UtterancePayload("u1", 1, "me", "自我介绍", 0, 1000)),
                List.of(), null)));
        stubAiSequence("{\"total_score\":70}");
        ReportView view = newService().generateSync("u-1", "i-1", false);
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.report().has("jdHits")).isFalse();
        assertThat(view.report().has("sources")).isFalse();
        Mockito.verifyNoInteractions(careerClient);
    }
}
