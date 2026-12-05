package com.stellarloft.identity.outbox;

import com.stellarloft.identity.map.UserMapper;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 投影事件版本号生成器（identity → content 的 {@code USER_PROJECTION_SYNC}）。
 *
 * <p><b>为什么基准取数据库时钟</b>：原实现用 {@code System.currentTimeMillis()}，
 * 多实例部署时各节点时钟存在漂移（NTP 抖动、容器时钟漂移）。时钟慢的节点后更新
 * 却产出更小的 {@code version}，被 content 侧 {@code updateIfNewer} 的
 * {@code version <} 条件丢弃——投影永久停在旧状态（封禁了却还能看到帖子）。
 *
 * <p><b>为什么还要本地自增兜底</b>：DB 时钟只到毫秒，同一毫秒内对同一用户的两次
 * 更新会产出相同 {@code version}，第二次被丢弃。{@code max(dbMillis, previous + 1)}
 * 保证同一实例内严格递增；跨实例的毫秒级碰撞由「同 aggregateKey 严格保序」兜底。
 *
 * <p>刻意做成无状态工具类（传入 mapper）而不是注入式 Bean：{@code UserServiceImpl}
 * 的构造参数被 6 个单测直接 new，加字段会让所有测试跟着改，收益不抵成本。
 */
public final class ProjectionVersionGenerator {

    /** 同一 JVM 内严格递增的兜底序列 */
    private static final AtomicLong LAST = new AtomicLong();

    private ProjectionVersionGenerator() {
    }

    /** 取下一个严格递增的版本号（DB 时钟为基准 + 本地自增兜底） */
    public static long next(UserMapper userMapper) {
        LocalDateTime now = userMapper.selectCurrentTimestamp();
        long dbMillis = now == null
                ? System.currentTimeMillis()
                : now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        return LAST.updateAndGet(previous -> Math.max(dbMillis, previous + 1));
    }
}
