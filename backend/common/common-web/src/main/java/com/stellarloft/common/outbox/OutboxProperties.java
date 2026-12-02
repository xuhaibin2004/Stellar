package com.stellarloft.common.outbox;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import java.util.List;

/**
 * 事务性 Outbox 投递参数。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.outbox")
public class OutboxProperties {

    /** 投递扫描间隔（毫秒） */
    private long dispatchIntervalMs = 2000;

    /** 单次最多认领条数 */
    private int batchSize = 50;

    /** 最大尝试次数（含首次） */
    private int maxAttempts = 10;

    /** SENT 记录保留天数 */
    private int retentionDays = 7;

    /** Inbox 记录保留天数 */
    private int inboxRetentionDays = 30;

    /** 保留期清理的单批行数（与 SQL 的 LIMIT 一致） */
    private int cleanupBatchSize = 500;

    /** 单次清理任务最多跑多少批，避免一次跑太久占着 DB */
    private int cleanupMaxBatches = 20;

    /** SENDING 超过该分钟数视为实例崩溃，回收为 PENDING */
    private int stuckMinutes = 5;

    /** 健康检查：最老 PENDING 超过该分钟数转 DOWN */
    private int healthPendingMinutes = 10;

    /** Health probe scope, configured per service with the local producer name. */
    private List<String> healthProducers = List.of();
}
