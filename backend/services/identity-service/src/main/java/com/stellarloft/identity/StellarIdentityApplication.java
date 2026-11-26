package com.stellarloft.identity;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 繁星阁 StellarLoft 身份与安全服务启动类（端口 8094）。
 *
 * <p>过渡期 5 个服务共用 {@code stellarloft} 库，本服务关闭 Flyway，由 content-service 统一迁移。
 */
@SpringBootApplication(scanBasePackages = {"com.stellarloft.identity", "com.stellarloft.common"})
public class StellarIdentityApplication {

    public static void main(String[] args) {
        SpringApplication.run(StellarIdentityApplication.class, args);
    }
}
