package com.aiinterview.v2.ai.career;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 降级异常语义锁定：内部 AI 端点失败固定 422（非 5xx），
 * career 侧 CareerAiGateway 捕获 FeignException 后统一走 generated=false + 配额退款。
 */
class CareerAgentExceptionTest {

    @Test
    void 降级异常固定映射422并携带错误码() {
        CareerAgentException e = new CareerAgentException("AI_NOT_CONFIGURED", "未配置模型密钥");
        assertThat(e.getStatus()).isEqualTo(422);
        assertThat(e.getCode()).isEqualTo("AI_NOT_CONFIGURED");
        assertThat(e.getMessage()).isEqualTo("未配置模型密钥");
    }
}
