package com.stellarloft.content.support.view;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

import java.util.EnumMap;
import java.util.Map;

/** 浏览回刷的低基数指标；标签仅为固定内容类型、结果和阶段。 */
final class ViewMetrics {

    private static final String CONTENT_TYPE = "content_type";

    private final Map<FlushPhase, Counter> failures = new EnumMap<>(FlushPhase.class);
    private final Counter postAckSuccess;
    private final Counter postAckFailure;
    private final Counter questionAckSuccess;
    private final Counter questionAckFailure;

    ViewMetrics(ViewCounter counter, MeterRegistry registry) {
        Gauge.builder("stellar.view.pending", counter, ViewCounter::pendingPostCount)
                .tag(CONTENT_TYPE, "post")
                .description("有未确认浏览增量的内容 bucket 数")
                .register(registry);
        Gauge.builder("stellar.view.pending", counter, ViewCounter::pendingQuestionCount)
                .tag(CONTENT_TYPE, "question")
                .description("有未确认浏览增量的内容 bucket 数")
                .register(registry);
        postAckSuccess = ackCounter(registry, "post", "success");
        postAckFailure = ackCounter(registry, "post", "failure");
        questionAckSuccess = ackCounter(registry, "question", "success");
        questionAckFailure = ackCounter(registry, "question", "failure");
        for (FlushPhase phase : FlushPhase.values()) {
            failures.put(phase, Counter.builder("stellar.view.flush.failed")
                    .tag(CONTENT_TYPE, phase.contentType)
                    .tag("phase", phase.name())
                    .description("浏览回刷阶段失败次数")
                    .register(registry));
        }
    }

    void recordAck(boolean post, boolean success) {
        if (post) {
            (success ? postAckSuccess : postAckFailure).increment();
        } else {
            (success ? questionAckSuccess : questionAckFailure).increment();
        }
    }

    void recordFlushFailure(FlushPhase phase) {
        failures.get(phase).increment();
    }

    private static Counter ackCounter(MeterRegistry registry, String contentType, String result) {
        return Counter.builder("stellar.view.ack")
                .tag(CONTENT_TYPE, contentType)
                .tag("result", result)
                .description("浏览 receipt 确认结果次数")
                .register(registry);
    }

    enum FlushPhase {
        POST_COUNT("post"),
        QUESTION_COUNT("question"),
        POST_DAILY("post"),
        QUESTION_DAILY("question");

        private final String contentType;

        FlushPhase(String contentType) {
            this.contentType = contentType;
        }
    }
}
