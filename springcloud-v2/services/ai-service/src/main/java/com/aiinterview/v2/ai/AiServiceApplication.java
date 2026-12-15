package com.aiinterview.v2.ai;

import com.aiinterview.v2.ai.config.AiProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

@SpringBootApplication
@EnableDiscoveryClient
@EnableConfigurationProperties(AiProperties.class)
// career 命令 DTO 复用 common-feign 中 AiCareerClient 的 record；扫描 common 包以注册
// 计划①定义的内部客户端（当前未注入则不实例化，计划④按需注入）
@EnableFeignClients(basePackages = {"com.aiinterview.v2.ai", "com.aiinterview.v2.common.feign"})
public class AiServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(AiServiceApplication.class, args);
    }
}
