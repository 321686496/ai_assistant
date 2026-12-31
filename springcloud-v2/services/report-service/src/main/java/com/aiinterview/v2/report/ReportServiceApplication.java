package com.aiinterview.v2.report;

import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.report.client.AiClient;
import com.aiinterview.v2.report.client.InterviewClient;
import com.aiinterview.v2.report.client.KnowledgeClient;
import com.aiinterview.v2.report.client.QuotaClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * report-service 的 AiClient / KnowledgeClient / QuotaClient 与 common-feign 中
 * AiCareerClient / KnowledgeExtractClient / UserAiQuotaClient 同名（contextId 相同），
 * 整包扫描 common.feign 会重复注册 FeignClientSpecification 导致启动失败，故显式列举客户端，
 * 仅额外引入 common-feign 的 CareerInternalClient。新增 Feign 客户端时必须在此登记。
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableFeignClients(clients = {AiClient.class, InterviewClient.class, KnowledgeClient.class,
        QuotaClient.class, CareerInternalClient.class})
public class ReportServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(ReportServiceApplication.class, args);
    }
}
