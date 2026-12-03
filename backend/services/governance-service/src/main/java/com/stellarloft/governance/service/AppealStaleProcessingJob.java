package com.stellarloft.governance.service;

import com.stellarloft.common.redis.RedisLeaseLock;
import com.stellarloft.governance.map.AppealMapper;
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

/**
 * 申诉 PROCESSING 僵尸行回收任务。
 *
 * <p>「通过」分支的事务边界是「抢占 → 事务外远端联动 → 终态」，进程若在远端调用中途崩溃，
 * 工单会永久停在 PROCESSING：用户看不到结果、管理员也点不动（CAS 只在 PENDING 上成立）。
 * 本任务把超过 {@code stale-minutes}（默认 5 分钟）仍停在 PROCESSING 的行退回 PENDING，
 * 让管理员可以重试。
 *
 * <p>多实例防重依赖 {@link RedisLeaseLock}；Redis 未启用或抖动时<b>降级无锁执行</b>——
 * 回收本身是幂等的条件更新（{@code WHERE status='PROCESSING' AND updated_at < ?}），
 * 多实例并发执行最多是重复 UPDATE 同一批行，不会破坏状态机。
 *
 * <p><b>不写 {@code LIMIT}</b>：{@code UPDATE ... LIMIT} 是 MySQL 方言，H2 {@code MODE=MySQL}
 * 不支持（测试会直接挂）；僵尸行天然极少，全量更新无性能风险。
 */
@Slf4j
@Component
public class AppealStaleProcessingJob {

    /** 多实例互斥键 */
    static final String LOCK_KEY = "stellar:governance:appeal-stale:lock";

    /** 租约 TTL：远大于单次扫描时长，防长执行期间被别的实例抢走 */
    private static final Duration LOCK_TTL = Duration.ofMinutes(2);

    private final AppealMapper appealMapper;
    private final ObjectProvider<RedisLeaseLock> leaseLockProvider;
    private final int staleMinutes;
    private final Clock clock;

    @Autowired
    public AppealStaleProcessingJob(
            AppealMapper appealMapper,
            ObjectProvider<RedisLeaseLock> leaseLockProvider,
            @Value("${stellar.governance.appeal.stale-minutes:5}") int staleMinutes) {
        this(appealMapper, leaseLockProvider, staleMinutes, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    /** 单测装配：固定时钟 + 显式阈值 */
    AppealStaleProcessingJob(AppealMapper appealMapper,
                             ObjectProvider<RedisLeaseLock> leaseLockProvider,
                             int staleMinutes,
                             Clock clock) {
        this.appealMapper = appealMapper;
        this.leaseLockProvider = leaseLockProvider;
        this.staleMinutes = staleMinutes;
        this.clock = clock;
    }

    /**
     * 扫描间隔由 {@code stellar.governance.appeal.stale-scan-interval-ms} 直接读取（默认 60 秒），
     * 不在配置类里再存一份，避免「改了 yml 但任务仍用旧值」的双份真相。
     */
    @Scheduled(fixedDelayString = "${stellar.governance.appeal.stale-scan-interval-ms:60000}")
    public void sweep() {
        LeaseGuard guard = acquire();
        if (guard.skip()) {
            log.debug("申诉僵尸回收已有实例执行，本次跳过");
            return;
        }
        try {
            LocalDateTime now = LocalDateTime.now(clock);
            LocalDateTime staleBefore = now.minusMinutes(staleMinutes);
            int reset = appealMapper.releaseStaleProcessing(staleBefore, now);
            if (reset > 0) {
                log.warn("申诉 PROCESSING 僵尸行已退回 PENDING: count={}, staleBefore={}", reset, staleBefore);
            }
        } catch (RuntimeException e) {
            // 取数 / 更新失败：不让异常冒到调度器，下次调度重试
            log.warn("申诉僵尸回收失败（下次调度重试）: err={}", e.getClass().getSimpleName());
        } finally {
            if (guard.lease() != null) {
                guard.lease().close();
            }
        }
    }

    /** 抢锁三态：有锁 / 降级无锁 / 跳过 */
    private LeaseGuard acquire() {
        RedisLeaseLock lock = leaseLockProvider.getIfAvailable();
        if (lock == null) {
            // 单机或测试环境（stellar.redis.enabled=false）：回收必须照常执行
            return LeaseGuard.degraded();
        }
        try {
            RedisLeaseLock.Lease lease = lock.tryAcquire(LOCK_KEY, LOCK_TTL).orElse(null);
            return lease == null ? LeaseGuard.skipRun() : LeaseGuard.held(lease);
        } catch (RuntimeException e) {
            // Redis 抖动不该卡死回收：降级执行，靠幂等条件更新保证安全
            log.warn("申诉僵尸回收租约获取失败，降级为无锁执行: err={}", e.getClass().getSimpleName());
            return LeaseGuard.degraded();
        }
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
}
