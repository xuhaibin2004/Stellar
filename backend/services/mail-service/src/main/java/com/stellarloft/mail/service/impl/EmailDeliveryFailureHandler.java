package com.stellarloft.mail.service.impl;

import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.domain.service.MailBackoff;
import com.stellarloft.mail.domain.service.MailBounceClassifier;
import com.stellarloft.mail.domain.service.MailErrors;
import com.stellarloft.mail.domain.service.MailStatus;
import com.stellarloft.mail.domain.service.MailTransportException;
import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.service.EmailSuppressionService;
import com.stellarloft.mail.support.MailMetrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 单封失败处理；硬退信状态与 suppression 在同一本地事务提交。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmailDeliveryFailureHandler {

    public enum Result {
        RETRIED, UNKNOWN, FAILED
    }

    private final EmailOutboxMapper outboxMapper;
    private final EmailSuppressionService suppressionService;
    private final MailProperties properties;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Result handle(EmailOutbox row, String claimToken, Exception error,
                         boolean deliveryStarted, LocalDateTime now) {
        int attempts = row.getAttempts() == null ? 0 : row.getAttempts();
        String lastError = MailErrors.sanitize(error, row.getToEmail());
        if (MailBounceClassifier.isPermanent(error)) {
            if (outboxMapper.markPermanentFailure(row.getId(), claimToken, attempts, lastError, now) > 0) {
                suppressionService.recordBounce(row.getToEmail(), row.getUserId(), row.getId());
            }
            log.warn("邮件硬退信: outboxId={}, attempts={}, error={}",
                    row.getId(), attempts, error.getClass().getSimpleName());
            return Result.FAILED;
        }
        if (deliveryStarted && !explicitlyNotAccepted(error)) {
            int updated = outboxMapper.markUnknown(row.getId(), claimToken, lastError, now);
            MailMetrics.deliveryUnknown();
            MailMetrics.deliveryUnknownWrite(updated > 0);
            log.warn("邮件投递结果未知: outboxId={}, attempts={}, updated={}, error={}",
                    row.getId(), attempts, updated, error.getClass().getSimpleName());
            return Result.UNKNOWN;
        }
        boolean exhausted = attempts >= properties.getMaxAttempts();
        String status = exhausted ? MailStatus.FAILED : MailStatus.PENDING;
        LocalDateTime next = exhausted ? now : now.plus(MailBackoff.afterAttempt(attempts));
        outboxMapper.markRetry(row.getId(), claimToken, status, attempts, next, lastError, now);
        log.warn("邮件投递失败: outboxId={}, attempts={}, status={}, error={}",
                row.getId(), attempts, status, error.getClass().getSimpleName());
        return Result.RETRIED;
    }

    private static boolean explicitlyNotAccepted(Exception error) {
        return error instanceof MailTransportException transportException
                && transportException.acceptance() == MailTransportException.Acceptance.NOT_ACCEPTED;
    }
}
