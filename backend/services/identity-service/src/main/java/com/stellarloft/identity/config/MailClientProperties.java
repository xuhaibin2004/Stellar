package com.stellarloft.identity.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * 邮件相关外链前缀配置（identity 侧只保留生成确认/重置/注销链接所需的 base-url）。
 */
@Getter
@ConfigurationProperties(prefix = "stellar.mail")
public class MailClientProperties {

    private static final String DEFAULT_BASE_URL = "http://localhost:5173";

    private String baseUrl = DEFAULT_BASE_URL;

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = trimTrailingSlashes(baseUrl);
    }

    @PostConstruct
    public void normalize() {
        this.baseUrl = StringUtils.hasText(this.baseUrl)
                ? trimTrailingSlashes(this.baseUrl)
                : DEFAULT_BASE_URL;
    }

    private static String trimTrailingSlashes(String value) {
        if (!StringUtils.hasText(value)) {
            return DEFAULT_BASE_URL;
        }
        String trimmed = value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return StringUtils.hasText(trimmed) ? trimmed : DEFAULT_BASE_URL;
    }
}
