package com.stellarloft.identity;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 繁星阁 StellarLoft 身份与安全服务启动类（端口 8094）。
 *
 * <p>本服务独占 {@code stellar_identity} 库，表结构由本服务自己的 Flyway 基线
 * （{@code db/migration/V1__init_identity.sql}）维护。
 */
@SpringBootApplication(scanBasePackages = {"com.stellarloft.identity", "com.stellarloft.common"})
public class StellarIdentityApplication {

    public static void main(String[] args) {
        SpringApplication.run(StellarIdentityApplication.class, args);
    }
}
