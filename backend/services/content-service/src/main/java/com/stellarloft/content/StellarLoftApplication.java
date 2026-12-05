package com.stellarloft.content;

import com.stellarloft.content.config.ReviewProperties;
import com.stellarloft.content.config.TagProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 繁星阁 StellarLoft 后端内容服务启动类（端口 8090）。
 *
 * <p>本服务独占 {@code stellar_content} 库，表结构由本服务自己的 Flyway 基线
 * （{@code db/migration/V1__init_content.sql}）维护；跨库数据只经内部 RPC 或本域
 * {@code t_content_user_projection} 投影表获取，不再直查任何外部库的表。
 */
@SpringBootApplication(scanBasePackages = {
        "com.stellarloft.content", "com.stellarloft.common"})
@EnableConfigurationProperties({ReviewProperties.class, TagProperties.class})
public class StellarLoftApplication {

    public static void main(String[] args) {
        SpringApplication.run(StellarLoftApplication.class, args);
    }
}
