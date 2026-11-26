package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Outbox 健康检查：存在 FAILED 或最老 PENDING 超过阈值时转 DOWN。
 */
@RequiredArgsConstructor
public class OutboxHealthIndicator implements HealthIndicator {

    private static final List<String> PRODUCERS = List.of("content", "identity", "governance");

    private final OutboxMapper outboxMapper;
    private final OutboxProperties properties;

    @Override
    public Health health() {
        int failed = 0;
        LocalDateTime oldest = null;
        for (String producer : PRODUCERS) {
            failed += outboxMapper.countByStatus(producer, "FAILED");
            LocalDateTime candidate = outboxMapper.oldestPending(producer);
            if (candidate != null && (oldest == null || candidate.isBefore(oldest))) {
                oldest = candidate;
            }
        }
        boolean stale = oldest != null
                && oldest.isBefore(LocalDateTime.now().minusMinutes(properties.getHealthPendingMinutes()));
        Health.Builder builder = failed == 0 && !stale ? Health.up() : Health.down();
        return builder
                .withDetail("failed", failed)
                .withDetail("oldestPending", oldest)
                .build();
    }
}
