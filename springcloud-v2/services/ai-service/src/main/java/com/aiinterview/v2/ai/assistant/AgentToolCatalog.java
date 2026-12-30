package com.aiinterview.v2.ai.assistant;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置工具元数据目录（代码级单一事实来源）。
 * 后台仅持久化启用开关与描述覆盖，工具名、参数 Schema、高危标记由代码定义，避免误改破坏执行契约。
 */
public final class AgentToolCatalog {

    public enum Scope {
        ASSISTANT, PREPARATION, BOTH
    }

    public record BuiltinTool(String name, Scope scope, String description,
                              String parametersSchema, boolean highRisk) {
    }

    private static final Map<String, BuiltinTool> BUILTINS = new LinkedHashMap<>();

    static {
        // ---------- 全局 AI 助手（8 个） ----------
        register(new BuiltinTool("search_knowledge", Scope.ASSISTANT,
                "搜索当前用户的面试知识库资料，返回可引用的资料片段",
                """
                {"type":"object","properties":{
                  "query":{"type":"string","description":"要搜索的主题、问题或关键词"},
                  "topK":{"type":"integer","description":"返回条数，1~10，缺省 5"}
                },"required":["query"]}
                """, false));
        register(new BuiltinTool("get_position", Scope.ASSISTANT,
                "查询职位详情与 AI 解析结果（职责/要求/技术栈/考察点/与简历匹配度）",
                """
                {"type":"object","properties":{
                  "positionId":{"type":"string","description":"职位 id"}
                },"required":["positionId"]}
                """, false));
        register(new BuiltinTool("get_resume_profile", Scope.ASSISTANT,
                "查询简历结构化档案（教育/经历/项目/技能/亮点/风险点）",
                """
                {"type":"object","properties":{
                  "resumeId":{"type":"string","description":"简历 id"}
                },"required":["resumeId"]}
                """, false));
        register(new BuiltinTool("get_application_status", Scope.ASSISTANT,
                "查询求职申请进度；不传 applicationId 时返回全部申请摘要列表",
                """
                {"type":"object","properties":{
                  "applicationId":{"type":"string","description":"申请 id；不传时返回全部申请摘要列表"}
                }}
                """, false));
        register(new BuiltinTool("generate_question_set", Scope.ASSISTANT,
                "按职位/简历上下文生成一组刷题题并创建刷题会话（会扣减 AI 生题配额）",
                """
                {"type":"object","properties":{
                  "positionId":{"type":"string","description":"职位 id，可选"},
                  "resumeId":{"type":"string","description":"简历 id，可选"},
                  "topic":{"type":"string","description":"用户指定的出题主题/技术方向，如 Python、Spring Boot、JVM，可选"},
                  "count":{"type":"integer","description":"期望题数，1~10，缺省 5"},
                  "types":{"type":"array","description":"期望题型：CONCEPT/CODING/SYSTEM_DESIGN/PROJECT/BEHAVIOR，可省略",
                    "items":{"type":"string"}}
                }}
                """, false));
        register(new BuiltinTool("recommend_questions", Scope.ASSISTANT,
                "按职位与简历标签从题库推荐已有题目",
                """
                {"type":"object","properties":{
                  "positionId":{"type":"string","description":"职位 id，可选"},
                  "resumeId":{"type":"string","description":"简历 id，可选"},
                  "size":{"type":"integer","description":"推荐题数，1~20，缺省 10"}
                }}
                """, false));
        register(new BuiltinTool("create_mock_interview", Scope.ASSISTANT,
                "为指定申请/轮次创建模拟面试；该操作需要用户在确认卡片上确认后才会执行",
                """
                {"type":"object","properties":{
                  "applicationId":{"type":"string","description":"申请 id，可选（关联申请）"},
                  "roundId":{"type":"string","description":"轮次 id，可选（关联轮次）"},
                  "scenarioId":{"type":"string","description":"面试场景 id，可选"},
                  "title":{"type":"string","description":"面试标题，可选"}
                }}
                """, true));
        register(new BuiltinTool("generate_briefing", Scope.ASSISTANT,
                "为某个面试轮次生成前情提要（公司速览/高频问题预测/自我介绍要点）",
                """
                {"type":"object","properties":{
                  "applicationId":{"type":"string","description":"申请 id"},
                  "roundId":{"type":"string","description":"轮次 id"}
                },"required":["applicationId","roundId"]}
                """, false));

        // ---------- 面试准备助手（3 个内置 + 1 个 MCP 发现） ----------
        register(new BuiltinTool("search_my_interview_materials", Scope.PREPARATION,
                "搜索当前用户自己的面试资料，并返回可引用的资料来源",
                """
                {"type":"object","properties":{
                  "query":{"type":"string","description":"要搜索的面试主题、问题或技能"}
                },"required":["query"]}
                """, false));
        register(new BuiltinTool("load_preparation_skill", Scope.PREPARATION,
                "加载允许的面试准备技能文档",
                """
                {"type":"object","properties":{
                  "id":{"type":"string","description":"backend-interview 或 project-retrospective"}
                },"required":["id"]}
                """, false));
        register(new BuiltinTool("build_preparation_plan", Scope.PREPARATION,
                "根据岗位、备考天数和薄弱项生成结构化每日计划，字段不全时返回待澄清项",
                """
                {"type":"object","properties":{
                  "role":{"type":"string","description":"目标岗位"},
                  "days":{"type":"integer","description":"备考天数"},
                  "weaknesses":{"type":"array","description":"薄弱项列表","items":{"type":"string"}}
                }}
                """, false));
        register(new BuiltinTool("search_public_interview_wiki", Scope.PREPARATION,
                "检索全局面试知识 Wiki（MCP 动态发现工具）",
                """
                {"type":"object","properties":{
                  "query":{"type":"string","description":"要检索的面试主题或问题"}
                },"required":["query"]}
                """, false));
    }

    private AgentToolCatalog() {
    }

    private static void register(BuiltinTool tool) {
        BUILTINS.put(tool.name(), tool);
    }

    public static Map<String, BuiltinTool> all() {
        return BUILTINS;
    }

    public static BuiltinTool get(String name) {
        return BUILTINS.get(name);
    }

    public static List<BuiltinTool> list() {
        return List.copyOf(BUILTINS.values());
    }
}
