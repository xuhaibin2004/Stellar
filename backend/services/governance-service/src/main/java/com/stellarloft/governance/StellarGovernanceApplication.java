package com.stellarloft.governance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 繁星阁 StellarLoft 治理与运营统计服务启动类（端口 8093）。
 *
 * <p>本服务独占 {@code stellar_governance} 库，表结构由本服务自己的 Flyway 基线
 * （{@code db/migration/V1__init_governance.sql}）维护。运营统计通过 identity / content / mail
 * 的内部统计接口聚合，不再直查任何外部表。
 */
@SpringBootApplication(scanBasePackages = {"com.stellarloft.governance", "com.stellarloft.common"})
public class StellarGovernanceApplication {

    public static void main(String[] args) {
        SpringApplication.run(StellarGovernanceApplication.class, args);
    }
}
