package com.stellarloft.identity.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 账号导出目录与保留期配置。应用 yml 不改，默认值保证本地可直接运行。 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.account")
public class AccountExportProperties {

    private String exportDir = "./data/exports";

    private int retentionDays = 7;

    private int cleanupMaxBatches = 20;

    /** 单个导出 ZIP 上限（字节）；超出即 FAILED，避免 BLOB/内存无界增长。 */
    private long maxBytes = 32L * 1024 * 1024;

    @PostConstruct
    void validate() {
        if (exportDir == null || exportDir.isBlank()) {
            throw new IllegalStateException("stellar.account.export-dir 不能为空");
        }
        if (retentionDays < 1) {
            throw new IllegalStateException("stellar.account.retention-days 不能小于 1");
        }
        if (maxBytes < 1) {
            throw new IllegalStateException("stellar.account.max-bytes 不能小于 1");
        }
    }
}
