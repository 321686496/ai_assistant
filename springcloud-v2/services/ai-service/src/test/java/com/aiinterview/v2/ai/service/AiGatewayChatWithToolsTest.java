package com.aiinterview.v2.ai.service;

import com.aiinterview.v2.ai.config.AiProperties;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 网关原生工具调用扩展：无密钥确定性失败（有密钥路径依赖真实端点，由集成/冒烟覆盖）。 */
class AiGatewayChatWithToolsTest {

    @Test
    void 未配置模型密钥时抛AiUnavailableException() {
        AiConfigGroupService configService = mock(AiConfigGroupService.class);
        when(configService.modelConfig(ModelRole.chat))
                .thenReturn(new ModelConfig("https://api.openai.com/v1", "", "gpt-4o-mini"));
        AiGateway gateway = new AiGateway(configService, new AiProperties(
                "https://api.openai.com/v1", "", "gpt-4o-mini", null, null, null, null, null));

        assertThatThrownBy(() -> gateway.chatWithTools(List.of(UserMessage.from("你好")), List.of()))
                .isInstanceOf(AiGateway.AiUnavailableException.class)
                .hasMessageContaining("未配置模型密钥");
    }
}
