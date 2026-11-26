package com.stellarloft.identity.service;

import com.stellarloft.common.redis.RedisLeaseLock;
import com.stellarloft.identity.config.PunishmentExpiryProperties;
import com.stellarloft.identity.map.UserMapper;
import io.micrometer.core.instrument.Metrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Predicate;

/**
 * 兜底清扫到期封禁与到期禁言：即使没有任何请求触发惰性解除，也会在 1 分钟内恢复。
 *
 * <p><b>为什么不能照抄 {@code IdentityDataCleanupJob} 的锁策略</b>：清理任务抢不到 Redis 租约可以
 * 直接跳过（数据晚一天删没有业务影响），但解封不能停——Redis 未启用或抖动时如果也跳过，
 * 单机部署与 Redis 故障期间所有到期账号都解不开。因此这里的策略是：
 * <ul>
 *   <li>没有 {@link RedisLeaseLock}（{@code stellar.redis.enabled=false}）→ <b>降级无锁执行</b>；</li>
 *   <li>获取锁抛异常（Redis 瞬断）→ WARN 后<b>降级无锁执行</b>；</li>
 *   <li>锁被其它实例持有 → 正常跳过（说明确实有人在扫）。</li>
 * </ul>
 * 无锁并发不会造成重复解除：{@link UserPunishmentExpiryService} 的条件更新以影响行数为唯一赢家闸门。
 *
 * <p><b>游标排水</b>：每批用 {@code id > lastId ORDER BY id LIMIT batchSize} 推进，而不是每轮从头
 * {@code LIMIT}。原因见 {@code UserMapper.selectExpiredBanIds} 的注释：处理失败的坏行会一直留在
 * 结果集里，从头取会让它永久占住队首，后面的用户永远轮不到。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserPunishmentExpiryJob {

    /** 多实例互斥键；与 data-cleanup 的键刻意分开，两类任务互不阻塞 */
    static final String LOCK_KEY = "stellar:identity:punishment-expiry:lock";

    private static final String KIND_BAN = "ban";
    private static final String KIND_MUTE = "mute";

    private final UserMapper userMapper;
    private final UserPunishmentExpiryService expiryService;
    private final PunishmentExpiryProperties properties;
    private final ObjectProvider<RedisLeaseLock> leaseLockProvider;
    private final Clock clock;

    /**
     * 间隔由 {@code stellar.punishment-expiry.fixed-delay-ms} 直接读取（默认 60 秒），
     * 不在属性类里再存一份，避免「改了 yml 但任务仍用旧值」的双份真相。
     */
    @Scheduled(fixedDelayString = "${stellar.punishment-expiry.fixed-delay-ms:60000}")
    public void sweep() {
        if (!properties.isEnabled()) {
            return;
        }
        LeaseGuard guard = acquire();
        if (guard.skip()) {
            log.info("到期解封/解禁清扫已有实例执行，本次跳过");
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        int bans = 0;
        int mutes = 0;
        try {
            bans = drain(KIND_BAN, now,
                    userMapper::selectExpiredBanIds, expiryService::expireBanIfNeeded, guard.lease());
            mutes = drain(KIND_MUTE, now,
                    userMapper::selectExpiredMuteIds, expiryService::expireMuteIfNeeded, guard.lease());
        } catch (LeaseLostException e) {
            log.warn("到期解封/解禁租约已失效，中止后续批次: err={}", e.getMessage());
        } catch (RuntimeException e) {
            log.warn("到期解封/解禁清扫失败（下次调度重试）: err={}", e.getClass().getSimpleName());
        } finally {
            if (guard.lease() != null) {
                guard.lease().close();
            }
        }
        if (bans > 0 || mutes > 0) {
            log.info("到期处罚自动解除: unban={}, unmute={}", bans, mutes);
        }
    }

    /**
     * 按游标逐批处理一类到期记录。
     *
     * @return 成功解除的条数（单条失败不计入，但会计错误指标且不阻断同批后续）
     */
    private int drain(String kind, LocalDateTime now, CursorFetcher fetcher,
                      Predicate<Long> handler, RedisLeaseLock.Lease lease) {
        int batchSize = properties.getBatchSize();
        int maxBatches = properties.getMaxBatches();
        long lastId = 0L;
        int total = 0;
        for (int batch = 0; batch < maxBatches; batch++) {
            List<Long> ids;
            try {
                ids = fetcher.fetch(now, lastId, batchSize);
            } catch (DataAccessException e) {
                // 缺表 / 连接不可用：本次放弃该类，不拖累另一类，也不让异常冒到调度器
                log.warn("到期{}清扫取数失败（下次调度重试）: {}", label(kind), e.getMessage());
                return total;
            }
            if (ids == null || ids.isEmpty()) {
                return total;
            }
            for (Long id : ids) {
                if (id == null) {
                    continue;
                }
                try {
                    if (handler.test(id)) {
                        total++;
                    }
                } catch (RuntimeException e) {
                    // 单条隔离：某个用户处理失败不能让同批后面的用户都被跳过
                    Metrics.counter(UserPunishmentExpiryService.METRIC_ERRORS, "type", kind).increment();
                    log.warn("到期{}解除单条失败，跳过该用户: userId={}, err={}",
                            label(kind), id, e.getClass().getSimpleName());
                }
            }
            if (ids.size() < batchSize) {
                return total;
            }
            lastId = ids.get(ids.size() - 1);
            if (batch + 1 < maxBatches && lease != null) {
                boolean renewed;
                try {
                    renewed = lease.renew();
                } catch (RuntimeException e) {
                    renewed = false;
                }
                if (!renewed) {
                    throw new LeaseLostException("租约续期失败: kind=" + kind + ", lastId=" + lastId);
                }
            }
        }
        log.warn("到期{}清扫达到最大批次数，剩余数据留待下次调度: maxBatches={}, batchSize={}",
                label(kind), maxBatches, batchSize);
        return total;
    }

    /** 抢锁三态：有锁 / 降级无锁 / 跳过 */
    private LeaseGuard acquire() {
        RedisLeaseLock lock = leaseLockProvider.getIfAvailable();
        if (lock == null) {
            // 单机或测试环境（stellar.redis.enabled=false）：必须照常解除，不能跳过
            return LeaseGuard.degraded();
        }
        try {
            RedisLeaseLock.Lease lease = lock.tryAcquire(LOCK_KEY, properties.getLockTtl()).orElse(null);
            return lease == null ? LeaseGuard.skipRun() : LeaseGuard.held(lease);
        } catch (RuntimeException e) {
            // Redis 抖动不该卡死全站解封：降级执行，靠 DB 条件更新保证幂等
            log.warn("到期解封租约获取失败，降级为无锁执行: err={}", e.getClass().getSimpleName());
            return LeaseGuard.degraded();
        }
    }

    private static String label(String kind) {
        return KIND_BAN.equals(kind) ? "封禁" : "禁言";
    }

    /** 游标取数（now, 上一批最后一条 id, 单批上限） */
    @FunctionalInterface
    private interface CursorFetcher {
        List<Long> fetch(LocalDateTime now, long afterId, int limit);
    }

    /** 租约三态；{@code skip=true} 表示另一个实例正在扫，本次直接返回 */
    private record LeaseGuard(RedisLeaseLock.Lease lease, boolean skip) {

        static LeaseGuard held(RedisLeaseLock.Lease lease) {
            return new LeaseGuard(lease, false);
        }

        /** 无锁执行（Redis 未启用或瞬时不可用） */
        static LeaseGuard degraded() {
            return new LeaseGuard(null, false);
        }

        static LeaseGuard skipRun() {
            return new LeaseGuard(null, true);
        }
    }

    private static final class LeaseLostException extends RuntimeException {
        private LeaseLostException(String message) {
            super(message);
        }
    }
}
