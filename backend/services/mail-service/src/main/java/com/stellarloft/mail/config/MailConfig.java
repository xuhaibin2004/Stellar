package com.stellarloft.mail.config;

import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.EmailSuppressionMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 邮件模块配置：只负责属性注册。
 *
 * <p>{@code @EnableScheduling} 由本模块的 {@code MailSchedulingConfig} 提供，
 * 邮件调度器只加 {@code @Scheduled}，不要在这里重复开启。
 */
@Configuration
@EnableConfigurationProperties(MailProperties.class)
public class MailConfig {

    @Bean
    public Clock mailClock(MailProperties properties) {
        return Clock.system(ZoneId.of(properties.getZoneId()));
    }

    @Bean
    public Gauge mailDeliveryUnknownGauge(EmailOutboxMapper outboxMapper, MeterRegistry registry) {
        return Gauge.builder("stellar.mail.delivery.unknown.current", outboxMapper,
                        mapper -> mapper.countByStatus("DELIVERY_UNKNOWN"))
                .description("等待人工核对的邮件数量")
                .register(registry);
    }

    @Bean
    public Gauge mailExpiredLeaseGauge(EmailOutboxMapper outboxMapper, Clock clock, MeterRegistry registry) {
        return Gauge.builder("stellar.mail.lease.expired.current", outboxMapper,
                        mapper -> mapper.countExpiredLeases(LocalDateTime.now(clock)))
                .description("已过期待恢复的邮件投递租约数量")
                .register(registry);
    }

    @Bean
    public Gauge mailSuppressionGauge(EmailSuppressionMapper suppressionMapper, MeterRegistry registry) {
        return Gauge.builder("stellar.mail.suppression.current", suppressionMapper,
                        mapper -> mapper.selectCount(null))
                .description("当前硬退信抑制地址数量")
                .register(registry);
    }
}
