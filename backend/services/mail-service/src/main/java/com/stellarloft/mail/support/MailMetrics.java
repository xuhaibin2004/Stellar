package com.stellarloft.mail.support;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Metrics;

/** 邮件投递与人工核对指标；标签值使用有限枚举，避免用户数据进入指标标签。 */
public final class MailMetrics {

    private MailMetrics() {
    }

    public static void deliveryUnknown() {
        counter("stellar.mail.delivery.unknown").increment();
    }

    public static void leaseRenewal(boolean success) {
        counter("stellar.mail.lease.renewal", "result", success ? "success" : "rejected").increment();
    }

    public static void leaseRenewalError() {
        counter("stellar.mail.lease.renewal", "result", "error").increment();
    }

    public static void deliveryUnknownWrite(boolean success) {
        counter("stellar.mail.delivery.unknown.write", "result", success ? "success" : "rejected").increment();
    }

    public static void deliveryUnknownWriteError() {
        counter("stellar.mail.delivery.unknown.write", "result", "error").increment();
    }

    public static void suppressionRecorded() {
        counter("stellar.mail.suppression.recorded").increment();
    }

    public static void suppressedSkipped() {
        counter("stellar.mail.delivery.suppressed_skipped").increment();
    }

    private static Counter counter(String name, String... tags) {
        return Metrics.counter(name, tags);
    }
}
