package com.stellarloft.common.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.outbox.map.OutboxMapper;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Outbox 基础设施装配。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxConfiguration {

    @Bean
    public OutboxWriter outboxWriter(OutboxMapper outboxMapper, ObjectMapper objectMapper) {
        return new OutboxWriter(outboxMapper, objectMapper);
    }

    @Bean
    public InboxGuard inboxGuard(OutboxMapper outboxMapper) {
        return new InboxGuard(outboxMapper);
    }

    @Bean
    public OutboxDispatcher outboxDispatcher(OutboxMapper outboxMapper, OutboxProperties properties) {
        return new OutboxDispatcher(outboxMapper, properties);
    }

    @Bean
    public OutboxRetentionCleaner outboxRetentionCleaner(OutboxMapper outboxMapper, OutboxProperties properties) {
        return new OutboxRetentionCleaner(outboxMapper, properties);
    }

    @Bean
    @ConditionalOnClass(HealthIndicator.class)
    public OutboxHealthIndicator outboxHealthIndicator(OutboxMapper outboxMapper,
                                                       OutboxProperties properties) {
        return new OutboxHealthIndicator(outboxMapper, properties);
    }
}
