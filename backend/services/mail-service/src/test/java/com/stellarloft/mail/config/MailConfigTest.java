package com.stellarloft.mail.config;

import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.EmailSuppressionMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MailConfigTest {

    @Test
    void defaultsToShanghaiClock() {
        MailProperties properties = new MailProperties();
        Clock clock = new MailConfig().mailClock(properties);

        assertThat(properties.getZoneId()).isEqualTo("Asia/Shanghai");
        assertThat(clock.getZone()).isEqualTo(ZoneId.of("Asia/Shanghai"));
    }

    @Test
    void exposesUnknownLeaseAndSuppressionGauges() {
        MailConfig config = new MailConfig();
        EmailOutboxMapper outboxMapper = mock(EmailOutboxMapper.class);
        EmailSuppressionMapper suppressionMapper = mock(EmailSuppressionMapper.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Clock clock = Clock.system(ZoneId.of("Asia/Shanghai"));
        when(outboxMapper.countByStatus("DELIVERY_UNKNOWN")).thenReturn(3L);
        when(outboxMapper.countExpiredLeases(any())).thenReturn(2L);
        when(suppressionMapper.selectCount(null)).thenReturn(5L);

        config.mailDeliveryUnknownGauge(outboxMapper, registry);
        config.mailExpiredLeaseGauge(outboxMapper, clock, registry);
        config.mailSuppressionGauge(suppressionMapper, registry);

        assertThat(registry.get("stellar.mail.delivery.unknown.current").gauge().value()).isEqualTo(3);
        assertThat(registry.get("stellar.mail.lease.expired.current").gauge().value()).isEqualTo(2);
        assertThat(registry.get("stellar.mail.suppression.current").gauge().value()).isEqualTo(5);
    }

    @Test
    void rejectsInvalidZoneAndLeaseConfiguration() {
        MailProperties properties = new MailProperties();
        properties.setZoneId("Not/AZone");
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalStateException.class);

        properties = new MailProperties();
        properties.setLeaseRenewIntervalMs(properties.getLeaseMs());
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalStateException.class);
    }
}
