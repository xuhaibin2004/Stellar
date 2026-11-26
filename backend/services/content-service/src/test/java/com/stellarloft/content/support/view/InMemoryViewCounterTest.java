package com.stellarloft.content.support.view;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryViewCounterTest {

    private final MutableClock clock = new MutableClock();
    private final InMemoryViewCounter counter = new InMemoryViewCounter(clock);

    @Test
    void claimsContentIdsAndKeepsCountsPendingUntilAck() {
        counter.incrementPost(1L);
        counter.incrementPost(1L);
        counter.incrementPost(2L);
        counter.incrementQuestion(5L);

        Map<Long, ViewCountDelta> posts = counter.claimPostCounts(10);
        Map<Long, ViewCountDelta> questions = counter.claimQuestionCounts(10);

        assertThat(posts).containsOnlyKeys(1L, 2L);
        assertThat(posts.get(1L)).isEqualTo(new ViewCountDelta(1L, 2L, posts.get(1L).receiptToken()));
        assertThat(posts.get(1L).receiptToken()).isNotBlank();
        assertThat(posts.get(2L).delta()).isEqualTo(1L);
        assertThat(questions).containsOnlyKeys(5L);
        assertThat(questions.get(5L).contentId()).isEqualTo(5L);
        assertThat(questions.get(5L).delta()).isEqualTo(1L);
        assertThat(counter.claimPostCounts(10)).isEmpty();
        assertThat(counter.claimQuestionCounts(10)).isEmpty();

        assertThat(counter.ackPost(posts.get(1L).receiptToken(), 1L)).isTrue();
        assertThat(counter.ackQuestion(questions.get(5L).receiptToken(), 5L)).isTrue();
        assertThat(counter.claimPostCounts(10)).isEmpty();
        assertThat(counter.ackPost(posts.get(2L).receiptToken(), 2L)).isTrue();
        assertThat(counter.claimPostCounts(10)).isEmpty();
    }

    @Test
    void ackSubtractsOnlyClaimedSnapshot() {
        counter.incrementPost(7L);
        ViewCountDelta first = counter.claimPostCounts(1).get(7L);

        counter.incrementPost(7L);
        counter.incrementPost(7L);
        assertThat(counter.ackPost(first.receiptToken(), 7L)).isTrue();

        ViewCountDelta second = counter.claimPostCounts(1).get(7L);
        assertThat(second.contentId()).isEqualTo(7L);
        assertThat(second.delta()).isEqualTo(2L);
        assertThat(second.receiptToken()).isNotEqualTo(first.receiptToken());
    }

    @Test
    void renewExtendsLease() {
        counter.incrementQuestion(9L);
        ViewCountDelta first = counter.claimQuestionCounts(1).get(9L);

        clock.advance(ViewKeys.VIEW_LEASE.minusMillis(1));
        assertThat(counter.renewQuestion(first.receiptToken(), 9L)).isTrue();
        clock.advance(Duration.ofMillis(2));

        assertThat(counter.claimQuestionCounts(1)).isEmpty();
        clock.advance(ViewKeys.VIEW_LEASE);
        assertThat(counter.claimQuestionCounts(1)).containsEntry(9L, first);
    }

    @Test
    void expiredLeaseCanBeTakenOverWithSameReceipt() {
        counter.incrementPost(11L);
        ViewCountDelta first = counter.claimPostCounts(1).get(11L);
        clock.advance(ViewKeys.VIEW_LEASE.plusMillis(1));

        ViewCountDelta takeover = counter.claimPostCounts(1).get(11L);

        assertThat(takeover).isEqualTo(first);
        assertThat(counter.ackPost(takeover.receiptToken(), 11L)).isTrue();
        assertThat(counter.claimPostCounts(1)).isEmpty();
    }

    @Test
    void wrongReceiptCannotAckOrRenew() {
        counter.incrementPost(3L);
        ViewCountDelta claimed = counter.claimPostCounts(1).get(3L);

        assertThat(counter.ackPost("wrong", 3L)).isFalse();
        assertThat(counter.renewPost("wrong", 3L)).isFalse();
        assertThat(counter.ackPost(claimed.receiptToken(), 4L)).isFalse();
        assertThat(counter.renewQuestion(claimed.receiptToken(), 3L)).isFalse();
        assertThat(counter.claimPostCounts(1)).isEmpty();

        assertThat(counter.ackPost(claimed.receiptToken(), 3L)).isTrue();
        assertThat(counter.ackPost(claimed.receiptToken(), 3L)).isFalse();
        assertThat(counter.renewPost(claimed.receiptToken(), 3L)).isFalse();
    }

    @Test
    void discardClearsPendingReceiptAndCount() {
        counter.incrementPost(13L);
        ViewCountDelta claimed = counter.claimPostCounts(1).get(13L);

        counter.discardPost(13L);

        assertThat(counter.ackPost(claimed.receiptToken(), 13L)).isFalse();
        assertThat(counter.claimPostCounts(1)).isEmpty();
    }

    @Test
    void claimHonorsLimitAndRejectsNonPositiveLimit() {
        counter.incrementPost(1L);
        counter.incrementPost(2L);

        assertThat(counter.claimPostCounts(0)).isEmpty();
        assertThat(counter.claimPostCounts(-1)).isEmpty();
        assertThat(counter.claimPostCounts(1)).containsOnlyKeys(1L);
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
}
