package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Outbox 批量认领与投递。
 *
 * <p>同一 aggregate_key 只投递最小 id 的未终态行，保证同一用户的声望/计数命令严格保序；
 * 多实例通过条件更新抢占，失败按指数退避重试。
 */
@Slf4j
@RequiredArgsConstructor
public class OutboxDispatcher {

    private static final int MAX_ERROR_LENGTH = 500;

    private final OutboxMapper outboxMapper;
    private final OutboxProperties properties;

    public int dispatchBatch(String producer, OutboxHandler handler) {
        LocalDateTime now = LocalDateTime.now();
        List<Long> ids;
        try {
            outboxMapper.recoverStuck(now, now.minusMinutes(properties.getStuckMinutes()));
            ids = outboxMapper.selectClaimableIds(producer, now, properties.getBatchSize());
        } catch (DataAccessException e) {
            // 迁移未执行 / 数据库瞬断：不影响业务，下一轮继续尝试
            log.warn("Outbox 暂不可用，跳过本轮投递: producer={}, err={}", producer, e.getMessage());
            return 0;
        }
        int delivered = 0;
        for (Long id : ids) {
            String claimId = UUID.randomUUID().toString();
            if (outboxMapper.markSending(id, claimId, LocalDateTime.now()) == 0) {
                continue;
            }
            OutboxMessage message = outboxMapper.selectById(id);
            if (message == null) {
                continue;
            }
            try {
                handler.dispatch(message);
                outboxMapper.markSent(id, LocalDateTime.now());
                delivered++;
            } catch (OutboxDispatchException e) {
                handleFailure(message, e);
            } catch (Exception e) {
                handleFailure(message, OutboxDispatchException.retryable(e.toString()));
            }
        }
        return delivered;
    }

    private void handleFailure(OutboxMessage message, OutboxDispatchException failure) {
        LocalDateTime now = LocalDateTime.now();
        String error = truncate(failure.getMessage());
        if (!failure.isRetryable()) {
            if (failure.isSkippable()) {
                outboxMapper.markSkipped(message.getId(), error, now);
                log.info("Outbox 事件跳过: id={}, topic={}, type={}, reason={}",
                        message.getId(), message.getTopic(), message.getEventType(), error);
            } else {
                outboxMapper.markFailed(message.getId(), error, now);
                log.error("Outbox 事件永久失败: id={}, topic={}, type={}, err={}",
                        message.getId(), message.getTopic(), message.getEventType(), error);
            }
            return;
        }
        int attempts = message.getAttempts() + 1;
        if (attempts >= properties.getMaxAttempts()) {
            outboxMapper.markFailed(message.getId(), error, now);
            log.error("Outbox 事件超过最大重试次数: id={}, topic={}, type={}, attempts={}, err={}",
                    message.getId(), message.getTopic(), message.getEventType(), attempts, error);
            return;
        }
        LocalDateTime nextRetry = now.plus(backoff(attempts));
        outboxMapper.markRetry(message.getId(), attempts, nextRetry, error, now);
        log.warn("Outbox 事件投递失败，稍后重试: id={}, topic={}, type={}, attempts={}, next={}, err={}",
                message.getId(), message.getTopic(), message.getEventType(), attempts, nextRetry, error);
    }

    static Duration backoff(int attempts) {
        return switch (attempts) {
            case 1 -> Duration.ofSeconds(30);
            case 2 -> Duration.ofMinutes(2);
            case 3 -> Duration.ofMinutes(10);
            case 4 -> Duration.ofMinutes(30);
            case 5 -> Duration.ofHours(2);
            default -> Duration.ofHours(6);
        };
    }

    static String truncate(String error) {
        if (error == null) {
            return "unknown";
        }
        return error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
    }
}
