package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.career.storage.MinioFileStorage;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.KnowledgeExtractClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 异步解析状态机单测：文本抽取失败进 FAILED 并退款；AI 失败仍 READY（可 analyze 重试）。
 */
class ResumeParseServiceTest {

    private static final String USER_ID = "u-1";
    private static final String PATH = "resumes/" + USER_ID + "/r-1/简历.pdf";

    private ResumeRepository resumes;
    private MinioFileStorage storage;
    private KnowledgeExtractClient extractClient;
    private AiCareerClient aiCareerClient;
    private UserAiQuotaClient quotaClient;
    private CareerAiGateway aiGateway;
    private ResumeParseService parseService;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        resumes = mock(ResumeRepository.class);
        storage = mock(MinioFileStorage.class);
        extractClient = mock(KnowledgeExtractClient.class);
        aiCareerClient = mock(AiCareerClient.class);
        quotaClient = mock(UserAiQuotaClient.class);
        aiGateway = new CareerAiGateway(aiCareerClient, quotaClient, mapper);
        parseService = new ResumeParseService(resumes, storage, extractClient,
                aiCareerClient, quotaClient, aiGateway, mapper);
    }

    private Resume readyResume() {
        Resume resume = Resume.processing("r-1", USER_ID, 1, "简历.pdf", "pdf");
        resume.attachFilePath(PATH);
        return resume;
    }

    @Test
    void 解析成功后状态READY且profile落库() {
        Resume resume = readyResume();
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenReturn("简历内容".getBytes());
        when(extractClient.extract(any()))
                .thenReturn(ApiResponse.ok(new KnowledgeExtractClient.ExtractPayload("pdf", "姓名：张三")));
        when(aiCareerClient.parseResume(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode().put("skills", "Java")));

        parseService.parse("r-1");

        assertThat(resume.getStatus().name()).isEqualTo("READY");
        assertThat(resume.getRawText()).contains("张三");
        assertThat(resume.getProfileJson()).contains("Java");
        verify(quotaClient, never()).refundQuietly(any(), any());
    }

    @Test
    void 文本抽取失败时置FAILED并退款() {
        Resume resume = readyResume();
        resume.attachRawText("旧文本");
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenReturn("bytes".getBytes());
        when(extractClient.extract(any()))
                .thenThrow(BusinessException.badRequest("PARSE_FAILED", "文档解析失败"));

        parseService.parse("r-1");

        assertThat(resume.getStatus().name()).isEqualTo("FAILED");
        assertThat(resume.getError()).contains("解析");
        ArgumentCaptor<UserAiQuotaClient.AiDebitCommand> captor =
                ArgumentCaptor.forClass(UserAiQuotaClient.AiDebitCommand.class);
        verify(quotaClient).refundQuietly(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).endsWith(":refund");
        verify(aiCareerClient, never()).parseResume(any());
    }

    @Test
    void ai档案失败时保持READY但profile为空() {
        Resume resume = readyResume();
        resume.attachRawText("已有文本");
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenReturn("bytes".getBytes());
        when(extractClient.extract(any()))
                .thenReturn(ApiResponse.ok(new KnowledgeExtractClient.ExtractPayload("pdf", "已有文本")));
        when(aiCareerClient.parseResume(any()))
                .thenThrow(BusinessException.badRequest("AI_DOWN", "AI 服务暂不可用"));

        parseService.parse("r-1");

        assertThat(resume.getStatus().name()).isEqualTo("READY");
        assertThat(resume.getProfileJson()).isNull();
        assertThat(resume.getError()).isNotBlank();
    }

    @Test
    void 文件不存在时置FAILED() {
        Resume resume = readyResume();
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenThrow(new BusinessException(503, "STORAGE_UNAVAILABLE", "存储不可用"));

        parseService.parse("r-1");

        assertThat(resume.getStatus().name()).isEqualTo("FAILED");
    }

    @Test
    void 记录不存在时静默返回() {
        when(resumes.findById("ghost")).thenReturn(Optional.empty());

        parseService.parse("ghost");

        verify(storage, never()).download(any());
    }

    @Test
    void 远程返回失败体时置FAILED() {
        Resume resume = readyResume();
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenReturn("bytes".getBytes());
        when(extractClient.extract(any()))
                .thenReturn(new ApiResponse<>(false, null, new ApiError(
                        "UNSUPPORTED_TYPE", "不支持的类型")));

        parseService.parse("r-1");

        assertThat(resume.getStatus().name()).isEqualTo("FAILED");
        assertThat(resume.getError()).contains("不支持");
    }

    @Test
    void analyze重触发时先扣配额再落档案() {
        Resume resume = readyResume();
        resume.attachRawText("姓名：张三");
        when(resumes.findByIdAndUserId("r-1", USER_ID)).thenReturn(Optional.of(resume));
        when(quotaClient.aiDebit(eq(USER_ID), any(UserAiQuotaClient.AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new UserAiQuotaClient.AiQuotaPayload(5, QuotaKeys.RESUME_PARSE)));
        when(aiCareerClient.parseResume(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode().put("years", 5)));

        CareerAiGateway.AiCallResult result = parseService.reanalyze(USER_ID, "r-1", "rid-9");

        assertThat(result.generated()).isTrue();
        assertThat(resume.getProfileJson()).contains("years");
        ArgumentCaptor<UserAiQuotaClient.AiDebitCommand> captor =
                ArgumentCaptor.forClass(UserAiQuotaClient.AiDebitCommand.class);
        verify(quotaClient).aiDebit(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("career:resume-analyze:r-1:rid-9");
    }

    @Test
    void 原文先于AI调用落库以支持实时查看() {
        Resume resume = readyResume();
        when(resumes.findById("r-1")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenReturn("简历内容".getBytes());
        when(extractClient.extract(any()))
                .thenReturn(ApiResponse.ok(new KnowledgeExtractClient.ExtractPayload("pdf", "姓名：张三")));
        java.util.List<String> timeline = new java.util.ArrayList<>();
        when(resumes.save(any())).thenAnswer(inv -> {
            Resume saved = inv.getArgument(0);
            timeline.add("save:" + saved.getStatus().name() + ":" + (saved.getRawText() != null));
            return saved;
        });
        when(aiCareerClient.parseResume(any())).thenAnswer(inv -> {
            timeline.add("ai:" + resume.getStatus().name());
            return ApiResponse.ok(mapper.createObjectNode().put("skills", "Java"));
        });

        parseService.parse("r-1");

        // 原文保存（PROCESSING）先于 AI 调用提交，AI 完成后再保存 READY
        assertThat(timeline).containsExactly("save:PROCESSING:true", "ai:PROCESSING", "save:READY:true");
    }

    @Test
    void ai档案失败时落库可读原因而非固定话术() {
        Resume resume = readyResume();
        resume.attachRawText("已有文本");
        when(resumes.findById("r-2")).thenReturn(Optional.of(resume));
        when(storage.download(PATH)).thenReturn("bytes".getBytes());
        when(extractClient.extract(any()))
                .thenReturn(ApiResponse.ok(new KnowledgeExtractClient.ExtractPayload("pdf", "已有文本")));
        feign.Request request = feign.Request.create(feign.Request.HttpMethod.POST, "/internal/ai/career",
                java.util.Map.of(), null, java.nio.charset.StandardCharsets.UTF_8);
        when(aiCareerClient.parseResume(any())).thenThrow(feign.FeignException.errorStatus("parseResume",
                feign.Response.builder().status(422).reason("unprocessable").request(request)
                        .body("{\"success\":false,\"data\":null,\"error\":{\"code\":\"AI_NOT_CONFIGURED\","
                                + "\"message\":\"未配置模型密钥：请在「AI 配置管理」启用配置组并填写 API Key 后重试\"}}",
                                java.nio.charset.StandardCharsets.UTF_8)
                        .build()));

        parseService.parse("r-2");

        assertThat(resume.getStatus().name()).isEqualTo("READY");
        assertThat(resume.getError()).contains("未配置模型密钥");
        assertThat(resume.getError()).doesNotContain("AI 服务暂不可用，可稍后重试");
    }

    @Test
    void 原文缺失时analyze返回409() {
        Resume resume = readyResume();
        when(resumes.findByIdAndUserId("r-1", USER_ID)).thenReturn(Optional.of(resume));

        assertThatThrownBy(() -> parseService.reanalyze(USER_ID, "r-1", "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("RAW_TEXT_MISSING");
                });
        verify(quotaClient, never()).aiDebit(any(), any());
    }
}
