package com.stellarloft.content.support.view;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.stellarloft.common.redis.InMemoryLeaseLock;
import com.stellarloft.common.redis.LeaseLock;
import com.stellarloft.content.entity.PostViewDaily;
import com.stellarloft.content.entity.QuestionViewDaily;
import com.stellarloft.content.map.PostMapper;
import com.stellarloft.content.map.PostViewMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.map.QuestionViewMapper;
import com.stellarloft.content.map.ViewReceiptMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
public class ViewFlushJob {

    private static final int BATCH_SIZE = 500;
    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(30);

    private final ViewCounter counter;
    private final ViewDailyBuffer dailyBuffer;
    private final PostMapper postMapper;
    private final QuestionMapper questionMapper;
    private final PostViewMapper postViewMapper;
    private final QuestionViewMapper questionViewMapper;
    private final ViewReceiptMapper receiptMapper;
    private final TransactionTemplate transactionTemplate;
    private final ViewMetrics metrics;
    private final Object flushMonitor = new Object();
    private final AtomicBoolean closing = new AtomicBoolean();
    private final AtomicBoolean flushQueued = new AtomicBoolean();
    private final ThreadPoolExecutor flushExecutor;
    private final Duration shutdownTimeout;
    private final LeaseLock<?> leaseLock;

    public ViewFlushJob(ViewCounter counter,
                        ViewDailyBuffer dailyBuffer,
                        PostMapper postMapper,
                        QuestionMapper questionMapper,
                        PostViewMapper postViewMapper,
                        QuestionViewMapper questionViewMapper,
                        ViewReceiptMapper receiptMapper,
                        PlatformTransactionManager transactionManager) {
        this(counter, dailyBuffer, postMapper, questionMapper, postViewMapper, questionViewMapper,
                receiptMapper, transactionManager, SHUTDOWN_TIMEOUT);
    }

    public ViewFlushJob(ViewCounter counter,
                        ViewDailyBuffer dailyBuffer,
                        PostMapper postMapper,
                        QuestionMapper questionMapper,
                        PostViewMapper postViewMapper,
                        QuestionViewMapper questionViewMapper,
                        ViewReceiptMapper receiptMapper,
                        PlatformTransactionManager transactionManager,
                        MeterRegistry meterRegistry) {
        this(counter, dailyBuffer, postMapper, questionMapper, postViewMapper, questionViewMapper,
                receiptMapper, transactionManager, SHUTDOWN_TIMEOUT, meterRegistry);
    }

    ViewFlushJob(ViewCounter counter,
                 ViewDailyBuffer dailyBuffer,
                 PostMapper postMapper,
                 QuestionMapper questionMapper,
                 PostViewMapper postViewMapper,
                 QuestionViewMapper questionViewMapper,
                 ViewReceiptMapper receiptMapper,
                 PlatformTransactionManager transactionManager,
                 Duration shutdownTimeout) {
        this(counter, dailyBuffer, postMapper, questionMapper, postViewMapper, questionViewMapper,
                receiptMapper, transactionManager, shutdownTimeout, new SimpleMeterRegistry());
    }

    ViewFlushJob(ViewCounter counter,
                 ViewDailyBuffer dailyBuffer,
                 PostMapper postMapper,
                 QuestionMapper questionMapper,
                 PostViewMapper postViewMapper,
                 QuestionViewMapper questionViewMapper,
                 ViewReceiptMapper receiptMapper,
                 PlatformTransactionManager transactionManager,
                 Duration shutdownTimeout,
                 MeterRegistry meterRegistry) {
        this(counter, dailyBuffer, postMapper, questionMapper, postViewMapper, questionViewMapper,
                receiptMapper, transactionManager, shutdownTimeout, meterRegistry, new InMemoryLeaseLock());
    }

    public ViewFlushJob(ViewCounter counter, ViewDailyBuffer dailyBuffer, PostMapper postMapper,
                        QuestionMapper questionMapper, PostViewMapper postViewMapper,
                        QuestionViewMapper questionViewMapper, ViewReceiptMapper receiptMapper,
                        PlatformTransactionManager transactionManager, MeterRegistry meterRegistry,
                        LeaseLock<?> leaseLock) {
        this(counter, dailyBuffer, postMapper, questionMapper, postViewMapper, questionViewMapper,
                receiptMapper, transactionManager, SHUTDOWN_TIMEOUT, meterRegistry, leaseLock);
    }

