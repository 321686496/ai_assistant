package com.aiinterview.v2.report;

import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.report.client.AiClient;
import com.aiinterview.v2.report.client.InterviewClient;
import com.aiinterview.v2.report.client.KnowledgeClient;
import com.aiinterview.v2.report.client.QuotaClient;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.EnableFeignClients;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * report-service 的本地客户端与 common-feign 中同名 ai-service / knowledge-service /
 * user-service 客户端 contextId 冲突，必须显式列举客户端而不能整包扫描 common.feign。
 */
class ReportFeignWiringTest {

    @Test
    void 显式登记客户端且不整包扫描commonFeign() {
        EnableFeignClients annotation = ReportServiceApplication.class.getAnnotation(EnableFeignClients.class);
        assertThat(annotation).as("主类缺少 @EnableFeignClients").isNotNull();
        assertThat(annotation.basePackages()).isEmpty();
        assertThat(annotation.clients()).containsExactlyInAnyOrder(
                AiClient.class, InterviewClient.class, KnowledgeClient.class,
                QuotaClient.class, CareerInternalClient.class);
    }
}
