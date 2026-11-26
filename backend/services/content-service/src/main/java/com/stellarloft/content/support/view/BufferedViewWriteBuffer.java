package com.stellarloft.content.support.view;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 浏览写入缓冲实现：Redis 去重 + Redis 计数聚合 + Redis 按日行缓冲，详情页请求路径上<b>零数据库写入</b>。
 *
 * <p>改造前每次「当天首次浏览」= 1 次 INSERT（去重表）+ 1 次热点行 UPDATE；
 * 改造后 = 1 次 {@code SET NX} + 1 次 {@code INCR} + 1 次 {@code SADD}，写库被
 * {@link ViewFlushJob} 按批合并（N 次浏览 → 1 次 UPDATE + 批量 INSERT IGNORE）。
 *
 * <p>故障策略：Redis 抛异常时记一条 WARN（每分钟最多一条）并返回 {@code false}，
 * 即「这次浏览不计数」。宁可少记一次浏览，也不让详情页因为缓存故障报 500——
 * 浏览数是展示型指标，不需要强一致。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "stellar.view", name = "buffered", havingValue = "true", matchIfMissing = true)
public class BufferedViewWriteBuffer implements ViewWriteBuffer {

    /** 日志限流窗口：Redis 长时间不可用时每分钟只留一条 WARN */
    private static final long WARN_INTERVAL_MILLIS = 60_000L;

    private final ViewDeduper deduper;
    private final ViewCounter counter;
    private final ViewDailyBuffer dailyBuffer;
    private final AtomicLong lastWarnAt = new AtomicLong(0L);

    public BufferedViewWriteBuffer(ViewDeduper deduper, ViewCounter counter, ViewDailyBuffer dailyBuffer) {
        this.deduper = deduper;
        this.counter = counter;
        this.dailyBuffer = dailyBuffer;
    }

    @Override
    public boolean recordPostView(long postId, String viewerKey, LocalDate date) {
        return record(ViewKeys.postDedupeKey(postId, viewerKey, date),
                () -> counter.incrementPost(postId),
                () -> dailyBuffer.recordPost(postId, viewerKey, date));
    }

    @Override
    public boolean recordQuestionView(long questionId, String viewerKey, LocalDate date) {
        return record(ViewKeys.questionDedupeKey(questionId, viewerKey, date),
                () -> counter.incrementQuestion(questionId),
                () -> dailyBuffer.recordQuestion(questionId, viewerKey, date));
    }

    private boolean record(String dedupeKey, Runnable increment, Runnable recordDailyRow) {
        try {
            if (!deduper.markFirstView(dedupeKey, ViewKeys.DEDUPE_TTL)) {
                return false;
            }
            increment.run();
            try {
                recordDailyRow.run();
            } catch (RuntimeException e) {
                warnOnce("浏览日行缓冲不可用，本次统计行可能缺失: key={}", dedupeKey, e);
            }
            return true;
        } catch (RuntimeException e) {
            warnOnce("浏览缓冲不可用，本次浏览不计数: key={}", dedupeKey, e);
            return false;
        }
    }

    private void warnOnce(String message, String key, RuntimeException error) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarnAt.compareAndSet(last, now)) {
            log.warn(message + "（err={}）", key, error.toString());
        } else {
            log.debug(message, key, error);
        }
    }
}