    private ViewFlushJob(ViewCounter counter, ViewDailyBuffer dailyBuffer, PostMapper postMapper,
                         QuestionMapper questionMapper, PostViewMapper postViewMapper,
                         QuestionViewMapper questionViewMapper, ViewReceiptMapper receiptMapper,
                         PlatformTransactionManager transactionManager, Duration shutdownTimeout,
                         MeterRegistry meterRegistry, LeaseLock<?> leaseLock) {
        if (shutdownTimeout.isNegative() || shutdownTimeout.isZero()) {
            throw new IllegalArgumentException("shutdownTimeout must be positive");
        }
        this.counter = counter;
        this.dailyBuffer = dailyBuffer;
        this.postMapper = postMapper;
        this.questionMapper = questionMapper;
        this.postViewMapper = postViewMapper;
        this.questionViewMapper = questionViewMapper;
        this.receiptMapper = receiptMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.metrics = new ViewMetrics(counter, meterRegistry);
        this.shutdownTimeout = shutdownTimeout;
        this.leaseLock = leaseLock;
        this.flushExecutor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), task -> {
                    Thread thread = new Thread(task, "view-flush");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Scheduled(fixedDelayString = "${stellar.view.flush-interval-ms:300000}",
            initialDelayString = "${stellar.view.flush-initial-delay-ms:60000}")
    public void flushScheduled() {
        scheduleFlush(false);
    }

    public void flush() {
        flushPending();
    }

    private void scheduleFlush(boolean shutdown) {
        if (!shutdown && closing.get()) {
            return;
        }
        if (!flushQueued.compareAndSet(false, true)) {
            return;
        }
        try {
            flushExecutor.execute(() -> {
                try {
                    flushPending();
                } finally {
                    flushQueued.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            flushQueued.set(false);
            log.debug("浏览回刷任务已停止接收: err={}", e.toString());
        }
    }

    private void flushPending() {
        synchronized (flushMonitor) {
            safely(ViewMetrics.FlushPhase.POST_COUNT,
                    () -> flushPosts(counter.claimPostCounts(BATCH_SIZE)));
            safely(ViewMetrics.FlushPhase.QUESTION_COUNT,
                    () -> flushQuestions(counter.claimQuestionCounts(BATCH_SIZE)));
            safely(ViewMetrics.FlushPhase.POST_DAILY, () -> flushDaily("post", this::flushPostRows));
            safely(ViewMetrics.FlushPhase.QUESTION_DAILY, () -> flushDaily("question", this::flushQuestionRows));
        }
    }

    @PreDestroy
    public void flushOnShutdown() {
        if (!closing.compareAndSet(false, true)) {
            return;
        }
        scheduleFlush(true);
        flushExecutor.shutdown();

        long timeoutNanos = shutdownTimeout.toNanos();
        long forcedNanos = Math.min(TimeUnit.SECONDS.toNanos(2), timeoutNanos / 5);
        boolean interrupted = false;
        try {
            if (!flushExecutor.awaitTermination(timeoutNanos - forcedNanos, TimeUnit.NANOSECONDS)) {
                flushExecutor.shutdownNow();
                if (!flushExecutor.awaitTermination(forcedNanos, TimeUnit.NANOSECONDS)) {
                    log.warn("浏览回刷线程未能在停机时限内终止，未确认增量保留到后续重放");
                }
            }
        } catch (InterruptedException e) {
            interrupted = true;
            Thread.interrupted();
            flushExecutor.shutdownNow();
            try {
                flushExecutor.awaitTermination(forcedNanos, TimeUnit.NANOSECONDS);
            } catch (InterruptedException retryInterrupted) {
                interrupted = true;
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void flushPosts(Map<Long, ViewCountDelta> deltas) {
        Map<Long, ViewCountDelta> pending = renewPending(deltas, true);
        if (pending.isEmpty()) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            for (ViewCountDelta delta : pending.values()) {
                ensureActive();
                if (receiptMapper.insertIgnore(delta.receiptToken(), "POST", delta.contentId(),
                        delta.delta(), LocalDateTime.now()) > 0) {
                    postMapper.addViewCountAndHotScore(delta.contentId(), delta.delta());
                }
            }
        });
        ackAll(pending, true);
        log.info("浏览增量回刷（帖子）: contents={}", pending.size());
    }

    private void flushQuestions(Map<Long, ViewCountDelta> deltas) {
        Map<Long, ViewCountDelta> pending = renewPending(deltas, false);
        if (pending.isEmpty()) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            for (ViewCountDelta delta : pending.values()) {
                ensureActive();
                if (receiptMapper.insertIgnore(delta.receiptToken(), "QUESTION", delta.contentId(),
                        delta.delta(), LocalDateTime.now()) > 0) {
                    questionMapper.addViewCountAndHotScore(delta.contentId(), delta.delta());
                }
            }
        });
        ackAll(pending, false);
        log.info("浏览增量回刷（问题）: contents={}", pending.size());
    }

    private Map<Long, ViewCountDelta> renewPending(Map<Long, ViewCountDelta> deltas, boolean post) {
        Map<Long, ViewCountDelta> pending = new LinkedHashMap<>();
        for (ViewCountDelta delta : deltas.values()) {
            ensureActive();
            try {
                boolean renewed = post
                        ? counter.renewPost(delta.receiptToken(), delta.contentId())
                        : counter.renewQuestion(delta.receiptToken(), delta.contentId());
                if (renewed) {
                    pending.put(delta.contentId(), delta);
                } else {
                    log.info("浏览 receipt 租约已失效，停止确认: type={}, id={}",
                            post ? "POST" : "QUESTION", delta.contentId());
                }
            } catch (RuntimeException e) {
                log.warn("浏览 receipt 续租失败，停止确认: type={}, id={}, err={}",
                        post ? "POST" : "QUESTION", delta.contentId(), e.toString());
            }
        }
        return pending;
    }

    private void ackAll(Map<Long, ViewCountDelta> deltas, boolean post) {
        for (ViewCountDelta delta : deltas.values()) {
            try {
                boolean acked = post
                        ? counter.ackPost(delta.receiptToken(), delta.contentId())
                        : counter.ackQuestion(delta.receiptToken(), delta.contentId());
                metrics.recordAck(post, acked);
                if (!acked) {
                    log.info("浏览 receipt 已被其他实例确认或清理: type={}, id={}",
                            post ? "POST" : "QUESTION", delta.contentId());
                }
            } catch (RuntimeException e) {
                metrics.recordAck(post, false);
                log.warn("浏览 receipt ack 失败，保留到租约到期后重放: type={}, id={}, err={}",
                        post ? "POST" : "QUESTION", delta.contentId(), e.toString());
            }
        }
    }

    private void flushDaily(String type, java.util.function.Consumer<LeaseLock.Lease> flush) {
        var acquired = leaseLock.tryAcquire("stellar:content:view-daily-flush:" + type, Duration.ofMinutes(2));
        if (acquired.isPresent()) {
            try (var lease = acquired.get()) {
                flush.accept(lease);
            }
        }
    }

    private void flushPostRows(LeaseLock.Lease lease) {
        List<ViewDailyRow> rows = dailyBuffer.peekPostRows();
        if (rows.isEmpty()) {
            return;
        }
        int inserted = 0;
        for (List<ViewDailyRow> chunk : partition(rows)) {
            ensureActive();
            if (!lease.renew()) {
                return;
            }
            inserted += postViewMapper.insertIgnoreBatch(toPostEntities(chunk));
            dailyBuffer.ackPostRows(chunk);
        }
        log.info("浏览日表回刷（帖子）: rows={}, inserted={}", rows.size(), inserted);
    }

    private void flushQuestionRows(LeaseLock.Lease lease) {
        List<ViewDailyRow> rows = dailyBuffer.peekQuestionRows();
        if (rows.isEmpty()) {
            return;
        }
        int inserted = 0;
        for (List<ViewDailyRow> chunk : partition(rows)) {
            ensureActive();
            if (!lease.renew()) {
                return;
            }
            inserted += questionViewMapper.insertIgnoreBatch(toQuestionEntities(chunk));
            dailyBuffer.ackQuestionRows(chunk);
        }
        log.info("浏览日表回刷（问题）: rows={}, inserted={}", rows.size(), inserted);
    }

    private static List<PostViewDaily> toPostEntities(List<ViewDailyRow> rows) {
        LocalDateTime now = LocalDateTime.now();
        List<PostViewDaily> entities = new ArrayList<>(rows.size());
        for (ViewDailyRow row : rows) {
            PostViewDaily entity = new PostViewDaily();
            entity.setId(IdWorker.getId());
            entity.setPostId(row.contentId());
            entity.setViewerKey(row.viewerKey());
            entity.setViewDate(row.viewDate());
            entity.setCreatedAt(now);
            entities.add(entity);
        }
        return entities;
    }

    private static List<QuestionViewDaily> toQuestionEntities(List<ViewDailyRow> rows) {
        LocalDateTime now = LocalDateTime.now();
        List<QuestionViewDaily> entities = new ArrayList<>(rows.size());
        for (ViewDailyRow row : rows) {
            QuestionViewDaily entity = new QuestionViewDaily();
            entity.setId(IdWorker.getId());
            entity.setQuestionId(row.contentId());
            entity.setViewerKey(row.viewerKey());
            entity.setViewDate(row.viewDate());
            entity.setCreatedAt(now);
            entities.add(entity);
        }
        return entities;
    }

    private static List<List<ViewDailyRow>> partition(List<ViewDailyRow> rows) {
        List<List<ViewDailyRow>> chunks = new ArrayList<>((rows.size() + BATCH_SIZE - 1) / BATCH_SIZE);
        for (int from = 0; from < rows.size(); from += BATCH_SIZE) {
            chunks.add(rows.subList(from, Math.min(from + BATCH_SIZE, rows.size())));
        }
        return chunks;
    }

    private static void ensureActive() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("浏览回刷被停机中断");
        }
    }

    private void safely(ViewMetrics.FlushPhase phase, Runnable action) {
        try {
            ensureActive();
            action.run();
        } catch (RuntimeException e) {
            metrics.recordFlushFailure(phase);
            if (Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
            }
            log.warn("浏览回刷阶段失败，保留待下一轮重试: phase={}, err={}", phase, e.toString());
        }
    }

    boolean isFlushExecutorTerminated() {
        return flushExecutor.isTerminated();
    }
}
