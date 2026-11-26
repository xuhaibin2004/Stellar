package com.stellarloft.content.support.view;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BufferedViewWriteBufferTest {

    private static final LocalDate DATE = LocalDate.of(2026, 1, 1);

    private final RecordingDeduper deduper = new RecordingDeduper();
    private final RecordingCounter counter = new RecordingCounter();
    private final RecordingDailyBuffer dailyBuffer = new RecordingDailyBuffer();
    private final BufferedViewWriteBuffer buffer = new BufferedViewWriteBuffer(deduper, counter, dailyBuffer);

    @Test
    void firstViewIncrementsCounter() {
        assertThat(buffer.recordPostView(7L, "u:1", DATE)).isTrue();
        assertThat(counter.posts).containsExactly(7L);
        assertThat(dailyBuffer.posts).containsExactly("7|u:1|2026-01-01");
    }

    @Test
    void secondViewOfSameDayIsNotCounted() {
        buffer.recordPostView(7L, "u:1", DATE);

        assertThat(buffer.recordPostView(7L, "u:1", DATE)).isFalse();
        assertThat(counter.posts).containsExactly(7L);
        assertThat(dailyBuffer.posts).containsExactly("7|u:1|2026-01-01");
    }

    @Test
    void differentViewerCountsSeparately() {
        buffer.recordPostView(7L, "u:1", DATE);

        assertThat(buffer.recordPostView(7L, "u:2", DATE)).isTrue();
        assertThat(counter.posts).containsExactly(7L, 7L);
        assertThat(dailyBuffer.posts).containsExactly("7|u:1|2026-01-01", "7|u:2|2026-01-01");
    }

    @Test
    void dedupeKeyContainsDateAndViewer() {
        buffer.recordPostView(7L, "u:1", DATE);

        assertThat(deduper.keys).containsExactly("view:post:7:2026-01-01:u:1");
        assertThat(deduper.ttls).containsExactly(Duration.ofHours(24));
    }

    @Test
    void questionViewUsesItsOwnKeySpace() {
        buffer.recordQuestionView(9L, "g:abc", DATE);

        assertThat(deduper.keys).containsExactly("view:question:9:2026-01-01:g:abc");
        assertThat(counter.questions).containsExactly(9L);
        assertThat(dailyBuffer.questions).containsExactly("9|g:abc|2026-01-01");
    }

    @Test
    void degradesToNotCountedWhenRedisIsDown() {
        deduper.failure = new IllegalStateException("redis down");

        assertThat(buffer.recordPostView(7L, "u:1", DATE)).isFalse();
        assertThat(counter.posts).isEmpty();
        assertThat(dailyBuffer.posts).isEmpty();
    }

    @Test
    void degradesWhenCounterFailsAfterDedupeSucceeded() {
        counter.failure = new IllegalStateException("redis down");

        assertThat(buffer.recordPostView(7L, "u:1", DATE)).isFalse();
        assertThat(dailyBuffer.posts).isEmpty();
    }

    @Test
    void dailyRowBufferFailureDoesNotDropViewCount() {
        dailyBuffer.failure = new IllegalStateException("redis down");

        assertThat(buffer.recordPostView(7L, "u:1", DATE)).isTrue();
        assertThat(counter.posts).containsExactly(7L);
    }

    private static final class RecordingDeduper implements ViewDeduper {

        private final List<String> keys = new ArrayList<>();
        private final List<Duration> ttls = new ArrayList<>();
        private final java.util.Set<String> seen = new java.util.HashSet<>();
        private RuntimeException failure;

        @Override
        public boolean markFirstView(String key, Duration ttl) {
            if (failure != null) {
                throw failure;
            }
            keys.add(key);
            ttls.add(ttl);
            return seen.add(key);
        }
    }

    private static final class RecordingCounter implements ViewCounter {

        private final List<Long> posts = new ArrayList<>();
        private final List<Long> questions = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public void incrementPost(long postId) {
            if (failure != null) {
                throw failure;
            }
            posts.add(postId);
        }

        @Override
        public void incrementQuestion(long questionId) {
            if (failure != null) {
                throw failure;
            }
            questions.add(questionId);
        }

        @Override
        public Map<Long, ViewCountDelta> claimPostCounts(int limit) {
            return Map.of();
        }

        @Override
        public Map<Long, ViewCountDelta> claimQuestionCounts(int limit) {
            return Map.of();
        }

        @Override
        public long pendingPostCount() {
            return posts.size();
        }

        @Override
        public long pendingQuestionCount() {
            return questions.size();
        }

        @Override
        public boolean ackPost(String receiptToken, long postId) {
            return false;
        }

        @Override
        public boolean ackQuestion(String receiptToken, long questionId) {
            return false;
        }

        @Override
        public boolean renewPost(String receiptToken, long postId) {
            return false;
        }

        @Override
        public boolean renewQuestion(String receiptToken, long questionId) {
            return false;
        }

        @Override
        public void discardPost(long postId) {
        }

        @Override
        public void discardQuestion(long questionId) {
        }
    }

    private static final class RecordingDailyBuffer implements ViewDailyBuffer {

        private final List<String> posts = new ArrayList<>();
        private final List<String> questions = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public void recordPost(long postId, String viewerKey, LocalDate date) {
            if (failure != null) {
                throw failure;
            }
            posts.add(postId + "|" + viewerKey + "|" + date);
        }

        @Override
        public void recordQuestion(long questionId, String viewerKey, LocalDate date) {
            if (failure != null) {
                throw failure;
            }
            questions.add(questionId + "|" + viewerKey + "|" + date);
        }

        @Override
        public List<ViewDailyRow> peekPostRows() {
            return List.of();
        }

        @Override
        public List<ViewDailyRow> peekQuestionRows() {
            return List.of();
        }

        @Override
        public void ackPostRows(List<ViewDailyRow> rows) {
        }

        @Override
        public void ackQuestionRows(List<ViewDailyRow> rows) {
        }

        @Override
        public void discardPost(long postId) {
        }

        @Override
        public void discardQuestion(long questionId) {
        }
    }
}
