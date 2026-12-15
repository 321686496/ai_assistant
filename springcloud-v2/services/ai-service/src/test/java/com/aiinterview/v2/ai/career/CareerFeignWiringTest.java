package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.ai.AiServiceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.EnableFeignClients;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 计划①回执要求：ai-service 主类必须把 com.aiinterview.v2.common.feign 加入
 * @EnableFeignClients basePackages（career 命令 DTO 复用该包的 record，
 * 计划④全局智能体还需 CareerInternalClient/UserAiQuotaClient）。
 */
class CareerFeignWiringTest {

    @Test
    void 主类启用Feign扫描且包含commonFeign包() {
        EnableFeignClients annotation = AiServiceApplication.class.getAnnotation(EnableFeignClients.class);
        assertThat(annotation).as("主类缺少 @EnableFeignClients").isNotNull();
        assertThat(annotation.basePackages()).contains("com.aiinterview.v2.common.feign");
    }
}
