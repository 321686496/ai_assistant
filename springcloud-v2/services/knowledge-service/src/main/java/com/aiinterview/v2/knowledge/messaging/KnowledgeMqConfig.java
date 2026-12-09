package com.aiinterview.v2.knowledge.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "ai.mq.enabled", havingValue = "true")
public class KnowledgeMqConfig {

    @Bean
    public TopicExchange aiEventsExchange(@Value("${ai.mq.exchange:ai.events}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }

    @Bean
    public Queue knowledgeIndexQueue(@Value("${ai.mq.knowledge-queue:knowledge.index}") String queue) {
        return QueueBuilder.durable(queue).build();
    }

    @Bean
    public Binding knowledgeIndexBinding(Queue knowledgeIndexQueue, TopicExchange aiEventsExchange,
                                         @Value("${ai.mq.knowledge-queue:knowledge.index}") String routingKey) {
        return BindingBuilder.bind(knowledgeIndexQueue).to(aiEventsExchange).with(routingKey);
    }
}
