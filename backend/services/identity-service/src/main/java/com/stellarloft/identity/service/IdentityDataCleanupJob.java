package com.stellarloft.identity.service;

import com.stellarloft.common.redis.RedisLeaseLock;
import com.stellarloft.identity.map.LoginAuditMapper;
import com.stellarloft.identity.map.UserTokenMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.function.BiFunction;

/**
 * 会话与审计数据清理任务。多实例通过 Redis 租约互斥，单类删除按 id 小批量循环并限制批次数。
 */
@Slf4j
@Component
public class IdentityDataCleanupJob {

    private static final String LOCK_KEY = "stellar:identity:data-cleanup:lock";

    private final UserTokenMapper userTokenMapper;
    private final LoginAuditMapper loginAuditMapper;
    private final ObjectProvider<RedisLeaseLock> leaseLockProvider;
    private final Clock clock;

    @Autowired
    public IdentityDataCleanupJob(UserTokenMapper userTokenMapper, LoginAuditMapper loginAuditMapper,
                                  ObjectProvider<RedisLeaseLock> leaseLockProvider) {
        this(userTokenMapper, loginAuditMapper, leaseLockProvider, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    IdentityDataCleanupJob(UserTokenMapper userTokenMapper, LoginAuditMapper loginAuditMapper,
                           ObjectProvider<RedisLeaseLock> leaseLockProvider, Clock clock) {
        this.userTokenMapper = userTokenMapper;
        this.loginAuditMapper = loginAuditMapper;
        this.leaseLockProvider = leaseLockProvider;
        this.clock = clock;
    }

    /** 令牌保留天数：过期/吊销后再留几天便于排查「为什么被踢」 */
    @Value("${stellar.token-cleanup.retention-days:7}")
    private int tokenRetentionDays;

    /** 审计保留天数 */
    @Value("${stellar.audit.login-retention-days:30}")
    private int auditRetentionDays;

    @Value("${stellar.token-cleanup.batch-size:500}")
    private int batchSize;

    @Value("${stellar.token-cleanup.max-batches:20}")
    private int maxBatches;

    @Value("${stellar.token-cleanup.lock-ttl:PT5M}")
    private Duration lockTtl;

    @Scheduled(cron = "${stellar.token-cleanup.cron:0 20 3 * * *}", zone = "Asia/Shanghai")
    public void cleanup() {
        RedisLeaseLock leaseLock = leaseLockProvider.getIfAvailable();
        if (leaseLock == null) {
            log.warn("Redis 租约锁不可用，跳过身份数据清理");
            return;
        }
        final RedisLeaseLock.Lease lease;
        try {
            lease = leaseLock.tryAcquire(LOCK_KEY, lockTtl).orElse(null);
        } catch (RuntimeException e) {
            log.warn("Redis 租约锁获取失败，跳过身份数据清理: err={}", e.getClass().getSimpleName());
            return;
        }
        if (lease == null) {
            log.info("身份数据清理已有实例执行，本次跳过");
            return;
        }

        LocalDateTime now = LocalDateTime.now(clock);
        try (lease) {
            try {
                int expired = deleteBatches(now.minusDays(tokenRetentionDays),
                        userTokenMapper::deleteExpired, lease);
                int revoked = deleteBatches(now.minusDays(tokenRetentionDays),
                        userTokenMapper::deleteRevoked, lease);
                log.info("令牌清理完成: expired={}, revoked={}, retentionDays={}",
                        expired, revoked, tokenRetentionDays);
            } catch (LeaseLostException e) {
                log.warn("身份数据清理租约已失效，停止后续批次: err={}", e.getMessage());
                return;
            } catch (RuntimeException e) {
                log.warn("令牌清理失败（下次调度重试）: err={}", e.getClass().getSimpleName());
            }
            try {
                int audits = deleteBatches(now.minusDays(auditRetentionDays),
                        loginAuditMapper::deleteOlderThan, lease);
                log.info("登录审计清理完成: rows={}, retentionDays={}", audits, auditRetentionDays);
            } catch (LeaseLostException e) {
                log.warn("身份数据清理租约已失效，停止审计批次: err={}", e.getMessage());
            } catch (RuntimeException e) {
                log.warn("登录审计清理失败（下次调度重试）: err={}", e.getClass().getSimpleName());
            }
        }
    }

    private int deleteBatches(LocalDateTime before, BiFunction<LocalDateTime, Integer, Integer> delete,
                              RedisLeaseLock.Lease lease) {
        int limit = Math.max(1, batchSize);
        int batches = Math.max(1, maxBatches);
        int total = 0;
        for (int batch = 0; batch < batches; batch++) {
            int deleted = delete.apply(before, limit);
            total += deleted;
            if (deleted < limit) {
                return total;
            }
            if (batch + 1 < batches) {
                try {
                    if (!lease.renew()) {
                        throw new LeaseLostException("租约续期失败");
                    }
                } catch (LeaseLostException e) {
                    throw e;
                } catch (RuntimeException e) {
                    throw new LeaseLostException("租约续期调用失败");
                }
            }
        }
        log.warn("身份数据清理达到最大批次数，剩余数据留待下次调度: batches={}, batchSize={}", batches, limit);
        return total;
    }

    private static final class LeaseLostException extends RuntimeException {
        private LeaseLostException(String message) {
            super(message);
        }
    }
}
