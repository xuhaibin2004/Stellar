package com.stellarloft.content.support.view;

import com.stellarloft.content.entity.PostViewDaily;
import com.stellarloft.content.entity.QuestionViewDaily;
import com.stellarloft.content.map.PostMapper;
import com.stellarloft.content.map.PostViewMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.map.QuestionViewMapper;
import com.stellarloft.content.map.ViewReceiptMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ViewFlushJobTest {

    private static final LocalDate DATE = LocalDate.of(2026, 1, 1);
    private static final long POST_ID = 7L;

    private ViewCounter counter;
    private ViewDailyBuffer dailyBuffer;
    private PostMapper postMapper;
    private QuestionMapper questionMapper;
    private PostViewMapper postViewMapper;
    private QuestionViewMapper questionViewMapper;
    private ViewReceiptMapper receiptMapper;
    private PlatformTransactionManager transactionManager;
    private ViewFlushJob job;

    @BeforeEach
    void setUp() {
        counter = mock(ViewCounter.class);
        dailyBuffer = mock(ViewDailyBuffer.class);
        postMapper = mock(PostMapper.class);
        questionMapper = mock(QuestionMapper.class);
        postViewMapper = mock(PostViewMapper.class);
        questionViewMapper = mock(QuestionViewMapper.class);
        receiptMapper = mock(ViewReceiptMapper.class);
        transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(counter.claimPostCounts(500)).thenReturn(Map.of());
        when(counter.claimQuestionCounts(500)).thenReturn(Map.of());
        when(counter.renewPost(anyString(), anyLong())).thenReturn(true);
        when(counter.renewQuestion(anyString(), anyLong())).thenReturn(true);
        when(dailyBuffer.peekPostRows()).thenReturn(List.of());
        when(dailyBuffer.peekQuestionRows()).thenReturn(List.of());
        when(receiptMapper.insertIgnore(anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenReturn(1);
        job = newJob(counter, transactionManager, Duration.ofSeconds(1));
    }

    @Test
    void flushesAggregatedDeltasAndAcksAfterCommit() {
        when(counter.claimPostCounts(500)).thenReturn(Map.of(
                1L, new ViewCountDelta(1L, 7L, "post-1"),
                2L, new ViewCountDelta(2L, 3L, "post-2")));
        when(counter.claimQuestionCounts(500)).thenReturn(Map.of(
                5L, new ViewCountDelta(5L, 2L, "question-5")));

        job.flush();

        verify(postMapper).addViewCountAndHotScore(1L, 7L);
        verify(postMapper).addViewCountAndHotScore(2L, 3L);
        verify(questionMapper).addViewCountAndHotScore(5L, 2L);
        verify(counter).ackPost("post-1", 1L);
        verify(counter).ackPost("post-2", 2L);
        verify(counter).ackQuestion("question-5", 5L);
        InOrder order = inOrder(transactionManager, counter);
        order.verify(transactionManager).commit(any());
        order.verify(counter).ackPost("post-1", 1L);
    }

    @Test
    void doesNotTouchDatabaseWhenNothingToFlush() {
        job.flush();

        verifyNoInteractions(receiptMapper, postMapper, questionMapper,
                postViewMapper, questionViewMapper, transactionManager);
    }

    @Test
    void existingReceiptSkipsCountUpdateButIsAckedAfterCommit() {
        when(counter.claimPostCounts(500)).thenReturn(Map.of(
                POST_ID, new ViewCountDelta(POST_ID, 4L, "existing")));
        when(receiptMapper.insertIgnore(anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenReturn(0);

        job.flush();

        verify(postMapper, never()).addViewCountAndHotScore(anyLong(), anyLong());
        verify(transactionManager).commit(any());
        verify(counter).ackPost("existing", POST_ID);
    }

    @Test
    void databaseFailureRollsBackWholeBatchAndDoesNotAck() {
        when(counter.claimPostCounts(500)).thenReturn(Map.of(
                1L, new ViewCountDelta(1L, 2L, "post-1"),
                2L, new ViewCountDelta(2L, 3L, "post-2")));
        when(receiptMapper.insertIgnore(eq("post-2"), eq("POST"), eq(2L), eq(3L), any()))
                .thenThrow(new IllegalStateException("db down"));

        job.flush();

        verify(transactionManager).rollback(any());
        verify(counter, never()).ackPost(anyString(), anyLong());
        verify(counter, never()).ackQuestion(anyString(), anyLong());
    }

    @Test
    void ackFailureReplayDoesNotDuplicateCountUpdate() {
        ViewCountDelta delta = new ViewCountDelta(POST_ID, 4L, "post-receipt");
        when(counter.claimPostCounts(500)).thenReturn(Map.of(POST_ID, delta));
        when(counter.ackPost(delta.receiptToken(), POST_ID))
                .thenThrow(new IllegalStateException("redis down"))
                .thenReturn(true);
        when(receiptMapper.insertIgnore(anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenReturn(1, 0);

        job.flush();
        job.flush();

        verify(postMapper, times(1)).addViewCountAndHotScore(POST_ID, 4L);
        verify(receiptMapper, times(2)).insertIgnore(eq("post-receipt"), eq("POST"), eq(POST_ID),
                eq(4L), any(LocalDateTime.class));
        verify(transactionManager, times(2)).commit(any());
        verify(counter, times(2)).ackPost("post-receipt", POST_ID);
    }

    @Test
    void failedOrInvalidRenewalSkipsDatabaseAndAck() {
        when(counter.claimPostCounts(500)).thenReturn(Map.of(
                1L, new ViewCountDelta(1L, 1L, "expired"),
                2L, new ViewCountDelta(2L, 1L, "unavailable"),
                3L, new ViewCountDelta(3L, 1L, "valid")));
        when(counter.renewPost("expired", 1L)).thenReturn(false);
        when(counter.renewPost("unavailable", 2L)).thenThrow(new IllegalStateException("redis down"));

        job.flush();

        verify(receiptMapper).insertIgnore(eq("valid"), eq("POST"), eq(3L), eq(1L), any());
        verify(postMapper).addViewCountAndHotScore(3L, 1L);
        verify(counter).ackPost("valid", 3L);
        verify(counter, never()).ackPost("expired", 1L);
        verify(counter, never()).ackPost("unavailable", 2L);
        verify(receiptMapper, never()).insertIgnore(eq("expired"), anyString(), anyLong(), anyLong(), any());
        verify(receiptMapper, never()).insertIgnore(eq("unavailable"), anyString(), anyLong(), anyLong(), any());
    }

    @Test
    void deletedContentIsStillAckedAfterReceiptCommit() {
        when(counter.claimQuestionCounts(500)).thenReturn(Map.of(
                9L, new ViewCountDelta(9L, 5L, "deleted-question")));
        when(questionMapper.addViewCountAndHotScore(9L, 5L)).thenReturn(0);

        job.flush();

        verify(transactionManager).commit(any());
        verify(counter).ackQuestion("deleted-question", 9L);
    }

    @Test
    void viewsAddedDuringFlushRemainPending() {
        InMemoryViewCounter memory = new InMemoryViewCounter();
        ViewFlushJob memoryJob = newJob(memory, transactionManager, Duration.ofSeconds(1));
        memory.incrementPost(POST_ID);
        when(postMapper.addViewCountAndHotScore(POST_ID, 1L)).thenAnswer(invocation -> {
            memory.incrementPost(POST_ID);
            memory.incrementPost(POST_ID);
            return 1;
        });

        memoryJob.flush();

        ViewCountDelta next = memory.claimPostCounts(1).get(POST_ID);
        assertThat(next).isNotNull();
        assertThat(next.contentId()).isEqualTo(POST_ID);
        assertThat(next.delta()).isEqualTo(2L);
    }

    @Test
    void takeoverReusesReceiptAndDoesNotDuplicateCommittedDelta() {
        MutableClock clock = new MutableClock();
        InMemoryViewCounter memory = spy(new InMemoryViewCounter(clock));
        doThrow(new IllegalStateException("ack down")).doCallRealMethod()
                .when(memory).ackPost(anyString(), eq(POST_ID));
        when(receiptMapper.insertIgnore(anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenReturn(1, 0);
        ViewFlushJob firstWorker = newJob(memory, transactionManager, Duration.ofSeconds(1));
        ViewFlushJob secondWorker = newJob(memory, transactionManager, Duration.ofSeconds(1));
        memory.incrementPost(POST_ID);
        memory.incrementPost(POST_ID);

        firstWorker.flush();
        clock.advance(ViewKeys.VIEW_LEASE.plusMillis(1));
        secondWorker.flush();

        ArgumentCaptor<String> tokens = ArgumentCaptor.forClass(String.class);
        verify(receiptMapper, times(2)).insertIgnore(tokens.capture(), eq("POST"), eq(POST_ID),
                eq(2L), any(LocalDateTime.class));
        assertThat(tokens.getAllValues()).hasSize(2);
        assertThat(tokens.getAllValues().get(1)).isEqualTo(tokens.getAllValues().get(0));
        verify(postMapper, times(1)).addViewCountAndHotScore(POST_ID, 2L);
        assertThat(memory.claimPostCounts(1)).isEmpty();
    }

    @Test
    void insertsDailyRowsAndAcksOnlyAfterSuccessfulInsert() {
        ViewDailyRow postRow = new ViewDailyRow(DATE, POST_ID, "u:1");
        ViewDailyRow questionRow = new ViewDailyRow(DATE, 9L, "g:abc");
        when(dailyBuffer.peekPostRows()).thenReturn(List.of(postRow));
        when(dailyBuffer.peekQuestionRows()).thenReturn(List.of(questionRow));
        when(postViewMapper.insertIgnoreBatch(anyList())).thenReturn(1);
        when(questionViewMapper.insertIgnoreBatch(anyList())).thenReturn(1);

        job.flush();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PostViewDaily>> postCaptor = ArgumentCaptor.forClass(List.class);
        verify(postViewMapper).insertIgnoreBatch(postCaptor.capture());
        assertThat(postCaptor.getValue()).singleElement().satisfies(row -> {
            assertThat(row.getId()).isNotNull();
            assertThat(row.getPostId()).isEqualTo(POST_ID);
            assertThat(row.getViewerKey()).isEqualTo("u:1");
            assertThat(row.getViewDate()).isEqualTo(DATE);
        });
        verify(dailyBuffer).ackPostRows(List.of(postRow));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<QuestionViewDaily>> questionCaptor = ArgumentCaptor.forClass(List.class);
        verify(questionViewMapper).insertIgnoreBatch(questionCaptor.capture());
        assertThat(questionCaptor.getValue()).singleElement().satisfies(row -> {
            assertThat(row.getId()).isNotNull();
            assertThat(row.getQuestionId()).isEqualTo(9L);
            assertThat(row.getViewerKey()).isEqualTo("g:abc");
            assertThat(row.getViewDate()).isEqualTo(DATE);
        });
        verify(dailyBuffer).ackQuestionRows(List.of(questionRow));
    }

    @Test
    void keepsDailyRowsPendingWhenInsertFails() {
        ViewDailyRow postRow = new ViewDailyRow(DATE, POST_ID, "u:1");
        when(dailyBuffer.peekPostRows()).thenReturn(List.of(postRow));
        when(postViewMapper.insertIgnoreBatch(anyList())).thenThrow(new IllegalStateException("db down"));

        job.flush();

        verify(dailyBuffer, never()).ackPostRows(anyList());
    }

    @Test
    void splitsDailyRowsIntoBatchesOfFiveHundred() {
        List<ViewDailyRow> rows = java.util.stream.LongStream.rangeClosed(1, 501)
                .mapToObj(id -> new ViewDailyRow(DATE, id, "u:1"))
                .toList();
        when(dailyBuffer.peekPostRows()).thenReturn(rows);
        when(postViewMapper.insertIgnoreBatch(anyList())).thenReturn(500, 1);

        job.flush();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ViewDailyRow>> chunks = ArgumentCaptor.forClass(List.class);
        verify(dailyBuffer, times(2)).ackPostRows(chunks.capture());
        assertThat(chunks.getAllValues()).extracting(List::size).containsExactly(500, 1);
        verify(postViewMapper, times(2)).insertIgnoreBatch(anyList());
    }

    @Test
    void shutdownFlushesPendingWorkAndClosesExecutor() {
        when(counter.claimPostCounts(500)).thenReturn(Map.of(
                POST_ID, new ViewCountDelta(POST_ID, 1L, "shutdown")));

        job.flushOnShutdown();
        job.flushScheduled();

        assertThat(job.isFlushExecutorTerminated()).isTrue();
        verify(counter, times(1)).claimPostCounts(500);
        verify(counter).ackPost("shutdown", POST_ID);
    }

    @Test
    void shutdownInterruptsFlushWithinBoundedTimeout() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        when(counter.claimPostCounts(500)).thenAnswer(invocation -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
                throw new CancellationException("shutdown");
            }
            return Map.of();
        });
        ViewFlushJob boundedJob = newJob(counter, transactionManager, Duration.ofMillis(120));
        boundedJob.flushScheduled();
        assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();

        boundedJob.flushOnShutdown();

        assertThat(interrupted.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(boundedJob.isFlushExecutorTerminated()).isTrue();
        verify(counter, never()).claimQuestionCounts(anyInt());
        verifyNoInteractions(dailyBuffer);
    }

    @Test
    void interruptionInsideTransactionRollsBackWithoutAck() {
        when(counter.claimPostCounts(500)).thenReturn(Map.of(
                POST_ID, new ViewCountDelta(POST_ID, 1L, "interrupted")));
        when(receiptMapper.insertIgnore(anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenAnswer(invocation -> {
                    Thread.currentThread().interrupt();
                    throw new CancellationException("shutdown");
                });

        try {
            job.flush();

            verify(transactionManager).rollback(any());
            verify(counter, never()).ackPost(anyString(), anyLong());
            verify(counter, never()).claimQuestionCounts(anyInt());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void databaseRollbackDoesNotLeaveReceiptThatWouldBlockRetry() throws Exception {
        try (ReceiptDatabase database = new ReceiptDatabase()) {
            AtomicBoolean fail = new AtomicBoolean(true);
            when(postMapper.addViewCountAndHotScore(POST_ID, 3L)).thenAnswer(invocation -> {
                if (fail.getAndSet(false)) {
                    throw new IllegalStateException("update failed");
                }
                return database.addPostViews(POST_ID, 3L);
            });
            ViewFlushJob databaseJob = database.job(counter, postMapper);
            when(counter.claimPostCounts(500)).thenReturn(Map.of(
                    POST_ID, new ViewCountDelta(POST_ID, 3L, "db-retry")));

            databaseJob.flush();
            assertThat(database.receiptCount()).isZero();
            assertThat(database.postViews(POST_ID)).isZero();
            verify(counter, never()).ackPost(anyString(), anyLong());

            databaseJob.flush();
            assertThat(database.receiptCount()).isEqualTo(1);
            assertThat(database.postViews(POST_ID)).isEqualTo(3L);
            verify(counter).ackPost("db-retry", POST_ID);
        }
    }

    @Test
    void committedDatabaseReceiptMakesAckFailureReplayIdempotent() throws Exception {
        try (ReceiptDatabase database = new ReceiptDatabase()) {
            when(postMapper.addViewCountAndHotScore(POST_ID, 3L))
                    .thenAnswer(invocation -> database.addPostViews(POST_ID, 3L));
            when(counter.claimPostCounts(500)).thenReturn(Map.of(
                    POST_ID, new ViewCountDelta(POST_ID, 3L, "committed")));
            when(counter.ackPost("committed", POST_ID))
                    .thenThrow(new IllegalStateException("ack failed"))
                    .thenReturn(true);
            ViewFlushJob databaseJob = database.job(counter, postMapper);

            databaseJob.flush();
            databaseJob.flush();

            assertThat(database.receiptCount()).isEqualTo(1);
            assertThat(database.postViews(POST_ID)).isEqualTo(3L);
            verify(postMapper, times(1)).addViewCountAndHotScore(POST_ID, 3L);
            verify(counter, times(2)).ackPost("committed", POST_ID);
        }
    }

    @Test
    void deletedDatabaseContentStillCommitsReceiptAndAcks() throws Exception {
        try (ReceiptDatabase database = new ReceiptDatabase()) {
            database.jdbc().update("UPDATE t_post SET deleted = 1 WHERE id = ?", POST_ID);
            when(postMapper.addViewCountAndHotScore(POST_ID, 3L))
                    .thenAnswer(invocation -> database.addPostViews(POST_ID, 3L));
            when(counter.claimPostCounts(500)).thenReturn(Map.of(
                    POST_ID, new ViewCountDelta(POST_ID, 3L, "deleted")));
            ViewFlushJob databaseJob = database.job(counter, postMapper);

            databaseJob.flush();

            assertThat(database.receiptCount()).isEqualTo(1);
            assertThat(database.postViews(POST_ID)).isZero();
            verify(counter).ackPost("deleted", POST_ID);
        }
    }

    private ViewFlushJob newJob(ViewCounter viewCounter, PlatformTransactionManager txManager,
                                Duration shutdownTimeout) {
        return new ViewFlushJob(viewCounter, dailyBuffer, postMapper, questionMapper,
                postViewMapper, questionViewMapper, receiptMapper, txManager, shutdownTimeout);
    }

    private static final class MutableClock extends Clock {

        private long millis;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }

        private void advance(Duration duration) {
            millis += duration.toMillis();
        }
    }

    private static final class ReceiptDatabase implements AutoCloseable {

        private final JdbcTemplate jdbc;
        private final DataSourceTransactionManager transactionManager;
        private final ViewReceiptMapper receiptMapper;
        private final ViewDailyBuffer dailyBuffer = mock(ViewDailyBuffer.class);
        private final QuestionMapper questionMapper = mock(QuestionMapper.class);
        private final PostViewMapper postViewMapper = mock(PostViewMapper.class);
        private final QuestionViewMapper questionViewMapper = mock(QuestionViewMapper.class);

        private ReceiptDatabase() throws Exception {
            DriverManagerDataSource dataSource = new DriverManagerDataSource();
            dataSource.setDriverClassName("org.h2.Driver");
            dataSource.setUrl("jdbc:h2:mem:view_receipt_" + UUID.randomUUID().toString().replace("-", "")
                    + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
            jdbc = new JdbcTemplate(dataSource);
            jdbc.execute("""
                    CREATE TABLE t_view_flush_receipt (
                        receipt_token VARCHAR(64) PRIMARY KEY,
                        content_type VARCHAR(16) NOT NULL,
                        content_id BIGINT NOT NULL,
                        delta BIGINT NOT NULL,
                        created_at DATETIME(3) NOT NULL,
                        applied_at DATETIME(3) NULL
                    )
                    """);
            jdbc.execute("""
                    CREATE TABLE t_post (
                        id BIGINT PRIMARY KEY,
                        view_count BIGINT NOT NULL,
                        hot_score BIGINT NOT NULL,
                        deleted INT NOT NULL
                    )
                    """);
            jdbc.update("INSERT INTO t_post VALUES (?, 0, 0, 0)", POST_ID);
            transactionManager = new DataSourceTransactionManager(dataSource);
            SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
            factoryBean.setDataSource(dataSource);
            SqlSessionFactory factory = factoryBean.getObject();
            factory.getConfiguration().addMapper(ViewReceiptMapper.class);
            receiptMapper = new SqlSessionTemplate(factory).getMapper(ViewReceiptMapper.class);
            when(dailyBuffer.peekPostRows()).thenReturn(List.of());
            when(dailyBuffer.peekQuestionRows()).thenReturn(List.of());
        }

        private ViewFlushJob job(ViewCounter counter, PostMapper postMapper) {
            when(counter.claimQuestionCounts(500)).thenReturn(Map.of());
            when(counter.renewPost(anyString(), anyLong())).thenReturn(true);
            return new ViewFlushJob(counter, dailyBuffer, postMapper, questionMapper,
                    postViewMapper, questionViewMapper, receiptMapper, transactionManager);
        }

        private int addPostViews(long postId, long delta) {
            return jdbc.update("UPDATE t_post SET view_count = view_count + ?, hot_score = hot_score + ? "
                    + "WHERE id = ? AND deleted = 0", delta, delta, postId);
        }

        private int receiptCount() {
            return jdbc.queryForObject("SELECT COUNT(*) FROM t_view_flush_receipt", Integer.class);
        }

        private long postViews(long postId) {
            return jdbc.queryForObject("SELECT view_count FROM t_post WHERE id = ?", Long.class, postId);
        }

        private JdbcTemplate jdbc() {
            return jdbc;
        }

        @Override
        public void close() {
            jdbc.execute("SHUTDOWN");
        }
    }
}
