package com.stellarloft.notification;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 繁星阁 StellarLoft 站内通知与私信服务启动类（端口 8092）。
 *
 * <p>本服务独占 {@code stellar_notification} 库，表结构由本服务自己的 Flyway 基线
 * （{@code db/migration/V1__init_notification.sql}）维护。
 */
@SpringBootApplication(scanBasePackages = {"com.stellarloft.notification", "com.stellarloft.common"})
public class StellarNotificationApplication {

    public static void main(String[] args) {
        SpringApplication.run(StellarNotificationApplication.class, args);
    }
}
