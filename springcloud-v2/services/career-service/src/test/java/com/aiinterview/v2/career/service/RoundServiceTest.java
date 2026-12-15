package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.RoundDtos.RoundCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundUpdateCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.InterviewRound;
import com.aiinterview.v2.career.entity.RoundStatus;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoundServiceTest {

    private static final String USER_ID = "u-1";

    private InterviewRoundRepository rounds;
    private ApplicationService applicationService;
    private PositionService positionService;
    private ResumeService resumeService;
    private CompanyService companyService;
    private AiCareerClient aiCareerClient;
    private CareerAiGateway aiGateway;
    private RoundService roundService;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        rounds = mock(InterviewRoundRepository.class);
        applicationService = mock(ApplicationService.class);
        positionService = mock(PositionService.class);
        resumeService = mock(ResumeService.class);
        companyService = mock(CompanyService.class);
        aiCareerClient = mock(AiCareerClient.class);
        aiGateway = mock(CareerAiGateway.class);
        roundService = new RoundService(rounds, applicationService, positionService,
                resumeService, companyService, aiGateway, aiCareerClient, mapper);
        // briefing 需要申请上的 positionId/resumeId/companyId 组装 AI 输入
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(Application.create(
                "a-1", USER_ID, "c-1", "p-1", "rs-1", null, null));
    }

    @Test
    void 创建轮次默认PLANNED() {
        when(rounds.save(any())).thenAnswer(inv -> inv.getArgument(0));

        RoundView view = roundService.create(USER_ID, "a-1", new RoundCommand(
                "TECH1", Instant.parse("2026-12-20T10:00:00Z"), "线上会议", "重点准备项目"));

        assertThat(view.status()).isEqualTo("PLANNED");
        assertThat(view.roundType()).isEqualTo("TECH1");
    }

    @Test
    void 完成后再次流转返回409() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        round.changeStatus(RoundStatus.COMPLETED);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));

        assertThatThrownBy(() -> roundService.update(USER_ID, "a-1", "r-1",
                new RoundUpdateCommand(null, null, null, null, "CANCELLED")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("ILLEGAL_TRANSITION");
                });
    }

    @Test
    void 非法状态名返回400() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));

        assertThatThrownBy(() -> roundService.update(USER_ID, "a-1", "r-1",
                new RoundUpdateCommand(null, null, null, null, "NOPE")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("INVALID_STATUS");
                });
    }

    @Test
    void 列表按排期返回含briefing对象() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "HR", null, "", null);
        round.attachBriefing("{\"topics\":\"反问建议\"}");
        when(rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc("a-1")).thenReturn(List.of(round));

        var views = roundService.list(USER_ID, "a-1");

        assertThat(views).hasSize(1);
        assertThat(views.get(0).roundType()).isEqualTo("HR");
        assertThat(views.get(0).briefing().path("topics").asText()).isEqualTo("反问建议");
    }

    @Test
    void briefing生成成功落库() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));
        when(rounds.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(true,
                        mapper.createObjectNode().put("topics", "自我介绍"), null));

        Map<String, Object> result = roundService.briefing(USER_ID, "a-1", "r-1", "rid-1");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        assertThat(round.getBriefingJson()).contains("自我介绍");
    }

    @Test
    void briefing失败不落库不抛5xx() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(false, null, "AI 服务暂不可用，可稍后重试"));

        Map<String, Object> result = roundService.briefing(USER_ID, "a-1", "r-1", null);

        assertThat(result.get("generated")).isEqualTo(Boolean.FALSE);
        assertThat(round.getBriefingJson()).isNull();
    }

    @Test
    void 已取消轮次不生成提纲() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        round.changeStatus(RoundStatus.CANCELLED);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));

        assertThatThrownBy(() -> roundService.briefing(USER_ID, "a-1", "r-1", "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("ILLEGAL_TRANSITION");
                });
    }

    @Test
    void 删除为软删() {
        InterviewRound round = InterviewRound.create("r-1", "a-1", "TECH1", null, "", null);
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-1", "a-1"))
                .thenReturn(Optional.of(round));

        roundService.delete(USER_ID, "a-1", "r-1");

        assertThat(round.isDeleted()).isTrue();
        verify(rounds).save(round);
    }

    @Test
    void 越权轮次返回404() {
        when(rounds.findByIdAndApplicationIdAndDeletedFalse("r-9", "a-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> roundService.get(USER_ID, "a-1", "r-9"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("ROUND_NOT_FOUND"));
    }
}
