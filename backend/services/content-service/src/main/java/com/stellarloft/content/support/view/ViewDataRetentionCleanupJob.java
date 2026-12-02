package com.stellarloft.content.support.view;

import com.stellarloft.common.redis.LeaseLock;
import com.stellarloft.content.map.PostViewMapper;
import com.stellarloft.content.map.QuestionViewMapper;
import com.stellarloft.content.map.ViewReceiptMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

@Slf4j
@Component
public class ViewDataRetentionCleanupJob {

    private static final String LOCK_KEY = "stellar:content:view-retention-cleanup:lock";
    private static final int BATCH_SIZE = 500;
    private static final int MAX_BATCHES = 20;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final PostViewMapper postViewMapper;
    private final QuestionViewMapper questionViewMapper;
    private final ViewReceiptMapper receiptMapper;
    private final ObjectProvider<LeaseLock<?>> lockProvider;
    private final int receiptRetentionDays;
    private final int dailyRetentionDays;

    public ViewDataRetentionCleanupJob(PostViewMapper postViewMapper,
                                       QuestionViewMapper questionViewMapper,
                                       ViewReceiptMapper receiptMapper,
                                       ObjectProvider<LeaseLock<?>> lockProvider,
                                       @Value("${stellar.view.receipt-retention-days:14}") int receiptRetentionDays,
                                       @Value("${stellar.view.daily-retention-days:90}") int dailyRetentionDays) {
        this.postViewMapper = postViewMapper;
        this.questionViewMapper = questionViewMapper;
        this.receiptMapper = receiptMapper;
        this.lockProvider = lockProvider;
        this.receiptRetentionDays = Math.max(1, receiptRetentionDays);
        this.dailyRetentionDays = Math.max(90, dailyRetentionDays);
    }

    @Scheduled(cron = "${stellar.view.retention-cleanup-cron:0 15 4 * * *}", zone = "Asia/Shanghai")
    public void cleanup() {
        LeaseLock<?> lock = lockProvider.getIfAvailable();
        if (lock == null) {
            log.warn("浏览数据清理未配置 LeaseLock，本轮跳过");
            return;
        }
        LeaseLock.Lease lease = lock.tryAcquire(LOCK_KEY, Duration.ofMinutes(10)).orElse(null);
        if (lease == null) {
            return;
        }
        try (lease) {
            LocalDateTime receiptCutoff = LocalDateTime.now(ZONE).minusDays(receiptRetentionDays);
            LocalDate dailyCutoff = LocalDate.now(ZONE).minusDays(dailyRetentionDays);
            int receipts = drain(() -> receiptMapper.deleteBefore(receiptCutoff, BATCH_SIZE), lease);
            int posts = drain(() -> postViewMapper.deleteBefore(dailyCutoff, BATCH_SIZE), lease);
            int questions = drain(() -> questionViewMapper.deleteBefore(dailyCutoff, BATCH_SIZE), lease);
            if (receipts + posts + questions > 0) {
                log.info("过期浏览数据清理完成: receipts={}, posts={}, questions={}", receipts, posts, questions);
            }
        }
    }

    private static int drain(java.util.function.IntSupplier delete, LeaseLock.Lease lease) {
        int total = 0;
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            if (!lease.renew()) {
                log.warn("浏览数据清理租约续期失败，本轮停止: deleted={}", total);
                break;
            }
            int deleted = delete.getAsInt();
            total += deleted;
            if (deleted < BATCH_SIZE) {
                break;
            }
        }
        return total;
    }
}
