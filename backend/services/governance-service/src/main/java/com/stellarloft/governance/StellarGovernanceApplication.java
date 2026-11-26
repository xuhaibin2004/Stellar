package com.stellarloft.governance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 繁星阁 StellarLoft 治理与运营统计服务启动类（端口 8093）。
 *
 * <p>过渡期 5 个服务共用 {@code stellarloft} 库，本服务关闭 Flyway，由 content-service 统一迁移。
 * 运营统计允许跨域只读聚合，白名单见 backend/README。
 */
@SpringBootApplication(scanBasePackages = {"com.stellarloft.governance", "com.stellarloft.common"})
public class StellarGovernanceApplication {

    public static void main(String[] args) {
        SpringApplication.run(StellarGovernanceApplication.class, args);
    }
}
