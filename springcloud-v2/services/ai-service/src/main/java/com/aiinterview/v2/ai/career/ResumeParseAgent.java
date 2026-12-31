package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * 简历解析 Agent：简历原文 → profileJson（教育/经历/项目/技能/亮点/风险点）。
 * 输出 schema 见本计划 Produces 第 2.1 节；career 侧把 data 整体落库为 Resume.profileJson。
 */
@Service
public class ResumeParseAgent {

    static final String SKILL = "resume-parse";
    /**
     * 输出上限：推理模型（如 glm-5.3-flash）的思考过程会占用输出 token，
     * 档案需输出 7 个字段且经历/项目/技能数组较长，2000 容易截断导致 JSON 不闭合，
     * 进而触发 jsonMode 重试（耗时翻倍）后仍失败。与批改 Agent 同理留足预算。
     */
    static final int MAX_TOKENS = 4000;
    /** 简历原文进入提示词的最大字符数，超出部分截断。 */
    static final int MAX_RAW_TEXT_CHARS = 30_000;

    private final CareerAgentSupport support;

    public ResumeParseAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode parse(AiCareerClient.ResumeParseCommand command) {
        if (command == null || command.rawText() == null || command.rawText().isBlank()) {
            throw new CareerAgentException("EMPTY_RESUME_TEXT", "简历原文为空，无法解析档案");
        }
        String userBlock = """
                请解析以下简历原文，输出 profileJson。

                简历原文：
                %s""".formatted(CareerAgentSupport.truncate(command.rawText(), MAX_RAW_TEXT_CHARS));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
