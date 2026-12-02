package com.stellarloft.content;

import com.stellarloft.content.config.ReviewProperties;
import com.stellarloft.content.config.TagProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 繁星阁 StellarLoft 后端内容服务启动类（端口 8090）。
 *
 * <p>过渡期 5 个服务共用 {@code stellarloft} 库，表结构由本服务的 Flyway 统一迁移；
 * 跨域只读 Mapper 白名单见 backend/README「过渡期共库与只读跨域 Mapper 白名单」。
 */
@SpringBootApplication(scanBasePackages = {
        "com.stellarloft.content", "com.stellarloft.common"})
@EnableConfigurationProperties({ReviewProperties.class, TagProperties.class})
public class StellarLoftApplication {

    public static void main(String[] args) {
        SpringApplication.run(StellarLoftApplication.class, args);
    }
}
