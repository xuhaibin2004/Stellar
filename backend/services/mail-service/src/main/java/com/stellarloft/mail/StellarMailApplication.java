package com.stellarloft.mail;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 繁星阁 StellarLoft 邮件服务启动类（端口 8091）。
 *
 * <p>位于包 {@code com.stellarloft.mail}，扫描 mail 及 common 公共模块。
 */
@SpringBootApplication(scanBasePackages = {"com.stellarloft.mail", "com.stellarloft.common"})
public class StellarMailApplication {

    public static void main(String[] args) {
        SpringApplication.run(StellarMailApplication.class, args);
    }
}
