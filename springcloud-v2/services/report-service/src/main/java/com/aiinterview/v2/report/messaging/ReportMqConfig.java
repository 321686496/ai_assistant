package com.aiinterview.v2.report.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 只在 ai.mq.enabled=true 时启用，未部署 broker 的本地环境仍可同步生成。
 */
@Configuration
@ConditionalOnProperty(name = "ai.mq.enabled", havingValue = "true")
public class ReportMqConfig {

    @Bean
    public TopicExchange aiEventsExchange(@Value("${ai.mq.exchange:ai.events}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }

    @Bean
    public Queue reportGenerateQueue(@Value("${ai.mq.report-queue:report.generate}") String queue) {
        return QueueBuilder.durable(queue).build();
    }

    @Bean
    public Binding reportGenerateBinding(Queue reportGenerateQueue, TopicExchange aiEventsExchange,
                                         @Value("${ai.mq.report-queue:report.generate}") String routingKey) {
        return BindingBuilder.bind(reportGenerateQueue).to(aiEventsExchange).with(routingKey);
    }
}
