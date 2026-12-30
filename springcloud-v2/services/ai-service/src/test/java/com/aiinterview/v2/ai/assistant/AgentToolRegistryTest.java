package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.AgentToolCatalog.Scope;
import com.aiinterview.v2.ai.assistant.AgentToolRegistry.CustomToolCommand;
import com.aiinterview.v2.ai.assistant.entity.AgentToolSetting;
import com.aiinterview.v2.ai.assistant.entity.CustomAgentTool;
import com.aiinterview.v2.ai.assistant.repository.AgentToolSettingRepository;
import com.aiinterview.v2.ai.assistant.repository.CustomAgentToolRepository;
import com.aiinterview.v2.common.error.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 工具配置中心：内置工具启停/描述覆盖、自定义工具 CRUD、缓存主动失效与校验。 */
class AgentToolRegistryTest {

    private final Map<String, AgentToolSetting> settings = new ConcurrentHashMap<>();
    private final Map<String, CustomAgentTool> customs = new ConcurrentHashMap<>();
    private final AgentToolSettingRepository settingRepo = mock(AgentToolSettingRepository.class);
    private final CustomAgentToolRepository customRepo = mock(CustomAgentToolRepository.class);
    private final AgentToolRegistry registry = new AgentToolRegistry(settingRepo, customRepo, "test-secret");

    AgentToolRegistryTest() {
        when(settingRepo.findAll()).thenAnswer(inv -> settings.values().stream().toList());
        when(settingRepo.findById(any())).thenAnswer(inv -> Optional.ofNullable(settings.get(inv.getArgument(0))));
        doAnswer(inv -> {
            AgentToolSetting entity = inv.getArgument(0);
            settings.put(entity.getName(), entity);
            return entity;
        }).when(settingRepo).save(any());
        doAnswer(inv -> {
            Iterable<AgentToolSetting> items = inv.getArgument(0);
            items.forEach(item -> settings.put(item.getName(), item));
            return null;
        }).when(settingRepo).saveAll(any());

        when(customRepo.findAllByOrderByNameAsc()).thenAnswer(inv -> customs.values().stream()
                .sorted(java.util.Comparator.comparing(CustomAgentTool::getName)).toList());
        when(customRepo.findById(any())).thenAnswer(inv -> Optional.ofNullable(customs.get(inv.getArgument(0))));
        when(customRepo.existsByName(any())).thenAnswer(inv -> customs.values().stream()
                .anyMatch(item -> item.getName().equals(inv.getArgument(0))));
        doAnswer(inv -> {
            CustomAgentTool entity = inv.getArgument(0);
            customs.put(entity.getId(), entity);
            return entity;
        }).when(customRepo).save(any());
        doAnswer(inv -> {
            Object arg = inv.getArgument(0);
            customs.remove(arg instanceof CustomAgentTool tool ? tool.getId() : (String) arg);
            return null;
        }).when(customRepo).delete(any());
    }

    @Test
    void 默认播种全部内置工具并按助手范围过滤() {
        assertThat(registry.listTools()).hasSize(12).allMatch(AgentToolRegistry.ToolView::enabled);
        assertThat(registry.snapshot().specifications(Scope.ASSISTANT))
                .extracting("name")
                .containsExactlyInAnyOrder("search_knowledge", "get_position", "get_resume_profile",
                        "get_application_status", "generate_question_set", "recommend_questions",
                        "create_mock_interview", "generate_briefing");
        assertThat(registry.snapshot().specifications(Scope.PREPARATION))
                .extracting("name")
                .containsExactlyInAnyOrder("search_my_interview_materials", "load_preparation_skill",
                        "build_preparation_plan", "search_public_interview_wiki");
        assertThat(registry.isHighRisk("create_mock_interview")).isTrue();
        assertThat(registry.isHighRisk("search_knowledge")).isFalse();
    }

    @Test
    void 停用内置工具立即从快照移除且可恢复() {
        registry.setBuiltinEnabled("get_position", false);
        assertThat(registry.snapshot().specifications(Scope.ASSISTANT))
                .extracting("name").doesNotContain("get_position");
        assertThat(registry.listTools().stream()
                .filter(view -> view.name().equals("get_position")).findFirst().orElseThrow().enabled()).isFalse();

        registry.setBuiltinEnabled("get_position", true);
        assertThat(registry.snapshot().specifications(Scope.ASSISTANT))
                .extracting("name").contains("get_position");
    }

