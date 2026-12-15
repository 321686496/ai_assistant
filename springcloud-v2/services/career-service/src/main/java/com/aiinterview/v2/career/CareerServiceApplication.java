package com.aiinterview.v2.career;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 求职管道中枢。common-feign 的内部客户端位于 com.aiinterview.v2.common.feign 包，
 * 默认组件扫描覆盖不到，必须显式加入 basePackages。
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableFeignClients(basePackages = {"com.aiinterview.v2.career", "com.aiinterview.v2.common.feign"})
public class CareerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(CareerServiceApplication.class, args);
    }
}
