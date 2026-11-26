package com.stellarloft.mail.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;

/**
 * 邮件配置（stellar.mail.*）。
 *
 * <p>绑定发生在无参构造之后，校验必须放 @PostConstruct（与 {@code ReviewProperties} 同口径）；
 * 配置错误让应用启动失败，不静默降级。FILE 模式不需要 spring.mail.host，
 * 只有 SMTP 模式由 {@link SmtpMailConfig} 校验 host 非空。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.mail")
public class MailProperties {

    public static final String TRANSPORT_FILE = "FILE";
    public static final String TRANSPORT_SMTP = "SMTP";

    /** api-base-url 缺省值：本地 FILE 模式默认即可用 */
    private static final String DEFAULT_API_BASE_URL = "http://localhost:8080";

    /** FILE / SMTP */
    private String transport = TRANSPORT_FILE;

    /** 发件人 */
    private String from = "noreply@stellarloft.local";

    /** 数据库本地时间与免打扰窗口使用的时区 */
    private String zoneId = "Asia/Shanghai";

    private Smtp smtp = new Smtp();

    @Getter
    @Setter
    public static class Smtp {
        private int poolSize = 4;
        private long checkoutTimeoutMs = 5_000;
        private long connectionTimeoutMs = 5_000;
        private long readTimeoutMs = 5_000;
        private long writeTimeoutMs = 5_000;
        private long maxConnectionAgeMs = 300_000;

        public void validate() {
            if (poolSize < 1 || poolSize > 32) {
                throw new IllegalStateException("stellar.mail.smtp.pool-size 必须在 1-32 之间");
            }
            if (checkoutTimeoutMs < 1) {
                throw new IllegalStateException("stellar.mail.smtp.checkout-timeout-ms 不能小于 1");
            }
            if (connectionTimeoutMs < 1 || readTimeoutMs < 1 || writeTimeoutMs < 1) {
                throw new IllegalStateException("stellar.mail.smtp 连接/读写超时必须大于 0");
            }
            if (maxConnectionAgeMs < checkoutTimeoutMs) {
                throw new IllegalStateException("stellar.mail.smtp.max-connection-age-ms 不能小于 checkout-timeout-ms");
            }
        }
    }

    /** 前端站点地址（详情 / 退订 / 设置链接） */
    private String baseUrl = "http://localhost:5173";

    /** 后端 API 地址（RFC 8058 一键退订端点前缀；与前端 baseUrl 是两个 origin） */
    private String apiBaseUrl = DEFAULT_API_BASE_URL;

    /** FILE 模式输出目录 */
    private String outboxDir = "./mail-outbox";

    private long dispatchIntervalMs = 30_000;

    private int batchSize = 50;

    private int maxAttempts = 5;

    /** 单次投递认领租约；必须长于调度间隔 */
    private long leaseMs = 120_000;

    /** 发送期间续租间隔 */
    private long leaseRenewIntervalMs = 30_000;

    private int hourlyLimit = 10;

    private int retentionDays = 30;

    private int unsubscribeTokenDays = 90;

    @PostConstruct
    public void validate() {
        if (!TRANSPORT_FILE.equals(transport) && !TRANSPORT_SMTP.equals(transport)) {
            throw new IllegalStateException("stellar.mail.transport 只支持 FILE / SMTP，当前值: " + transport);
        }
        if (from == null || from.isBlank()) {
            throw new IllegalStateException("stellar.mail.from 不能为空");
        }
        try {
            ZoneId.of(zoneId);
        } catch (Exception e) {
            throw new IllegalStateException("stellar.mail.zone-id 无效: " + zoneId, e);
        }
        if (smtp == null) {
            throw new IllegalStateException("stellar.mail.smtp 不能为空");
        }
        smtp.validate();
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("stellar.mail.base-url 不能为空");
        }
        // 统一去掉末尾斜杠，拼接时只用 baseUrl + "/path"
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        if (baseUrl.isEmpty()) {
            throw new IllegalStateException("stellar.mail.base-url 不能只有斜杠");
        }
        // api-base-url 兜底：null / blank 回落默认值，再统一去末尾斜杠（拼接只用 apiBaseUrl + "/path"）
        if (apiBaseUrl == null || apiBaseUrl.isBlank()) {
            apiBaseUrl = DEFAULT_API_BASE_URL;
        }
        while (apiBaseUrl.endsWith("/")) {
            apiBaseUrl = apiBaseUrl.substring(0, apiBaseUrl.length() - 1);
        }
        if (apiBaseUrl.isEmpty()) {
            apiBaseUrl = DEFAULT_API_BASE_URL;
        }
        if (outboxDir == null || outboxDir.isBlank()) {
            throw new IllegalStateException("stellar.mail.outbox-dir 不能为空");
        }
        if (dispatchIntervalMs < 1_000) {
            throw new IllegalStateException("stellar.mail.dispatch-interval-ms 不能小于 1000");
        }
        if (batchSize < 1 || batchSize > 500) {
            throw new IllegalStateException("stellar.mail.batch-size 必须在 1-500 之间，当前值: " + batchSize);
        }
        if (maxAttempts < 1 || maxAttempts > 10) {
            throw new IllegalStateException("stellar.mail.max-attempts 必须在 1-10 之间，当前值: " + maxAttempts);
        }
        if (leaseMs < 1_000 || leaseMs > 600_000) {
            throw new IllegalStateException("stellar.mail.lease-ms 必须在 1000-600000 之间，当前值: " + leaseMs);
        }
        if (leaseRenewIntervalMs < 1 || leaseRenewIntervalMs >= leaseMs / 2) {
            throw new IllegalStateException("stellar.mail.lease-renew-interval-ms 必须小于 lease-ms 的一半");
        }
        if (hourlyLimit < 1 || hourlyLimit > 100) {
            throw new IllegalStateException("stellar.mail.hourly-limit 必须在 1-100 之间，当前值: " + hourlyLimit);
        }
        if (retentionDays < 1) {
            throw new IllegalStateException("stellar.mail.retention-days 不能小于 1");
        }
        if (unsubscribeTokenDays < 1) {
            throw new IllegalStateException("stellar.mail.unsubscribe-token-days 不能小于 1");
        }
    }
}
