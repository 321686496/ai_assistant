package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.ResumeDtos.ResumeView;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.service.ResumeParseService;
import com.aiinterview.v2.career.service.ResumeService;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ResumeControllerTest {

    private static final String USER_ID = "u-1";

    private ResumeService resumeService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        resumeService = mock(ResumeService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ResumeController(resumeService, mock(ResumeParseService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser(USER_ID, "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private Resume resume(String fileType, String filename) {
        Resume resume = Resume.processing("r-1", USER_ID, 1, filename, fileType);
        resume.attachRawText("抽取原文");
        return resume;
    }

    @Test
    void 默认下载保持attachment与octet_stream() throws Exception {
        when(resumeService.get(USER_ID, "r-1")).thenReturn(ResumeView.of(resume("md", "简历.md"), null, true));
        when(resumeService.file(USER_ID, "r-1")).thenReturn("# 张三".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(get("/api/v2/career/resumes/r-1/file"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/octet-stream"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")));
    }

    @Test
    void inline预览pdf返回application_pdf与inline() throws Exception {
        byte[] bytes = "%PDF-1.4".getBytes(StandardCharsets.UTF_8);
        when(resumeService.get(USER_ID, "r-1")).thenReturn(ResumeView.of(resume("pdf", "简历.pdf"), null, true));
        when(resumeService.file(USER_ID, "r-1")).thenReturn(bytes);

        mockMvc.perform(get("/api/v2/career/resumes/r-1/file").param("inline", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("inline")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(bytes));
    }

    @Test
    void inline预览文本返回text_plain与inline() throws Exception {
        when(resumeService.get(USER_ID, "r-1")).thenReturn(ResumeView.of(resume("md", "简历.md"), null, true));
        when(resumeService.file(USER_ID, "r-1")).thenReturn("# 张三".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(get("/api/v2/career/resumes/r-1/file").param("inline", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString("text/plain")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("inline")));
    }

    @Test
    void 详情返回原文与阶段列表不返回原文() throws Exception {
        when(resumeService.get(USER_ID, "r-1")).thenReturn(ResumeView.of(resume("pdf", "简历.pdf"), null, true));
        when(resumeService.list(USER_ID)).thenReturn(List.of(ResumeView.of(resume("pdf", "简历.pdf"), null, false)));

        mockMvc.perform(get("/api/v2/career/resumes/r-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rawText").value("抽取原文"))
                .andExpect(jsonPath("$.data.stage").value("ANALYZING"))
                .andExpect(jsonPath("$.data.rawTextTruncated").value(false));

        mockMvc.perform(get("/api/v2/career/resumes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].rawText").doesNotExist())
                .andExpect(jsonPath("$.data[0].stage").value("ANALYZING"));
    }
}
