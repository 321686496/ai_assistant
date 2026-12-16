package com.aiinterview.v2.interview;

import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.interview.client.AiClient;
import com.aiinterview.v2.interview.client.KnowledgeClient;
import com.aiinterview.v2.interview.client.ReportClient;
import com.aiinterview.v2.interview.client.UserQuotaClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * interview-service 的 ai-service / knowledge-service / user-service 客户端与 common-feign 中
 * AiCareerClient / KnowledgeExtractClient / UserAiQuotaClient 同名（contextId 相同），整包扫描
 * common.feign 会重复注册 FeignClientSpecification 导致启动失败，故显式列举客户端，
 * 仅额外引入 common-feign 的 CareerInternalClient。新增 Feign 客户端时必须在此登记。
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableFeignClients(clients = {AiClient.class, KnowledgeClient.class, ReportClient.class,
        UserQuotaClient.class, CareerInternalClient.class})
public class InterviewServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(InterviewServiceApplication.class, args);
    }
}