    @Test
    void 描述覆盖立即生效且清空后恢复默认() {
        String defaultDescription = AgentToolCatalog.get("search_knowledge").description();
        registry.updateBuiltinDescription("search_knowledge", "自定义描述：检索面试资料");
        assertThat(registry.snapshot().find("search_knowledge").description())
                .isEqualTo("自定义描述：检索面试资料");
        registry.updateBuiltinDescription("search_knowledge", "  ");
        assertThat(registry.snapshot().find("search_knowledge").description()).isEqualTo(defaultDescription);
    }

    @Test
    void 自定义工具增删改停与头部加密掩码() {
        AgentToolRegistry.ToolView created = registry.createCustom(new CustomToolCommand(
                "get_company_news", "BOTH", "查询公司最新动态",
                """
                {"type":"object","properties":{"company":{"type":"string","description":"公司名"}},"required":["company"]}
                """, "GET", "http://internal.example/news?company={company}",
                "{\"Authorization\":\"Bearer secret-token\"}", null, 3000, true, false, "测试"));
        assertThat(created.id()).isNotBlank();
        assertThat(created.headersMasked()).contains("Authorization=***oken").doesNotContain("secret-token");
        assertThat(customs.get(created.id()).getHeadersEnc()).isNotBlank().doesNotContain("secret-token");

        assertThat(registry.snapshot().specifications(Scope.ASSISTANT)).extracting("name").contains("get_company_news");
        assertThat(registry.snapshot().specifications(Scope.PREPARATION)).extracting("name").contains("get_company_news");
        assertThat(registry.snapshot().find("get_company_news").custom().headers())
                .containsEntry("Authorization", "Bearer secret-token");

        registry.setCustomEnabled(created.id(), false);
        assertThat(registry.snapshot().specifications(Scope.ASSISTANT))
                .extracting("name").doesNotContain("get_company_news");

        registry.updateCustom(created.id(), new CustomToolCommand("get_company_news", "ASSISTANT",
                "查询公司动态（更新）", "{\"type\":\"object\",\"properties\":{}}", "POST",
                "http://internal.example/news", null, "{\"company\":\"{company}\"}", 4000, true, true, ""));
        assertThat(registry.snapshot().specifications(Scope.PREPARATION))
                .extracting("name").doesNotContain("get_company_news");
        assertThat(registry.isHighRisk("get_company_news")).isTrue();

        registry.deleteCustom(created.id());
        assertThat(registry.snapshot().find("get_company_news")).isNull();
    }

    @Test
    void 非法自定义工具配置被拒绝() {
        CustomToolCommand valid = validCommand("my_custom_tool");
        assertThatThrownBy(() -> registry.createCustom(new CustomToolCommand(
                "get_position", "ASSISTANT", "冲突", valid.parametersSchema(), "POST", valid.url(),
                null, null, null, null, null, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("内置工具冲突");
        assertThatThrownBy(() -> registry.createCustom(new CustomToolCommand(
                "Bad-Name", "ASSISTANT", "非法名称", valid.parametersSchema(), "POST", valid.url(),
                null, null, null, null, null, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("工具名须以小写字母开头");
        assertThatThrownBy(() -> registry.createCustom(new CustomToolCommand(
                "bad_url_tool", "ASSISTANT", "非法地址", valid.parametersSchema(), "POST", "file:///etc/passwd",
                null, null, null, null, null, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("http://");
        assertThatThrownBy(() -> registry.createCustom(new CustomToolCommand(
                "bad_schema_tool", "ASSISTANT", "非法schema", "{\"properties\":{\"a\":{\"type\":\"unknown\"}}}",
                "POST", valid.url(), null, null, null, null, null, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不支持的参数类型");
    }

    @Test
    void JSONSchema正确转换为ToolSpecification() {
        var spec = JsonSchemaCodec.toSpecification("demo", "示例", """
                {"type":"object","properties":{
                  "q":{"type":"string","description":"关键词"},
                  "n":{"type":"integer"},
                  "ratio":{"type":"number"},
                  "ok":{"type":"boolean"},
                  "mode":{"type":"string","enum":["fast","slow"]},
                  "tags":{"type":"array","items":{"type":"string"}},
                  "filter":{"type":"object","properties":{"min":{"type":"integer"}}}
                },"required":["q"]}
                """);
        assertThat(spec.name()).isEqualTo("demo");
        assertThat(spec.parameters().required()).containsExactly("q");
        assertThat(spec.parameters().properties()).containsKeys("q", "n", "ratio", "ok", "mode", "tags", "filter");
    }

    private static CustomToolCommand validCommand(String name) {
        return new CustomToolCommand(name, "ASSISTANT", "描述",
                "{\"type\":\"object\",\"properties\":{}}", "POST", "http://internal.example/tools",
                null, null, 5000, true, false, "");
    }
}
