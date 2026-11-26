package com.stellarloft.content.support.view;

import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ViewMetricsTest {

    @Test
    void registersLowCardinalityPendingGaugesAndTracksUnackedBuckets() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        InMemoryViewCounter counter = new InMemoryViewCounter();
        new ViewMetrics(counter, registry);

        counter.incrementPost(1L);
        counter.incrementPost(1L);
        counter.incrementPost(2L);
        counter.incrementQuestion(9L);

        assertThat(registry.getMeters()).hasSize(10);
        // 每个 meter 只允许出现固定维度：不许带 content_id / post_id 这类高基数标签
        assertThat(registry.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getTags())
                .extracting(Tag::getKey)
                .isSubsetOf("content_type", "result", "phase"));
        assertThat(pending(registry, "post")).isEqualTo(2.0);
        assertThat(pending(registry, "question")).isEqualTo(1.0);

        Map<Long, ViewCountDelta> claimed = counter.claimPostCounts(10);
        assertThat(pending(registry, "post")).isEqualTo(2.0);
        counter.ackPost(claimed.get(1L).receiptToken(), 1L);
        assertThat(pending(registry, "post")).isEqualTo(1.0);
        counter.ackPost(claimed.get(2L).receiptToken(), 2L);
        counter.ackQuestion(counter.claimQuestionCounts(1).get(9L).receiptToken(), 9L);

        assertThat(pending(registry, "post")).isZero();
        assertThat(pending(registry, "question")).isZero();
        registry.close();
    }

    @Test
    void recordsFixedAckResultsWithoutContentIdTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ViewMetrics metrics = new ViewMetrics(new InMemoryViewCounter(), registry);

        metrics.recordAck(true, true);
        metrics.recordAck(true, false);
        metrics.recordAck(false, true);
        metrics.recordAck(false, false);
        metrics.recordAck(true, false);

        assertThat(ack(registry, "post", "success")).isEqualTo(1.0);
        assertThat(ack(registry, "post", "failure")).isEqualTo(2.0);
        assertThat(ack(registry, "question", "success")).isEqualTo(1.0);
        assertThat(ack(registry, "question", "failure")).isEqualTo(1.0);
        registry.close();
    }

    private static double pending(SimpleMeterRegistry registry, String contentType) {
        return registry.get("stellar.view.pending").tag("content_type", contentType).gauge().value();
    }

    private static double ack(SimpleMeterRegistry registry, String contentType, String result) {
        return registry.get("stellar.view.ack").tag("content_type", contentType)
                .tag("result", result).counter().count();
    }
}
