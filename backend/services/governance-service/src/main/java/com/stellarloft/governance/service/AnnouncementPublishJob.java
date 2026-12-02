package com.stellarloft.governance.service;

import com.stellarloft.common.redis.RedisLeaseLock;
import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.map.AnnouncementMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 公告定时发布到点扫描任务：把 status=SCHEDULED 且 scheduled_publish_at 已到点的公告推入发布。
 *
 * <p>多实例防重依赖 RedisLeaseLock；Redis 未启用或抖动时<b>降级无锁执行</b>——
 * 定时发布不能因为 Redis 故障整体停摆，靠 DB 条件更新
 * {@code WHERE status='SCHEDULED' AND scheduled_publish_at <= now} 保证每条公告仅一个赢家：
 * 并发调用里只有一个条件更新影响 1 行，其余 0 行落败。赢家在同一 REQUIRES_NEW 短事务内
 * 写 ANNOUNCEMENT_AUTO_PUBLISH 审计（操作人=系统约定 ID 0）并在 forcePopup 未过期时
 * 发 ANNOUNCEMENT_POPUP 弹窗事件。
 *
 * <p>游标排水：每批 {@code id > afterId ORDER BY id ASC LIMIT batchSize} 推进，
 * 单条发布失败（坏行）不阻断同批后续公告，游标照样前进，下次调度不会重复扫已处理段。
 */
@Slf4j
@Component
public class AnnouncementPublishJob {

    /** 多实例互斥键 */
    static final String LOCK_KEY = "stellar:governance:announcement-publish:lock";

    /** 租约 TTL：远大于单次扫描时长，防长批执行期间被别的实例抢走 */
    private static final Duration LOCK_TTL = Duration.ofMinutes(2);

    /** 单批扫描条数 */
    static final int BATCH_SIZE = 100;

    private final AnnouncementMapper announcementMapper;
    private final AnnouncementService announcementService;
    private final ObjectProvider<RedisLeaseLock> leaseLockProvider;
    private final Clock clock;

    @Autowired
    public AnnouncementPublishJob(AnnouncementMapper announcementMapper,
                                  AnnouncementService announcementService,
                                  ObjectProvider<RedisLeaseLock> leaseLockProvider) {
        this(announcementMapper, announcementService, leaseLockProvider,
                Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    AnnouncementPublishJob(AnnouncementMapper announcementMapper,
                           AnnouncementService announcementService,
                           ObjectProvider<RedisLeaseLock> leaseLockProvider,
                           Clock clock) {
        this.announcementMapper = announcementMapper;
        this.announcementService = announcementService;
        this.leaseLockProvider = leaseLockProvider;
        this.clock = clock;
    }

    /**
     * 间隔由 {@code stellar.announcement.publish-interval-ms} 直接读取（默认 30 秒），
     * 不在配置类里再存一份，避免「改了 yml 但任务仍用旧值」的双份真相。
     */
    @Scheduled(fixedDelayString = "${stellar.announcement.publish-interval-ms:30000}")
    public void sweep() {
        LeaseGuard guard = acquire();
        if (guard.skip()) {
            log.info("公告定时发布清扫已有实例执行，本次跳过");
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        int published = 0;
        try {
            published = drain(now, guard.lease());
        } catch (RuntimeException e) {
            // 取数失败 / 其它意外：本次放弃，不让异常冒到调度器，下次调度重试
            log.warn("公告定时发布清扫失败（下次调度重试）: err={}", e.getClass().getSimpleName());
        } finally {
            if (guard.lease() != null) {
                guard.lease().close();
            }
        }
        if (published > 0) {
            log.info("公告定时发布完成: published={}", published);
        }
    }

    /**
     * 按游标逐批处理到期公告。
     *
     * @return 本次由当前实例成功发布的条数（输家 / 失败单条不计入）
     */
    private int drain(LocalDateTime now, RedisLeaseLock.Lease lease) {
        long afterId = 0L;
        int total = 0;
        while (true) {
            List<Announcement> due = announcementMapper.selectDueScheduled(now, afterId, BATCH_SIZE);
            if (due == null || due.isEmpty()) {
                return total;
            }
            for (Announcement announcement : due) {
                if (announcement == null || announcement.getId() == null) {
                    continue;
                }
                try {
                    // 返回 false = 输家（另一实例已发布），不抛错也不计入
                    if (announcementService.publishDueById(announcement.getId(), now)) {
                        total++;
                    }
                } catch (RuntimeException e) {
                    // 单条隔离：某条公告处理失败不能让同批后面的公告都被跳过
                    log.warn("公告到点发布单条失败，跳过: announcementId={}, err={}",
                            announcement.getId(), e.getClass().getSimpleName());
                }
            }
            if (due.size() < BATCH_SIZE) {
                return total;
            }
            afterId = due.get(due.size() - 1).getId();
            if (lease != null) {
                boolean renewed;
                try {
                    renewed = lease.renew();
                } catch (RuntimeException e) {
                    renewed = false;
                }
                if (!renewed) {
                    // 丢锁即停：避免与持有新租约的实例双跑
                    log.warn("公告定时发布租约续期失败，中止后续批次: afterId={}", afterId);
                    return total;
                }
            }
        }
    }

    /** 抢锁三态：有锁 / 降级无锁 / 跳过 */
    private LeaseGuard acquire() {
        RedisLeaseLock lock = leaseLockProvider.getIfAvailable();
        if (lock == null) {
            // 单机或测试环境（stellar.redis.enabled=false）：定时发布必须照常执行
            return LeaseGuard.degraded();
        }
        try {
            RedisLeaseLock.Lease lease = lock.tryAcquire(LOCK_KEY, LOCK_TTL).orElse(null);
            return lease == null ? LeaseGuard.skipRun() : LeaseGuard.held(lease);
        } catch (RuntimeException e) {
            // Redis 抖动不该卡死定时发布：降级执行，靠 DB 条件更新保证唯一赢家
            log.warn("公告定时发布租约获取失败，降级为无锁执行: err={}", e.getClass().getSimpleName());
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
