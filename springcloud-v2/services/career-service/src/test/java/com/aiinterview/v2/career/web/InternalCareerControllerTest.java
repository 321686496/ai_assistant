package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.Company;
import com.aiinterview.v2.career.entity.InterviewRound;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.career.service.ApplicationService;
import com.aiinterview.v2.career.service.CareerQueryService;
import com.aiinterview.v2.career.service.PositionService;
import com.aiinterview.v2.career.service.ResumeService;
import com.aiinterview.v2.career.service.RoundService;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerApplicationStatusPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerOfferPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerResumeProfilePayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerRoundPayload;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * career-service 内部接口契约测试：
 * 1）HTTP 层——内部令牌保护、缺 userId 返回 400、越权 404、payload 序列化；
 * 2）合同层——路由与字段名与 common-feign 的 CareerInternalClient 逐一对应（跨计划合同不得漂移）。
 */
@SpringBootTest(classes = InternalCareerControllerTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalCareerControllerTest {

    private static final String TOKEN = "career-internal-test-token";
    private static final String USER_ID = "u-1";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean CareerQueryService queryService;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void 查询职位信息需要内部令牌与userId() throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", "p-1");
        payload.put("userId", USER_ID);
        payload.put("companyId", null);
        payload.put("companyName", null);
        payload.put("title", "Java 后端");
        payload.put("jdText", "JD");
        payload.put("analysis", null);
        payload.put("status", "OPEN");
        when(queryService.position(USER_ID, "p-1")).thenReturn(payload);

        assertThat(get("/internal/career/positions/p-1?userId=" + USER_ID, null).statusCode()).isEqualTo(401);
        HttpResponse<String> response = get("/internal/career/positions/p-1?userId=" + USER_ID, TOKEN);
        assertThat(response.statusCode()).isEqualTo(200);
        var json = mapper.readTree(response.body());
        assertThat(json.at("/success").asBoolean()).isTrue();
        assertThat(json.at("/data/title").asText()).isEqualTo("Java 后端");
        assertThat(json.at("/data/status").asText()).isEqualTo("OPEN");
        // 未解析时 analysis 为 null，客户端按可空节点处理
        assertThat(json.at("/data/analysis").isNull()).isTrue();
    }

    @Test
    void 缺少userId参数返回400() throws Exception {
        HttpResponse<String> response = get("/internal/career/positions/p-1", TOKEN);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(response.body()).at("/error/code").asText()).isEqualTo("USER_REQUIRED");
    }

    @Test
    void 越权或不存在返回404() throws Exception {
        when(queryService.resumeProfile(USER_ID, "r-other"))
                .thenThrow(BusinessException.notFound("RESUME_NOT_FOUND", "简历不存在"));

        HttpResponse<String> response = get("/internal/career/resumes/r-other/profile?userId=" + USER_ID, TOKEN);
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(mapper.readTree(response.body()).at("/error/code").asText()).isEqualTo("RESUME_NOT_FOUND");
    }

    @Test
    void 查询简历档案返回profile节点() throws Exception {
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("name", "张三");
        profile.put("skills", List.of("Java", "MySQL"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", "r-1");
        payload.put("userId", USER_ID);
        payload.put("version", 2);
        payload.put("filename", "resume.pdf");
        payload.put("status", "READY");
        payload.put("profile", profile);
        when(queryService.resumeProfile(USER_ID, "r-1")).thenReturn(payload);

        HttpResponse<String> response = get("/internal/career/resumes/r-1/profile?userId=" + USER_ID, TOKEN);
        assertThat(response.statusCode()).isEqualTo(200);
        var json = mapper.readTree(response.body());
        assertThat(json.at("/data/version").asInt()).isEqualTo(2);
        assertThat(json.at("/data/filename").asText()).isEqualTo("resume.pdf");
        assertThat(json.at("/data/profile/name").asText()).isEqualTo("张三");
        assertThat(json.at("/data/profile/skills/1").asText()).isEqualTo("MySQL");
    }

    @Test
    void 管道统计返回分布() throws Exception {
        when(queryService.stats()).thenReturn(Map.of(
                "applicationStatusCounts", Map.of("WISHLIST", 2, "INTERVIEWING", 1),
                "totalApplications", 3));

        HttpResponse<String> response = get("/internal/career/stats", TOKEN);
        assertThat(response.statusCode()).isEqualTo(200);
        var json = mapper.readTree(response.body());
        assertThat(json.at("/data/totalApplications").asInt()).isEqualTo(3);
        assertThat(json.at("/data/applicationStatusCounts/WISHLIST").asInt()).isEqualTo(2);
    }

    @Test
    void 控制器路由与Feign契约逐一对应() {
        assertThat(CareerInternalClient.class.getAnnotation(FeignClient.class).name()).isEqualTo("career-service");
        String clientBase = CareerInternalClient.class.getAnnotation(FeignClient.class).path();
        assertThat(InternalCareerController.class.getAnnotation(RequestMapping.class).value())
                .containsExactly(clientBase);

        Map<String, String> expectedPaths = Map.of(
                "position", "/positions/{positionId}",
                "resumeProfile", "/resumes/{resumeId}/profile",
                "applicationStatus", "/applications/{applicationId}/status",
                "stats", "/stats",
                "applicationSummaries", "/application-summaries",
                "applicationResumeProfile", "/applications/{applicationId}/resume-profile",
                "company", "/companies/{companyId}",
                "attachBriefing", "/rounds/{roundId}/briefing");
        for (Method client : CareerInternalClient.class.getDeclaredMethods()) {
            Method controller = controllerMethod(client.getName());
            assertThat(controller).as("控制器缺少方法 " + client.getName()).isNotNull();
            // 服务端路由必须与客户端声明的路径模板完全一致（GET/POST 均校验）
            assertThat(route(controller))
                    .containsExactly(route(client)[0])
                    .containsExactly(expectedPaths.get(client.getName()));
            assertThat(pathVariables(controller)).isEqualTo(pathVariables(client));
            assertThat(requestParams(controller)).isEqualTo(requestParams(client));
        }
        // stats 无 userId：全局口径
        assertThat(requestParams(clientMethod("stats"))).isEmpty();
    }

    @Test
    void 申请关联简历档案与公司查询接口() throws Exception {
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("name", "张三");
        Map<String, Object> resumePayload = new LinkedHashMap<>();
        resumePayload.put("id", "r-1");
        resumePayload.put("userId", USER_ID);
        resumePayload.put("version", 2);
        resumePayload.put("filename", "resume.pdf");
        resumePayload.put("status", "READY");
        resumePayload.put("profile", profile);
        when(queryService.applicationResumeProfile(USER_ID, "a-1")).thenReturn(resumePayload);

        HttpResponse<String> resumeResponse =
                get("/internal/career/applications/a-1/resume-profile?userId=" + USER_ID, TOKEN);
        assertThat(resumeResponse.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(resumeResponse.body()).at("/data/profile/name").asText()).isEqualTo("张三");

        Map<String, Object> companyPayload = new LinkedHashMap<>();
        companyPayload.put("id", "c-1");
        companyPayload.put("name", "字节");
        companyPayload.put("industry", "互联网");
        companyPayload.put("size", "1000+");
        companyPayload.put("website", "https://example.com");
        when(queryService.company(USER_ID, "c-1")).thenReturn(companyPayload);

        HttpResponse<String> companyResponse = get("/internal/career/companies/c-1?userId=" + USER_ID, TOKEN);
        assertThat(companyResponse.statusCode()).isEqualTo(200);
        var companyJson = mapper.readTree(companyResponse.body());
        assertThat(companyJson.at("/data/name").asText()).isEqualTo("字节");
        assertThat(companyJson.at("/data/industry").asText()).isEqualTo("互联网");
    }

    @Test
    void 内部写回轮次提纲需要令牌与userId() throws Exception {
        RoundService roundService = mock(RoundService.class);
        CareerQueryService queryServiceMock = mock(CareerQueryService.class);
        InternalCareerController controller = new InternalCareerController(queryServiceMock, roundService);
        CareerInternalClient.CareerRoundBriefingCommand command = new CareerInternalClient.CareerRoundBriefingCommand(
                USER_ID, "a-1", mapper.readTree("{\"topics\":[\"算法\"]}"));
        when(roundService.attachBriefing(USER_ID, "a-1", "rd-1", command.briefing()))
                .thenReturn(Map.of("roundId", "rd-1"));

        assertThat(controller.attachBriefing("rd-1", command).data()).containsEntry("roundId", "rd-1");
        assertThatThrownBy(() -> controller.attachBriefing("rd-1",
                new CareerInternalClient.CareerRoundBriefingCommand("", "a-1", command.briefing())))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "USER_REQUIRED");
    }

    @Test
    void payload键名与客户端记录组件一致且可反序列化() {
        PositionService positionService = mock(PositionService.class);
        ResumeService resumeService = mock(ResumeService.class);
        ApplicationService applicationService = mock(ApplicationService.class);
        ApplicationRepository applications = mock(ApplicationRepository.class);
        CompanyRepository companies = mock(CompanyRepository.class);
        PositionRepository positions = mock(PositionRepository.class);
        ResumeRepository resumes = mock(ResumeRepository.class);
        InterviewRoundRepository rounds = mock(InterviewRoundRepository.class);
        OfferRepository offers = mock(OfferRepository.class);
        CareerQueryService service = new CareerQueryService(positionService, resumeService, applicationService,
                applications, companies, positions, resumes, rounds, offers, mapper);

        Position position = Position.create("p-1", USER_ID, "c-1", "Java 后端", "JD", null);
        position.attachAnalysis("{\"level\":\"senior\"}");
        when(positionService.requireOwned(USER_ID, "p-1")).thenReturn(position);
        when(companies.findByIdAndUserId("c-1", USER_ID)).thenReturn(java.util.Optional.of(
                Company.create("c-1", USER_ID, "字节", "", "", "", "")));

        Map<String, Object> positionPayload = service.position(USER_ID, "p-1");
        assertThat(positionPayload.keySet()).containsExactly("id", "userId", "companyId", "companyName",
                "title", "jdText", "analysis", "status");
        CareerPositionPayload positionView = mapper.convertValue(positionPayload, CareerPositionPayload.class);
        assertThat(positionView.id()).isEqualTo("p-1");
        assertThat(positionView.userId()).isEqualTo(USER_ID);
        assertThat(positionView.companyName()).isEqualTo("字节");
        assertThat(positionView.analysis().path("level").asText()).isEqualTo("senior");
        assertThat(positionView.status()).isEqualTo("OPEN");

        Resume resume = Resume.processing("r-1", USER_ID, 3, "resume.pdf", "pdf");
        resume.attachProfile("{\"name\":\"张三\"}");
        when(resumeService.requireOwned(USER_ID, "r-1")).thenReturn(resume);
        Map<String, Object> profilePayload = service.resumeProfile(USER_ID, "r-1");
        assertThat(profilePayload.keySet()).containsExactly("id", "userId", "version", "filename", "status", "profile");
        CareerResumeProfilePayload profileView = mapper.convertValue(profilePayload, CareerResumeProfilePayload.class);
        assertThat(profileView.version()).isEqualTo(3);
        assertThat(profileView.status()).isEqualTo("READY");
        assertThat(profileView.profile().path("name").asText()).isEqualTo("张三");

        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", "r-1", "30k", "备注");
        // 按真实生命周期流转：APPLIED 才写 appliedAt，再进入面试阶段
        application.changeStatus(ApplicationStatus.APPLIED);
        application.changeStatus(ApplicationStatus.INTERVIEWING);
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(application);
        InterviewRound round = InterviewRound.create("rd-1", "a-1", "WRITTEN",
                Instant.parse("2026-12-05T02:00:00Z"), "线上", "");
        round.attachBriefing("{\"topics\":[\"算法\"]}");
        when(rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc("a-1")).thenReturn(List.of(round));
        Offer offer = Offer.create("o-1", "a-1", "30k", "4m", "0.1%", "", "北京",
                Instant.parse("2026-12-08T02:00:00Z"), null);
        when(offers.findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc("a-1")).thenReturn(List.of(offer));

        Map<String, Object> appResumePayload = service.applicationResumeProfile(USER_ID, "a-1");
        assertThat(appResumePayload.keySet()).containsExactly("id", "userId", "version", "filename", "status", "profile");
        CareerResumeProfilePayload appResumeView =
                mapper.convertValue(appResumePayload, CareerResumeProfilePayload.class);
        assertThat(appResumeView.profile().path("name").asText()).isEqualTo("张三");

        Map<String, Object> companyInfoPayload = service.company(USER_ID, "c-1");
        assertThat(companyInfoPayload.keySet()).containsExactly("id", "name", "industry", "size", "website");
        CareerInternalClient.CareerCompanyPayload companyView =
                mapper.convertValue(companyInfoPayload, CareerInternalClient.CareerCompanyPayload.class);
        assertThat(companyView.name()).isEqualTo("字节");

        Map<String, Object> statusPayload = service.applicationStatus(USER_ID, "a-1");
        assertThat(statusPayload.keySet()).containsExactly("id", "status", "expectedSalary", "appliedAt",
                "position", "rounds", "offers");
        CareerApplicationStatusPayload statusView =
                mapper.convertValue(statusPayload, CareerApplicationStatusPayload.class);
        assertThat(statusView.id()).isEqualTo("a-1");
        assertThat(statusView.status()).isEqualTo("INTERVIEWING");
        assertThat(statusView.expectedSalary()).isEqualTo("30k");
        assertThat(statusView.appliedAt()).isNotNull();
        assertThat(statusView.position().title()).isEqualTo("Java 后端");
        assertThat(statusView.rounds()).extracting(CareerRoundPayload::roundType).containsExactly("WRITTEN");
        assertThat(statusView.rounds().get(0).briefing().path("topics").get(0).asText()).isEqualTo("算法");
        assertThat(statusView.offers()).extracting(CareerOfferPayload::baseSalary).containsExactly("30k");
        assertThat(statusView.offers().get(0).receivedAt()).isNotNull();
        // 客户端把整个 payload 作为 ApiResponse.data 反序列化，服务端结构须能直接透传
        assertThat(new ApiResponse<>(true, statusView, null).data().id()).isEqualTo("a-1");
    }

    @Test
    void 统计覆盖全部申请状态键() {
        ApplicationRepository applications = mock(ApplicationRepository.class);
        InterviewRoundRepository rounds = mock(InterviewRoundRepository.class);
        when(applications.countByStatusAndDeletedFalse(ApplicationStatus.WISHLIST)).thenReturn(2L);
        when(applications.countByDeletedFalse()).thenReturn(5L);
        when(rounds.countByDeletedFalse()).thenReturn(9L);
        CareerQueryService service = new CareerQueryService(mock(PositionService.class), mock(ResumeService.class),
                mock(ApplicationService.class), applications, mock(CompanyRepository.class),
                mock(PositionRepository.class), mock(ResumeRepository.class), rounds, mock(OfferRepository.class),
                mapper);

        Map<String, Object> stats = service.stats();
        assertThat(stats.keySet()).containsExactly("applicationStatusCounts", "totalApplications",
                "totalPositions", "totalResumes", "totalRounds", "totalOffers");
        @SuppressWarnings("unchecked")
        Map<String, Object> counts = (Map<String, Object>) stats.get("applicationStatusCounts");
        assertThat(counts.keySet()).containsExactlyInAnyOrder(
                Arrays.stream(ApplicationStatus.values()).map(Enum::name).toArray(String[]::new));
        assertThat(counts.get("WISHLIST")).isEqualTo(2L);
        assertThat(counts.get("CLOSED")).isEqualTo(0L);
        assertThat(stats.get("totalApplications")).isEqualTo(5L);
        assertThat(stats.get("totalRounds")).isEqualTo(9L);
    }

    @Test
    void 职位归属他人时按404处理() {
        PositionService positionService = mock(PositionService.class);
        when(positionService.requireOwned("u-2", "p-1"))
                .thenThrow(BusinessException.notFound("POSITION_NOT_FOUND", "职位不存在"));
        CareerQueryService service = new CareerQueryService(positionService, mock(ResumeService.class),
                mock(ApplicationService.class), mock(ApplicationRepository.class), mock(CompanyRepository.class),
                mock(PositionRepository.class), mock(ResumeRepository.class), mock(InterviewRoundRepository.class),
                mock(OfferRepository.class), mapper);

        assertThatThrownBy(() -> service.position("u-2", "p-1"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "POSITION_NOT_FOUND");
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5)).GET();
        if (token != null) {
            builder.header("X-Internal-Token", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Method clientMethod(String name) {
        return Arrays.stream(CareerInternalClient.class.getDeclaredMethods())
                .filter(method -> method.getName().equals(name)).findFirst().orElseThrow();
    }

    private Method controllerMethod(String name) {
        return Arrays.stream(InternalCareerController.class.getDeclaredMethods())
                .filter(method -> method.getName().equals(name)).findFirst().orElse(null);
    }

    private String[] route(Method method) {
        GetMapping get = method.getAnnotation(GetMapping.class);
        if (get != null) {
            return get.value();
        }
        PostMapping post = method.getAnnotation(PostMapping.class);
        return post == null ? new String[0] : post.value();
    }

    private List<String> pathVariables(Method method) {
        return Arrays.stream(method.getParameters())
                .map(param -> param.getAnnotation(PathVariable.class))
                .filter(Objects::nonNull).map(PathVariable::value).toList();
    }

    private List<String> requestParams(Method method) {
        return Arrays.stream(method.getParameters())
                .map(param -> param.getAnnotation(RequestParam.class))
                .filter(Objects::nonNull).map(RequestParam::value).toList();
    }

    /**
     * 最小切片：只装配内部接口所需的控制器与过滤器，CareerQueryService 用 mock 隔离，
     * 其余 career 业务控制器不进入本上下文（避免无关依赖）。
     */
    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    static class TestApp {
        @Bean InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }

        @Bean GlobalExceptionHandler globalExceptionHandler() {
            return new GlobalExceptionHandler();
        }

        @Bean InternalCareerController internalCareerController(CareerQueryService queryService) {
            return new InternalCareerController(queryService, mock(RoundService.class));
        }
    }
}
