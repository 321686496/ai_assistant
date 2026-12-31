package com.aiinterview.v2.question;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 题库与刷题服务。common-feign 的内部客户端位于 com.aiinterview.v2.common.feign 包，
 * 默认组件扫描覆盖不到，必须显式加入 basePackages。
 */
@SpringBootApplication
@EnableDiscoveryClient
@org.springframework.scheduling.annotation.EnableScheduling
@EnableFeignClients(basePackages = {"com.aiinterview.v2.question", "com.aiinterview.v2.common.feign"})
public class QuestionServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(QuestionServiceApplication.class, args);
    }
}
