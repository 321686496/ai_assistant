package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.ResumeDtos.ResumeView;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.career.storage.MinioFileStorage;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 简历上传/查询/下载/删除单测：mock 存储与解析服务，不依赖真实 MinIO/Feign。
 */
class ResumeServiceTest {

    private static final String USER_ID = "u-1";

    private ResumeRepository resumes;
    private ApplicationRepository applications;
    private MinioFileStorage storage;
    private ResumeParseService parseService;
    private ResumeService resumeService;

    @BeforeEach
    void setUp() {
        resumes = mock(ResumeRepository.class);
        applications = mock(ApplicationRepository.class);
        storage = mock(MinioFileStorage.class);
        parseService = mock(ResumeParseService.class);
        resumeService = new ResumeService(resumes, applications, storage, parseService,
                20L * 1024 * 1024, new ObjectMapper());
    }

    private MockMultipartFile file(String name, String filename, byte[] bytes) {
        return new MockMultipartFile(name, filename, "application/octet-stream", bytes);
    }

    @Test
    void 上传成功触发异步解析并扣配额() {
        when(resumes.findTopByUserIdOrderByVersionDesc(USER_ID)).thenReturn(Optional.empty());
        when(resumes.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ResumeView view = resumeService.upload(USER_ID,
                file("file", "简历.pdf", "pdf-bytes".getBytes()), "rid-1");

        assertThat(view.status()).isEqualTo("PROCESSING");
        assertThat(view.version()).isEqualTo(1);
        verify(storage).upload(anyString(), any(byte[].class), anyString());
        // operationId 幂等键在 ResumeService.upload 内生成，形如 career:resume-parse:{resumeId}:rid-1
        verify(parseService).debitParseQuota(eq(USER_ID), anyString());
        verify(parseService).parseAsync(view.id());
    }

    @Test
    void 版本号在已有最高版本上递增() {
        when(resumes.findTopByUserIdOrderByVersionDesc(USER_ID))
                .thenReturn(Optional.of(Resume.processing("r-old", USER_ID, 3, "old.md", "md")));
        when(resumes.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ResumeView view = resumeService.upload(USER_ID,
                file("file", "resume.txt", "hello".getBytes()), null);

        assertThat(view.version()).isEqualTo(4);
        assertThat(view.fileType()).isEqualTo("txt");
    }

    @Test
    void 不支持的类型返回400() {
        assertThatThrownBy(() -> resumeService.upload(USER_ID,
                file("file", "photo.jpg", "jpg".getBytes()), "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("UNSUPPORTED_TYPE");
                });
        verify(storage, never()).upload(anyString(), any(byte[].class), anyString());
    }

    @Test
    void 空文件返回400() {
        assertThatThrownBy(() -> resumeService.upload(USER_ID,
                file("file", "resume.pdf", new byte[0]), "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("EMPTY_FILE"));
    }

    @Test
    void 超过大小上限返回400() {
        byte[] big = new byte[21 * 1024 * 1024];
        assertThatThrownBy(() -> resumeService.upload(USER_ID,
                file("file", "resume.pdf", big), "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("FILE_TOO_LARGE"));
    }

    @Test
    void 落盘失败时退款且不触发解析() {
        when(resumes.findTopByUserIdOrderByVersionDesc(USER_ID)).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new BusinessException(503, "STORAGE_UNAVAILABLE", "文件存储暂不可用"))
                .when(storage).upload(anyString(), any(byte[].class), anyString());

        assertThatThrownBy(() -> resumeService.upload(USER_ID,
                file("file", "resume.pdf", "x".getBytes()), "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("STORAGE_UNAVAILABLE"));
        verify(parseService).refundParseQuotaQuietly(eq(USER_ID), anyString());
        verify(parseService, never()).parseAsync(anyString());
    }

    @Test
    void 配额不足时不退款也不落盘() {
        org.mockito.Mockito.doThrow(BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足"))
                .when(parseService).debitParseQuota(eq(USER_ID), anyString());

        assertThatThrownBy(() -> resumeService.upload(USER_ID,
                file("file", "resume.pdf", "x".getBytes()), "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(402);
                    assertThat(e.getCode()).isEqualTo("INSUFFICIENT_QUOTA");
                });
        verify(storage, never()).upload(anyString(), any(byte[].class), anyString());
        verify(parseService, never()).refundParseQuotaQuietly(anyString(), anyString());
    }

    @Test
    void 有关联申请时删除返回409() {
        Resume resume = Resume.processing("r-1", USER_ID, 1, "简历.pdf", "pdf");
        when(resumes.findByIdAndUserId("r-1", USER_ID)).thenReturn(Optional.of(resume));
        when(applications.existsByResumeIdAndDeletedFalse("r-1")).thenReturn(true);

        assertThatThrownBy(() -> resumeService.delete(USER_ID, "r-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("RESUME_IN_USE");
                });
    }

    @Test
    void 删除他人简历返回404() {
        when(resumes.findByIdAndUserId("r-1", "other")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resumeService.get("other", "r-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("RESUME_NOT_FOUND");
                });
    }

    @Test
    void 下载返回文件字节() {
        Resume resume = Resume.processing("r-1", USER_ID, 1, "简历.pdf", "pdf");
        resume.attachFilePath("resumes/" + USER_ID + "/r-1/简历.pdf");
        when(resumes.findByIdAndUserId("r-1", USER_ID)).thenReturn(Optional.of(resume));
        when(storage.download("resumes/" + USER_ID + "/r-1/简历.pdf")).thenReturn("pdf-bytes".getBytes());

        byte[] bytes = resumeService.file(USER_ID, "r-1");

        assertThat(new String(bytes)).isEqualTo("pdf-bytes");
    }

    @Test
    void 详情返回抽取原文与实时阶段() {
        Resume resume = Resume.processing("r-1", USER_ID, 1, "简历.pdf", "pdf");
        resume.attachRawText("姓名：张三\n技能：Java");
        when(resumes.findByIdAndUserId("r-1", USER_ID)).thenReturn(Optional.of(resume));

        ResumeView view = resumeService.get(USER_ID, "r-1");

        assertThat(view.rawText()).isEqualTo("姓名：张三\n技能：Java");
        assertThat(view.rawTextTruncated()).isFalse();
        assertThat(view.stage()).isEqualTo("ANALYZING");
        assertThat(view.status()).isEqualTo("PROCESSING");
    }

    @Test
    void 列表不返回抽取原文但保留阶段() {
        Resume noText = Resume.processing("r-1", USER_ID, 1, "a.pdf", "pdf");
        Resume withText = Resume.processing("r-2", USER_ID, 2, "b.pdf", "pdf");
        withText.attachRawText("已抽取文本");
        when(resumes.findByUserIdOrderByVersionDesc(USER_ID)).thenReturn(java.util.List.of(withText, noText));

        java.util.List<ResumeView> views = resumeService.list(USER_ID);

        assertThat(views.get(0).rawText()).isNull();
        assertThat(views.get(0).stage()).isEqualTo("ANALYZING");
        assertThat(views.get(1).rawText()).isNull();
        assertThat(views.get(1).stage()).isEqualTo("EXTRACTING");
    }

    @Test
    void 原文超过展示上限时截断并标记() {
        Resume resume = Resume.processing("r-1", USER_ID, 1, "长简历.txt", "txt");
        resume.attachRawText("字".repeat(100_001));
        when(resumes.findByIdAndUserId("r-1", USER_ID)).thenReturn(Optional.of(resume));

        ResumeView view = resumeService.get(USER_ID, "r-1");

        assertThat(view.rawText()).hasSize(100_000);
        assertThat(view.rawTextTruncated()).isTrue();
    }
}
