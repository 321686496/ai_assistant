package com.aiinterview.v2.career.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 简历异步解析线程池：容量刻意保守，避免上传洪峰拖垮下游 Feign。
 */
@Configuration
@EnableAsync
public class CareerAsyncConfig {

    @Bean(name = "careerParseExecutor")
    public ThreadPoolTaskExecutor careerParseExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("career-parse-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.initialize();
        return executor;
    }
}
