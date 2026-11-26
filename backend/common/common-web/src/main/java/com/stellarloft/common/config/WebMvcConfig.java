package com.stellarloft.common.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Paths;

/**
 * Web MVC 配置：将 /uploads/** 映射为本地磁盘只读静态资源。
 *
 * <p>安全说明：
 * 1. 只读映射，不提供任何写入/执行入口；X-Content-Type-Options: nosniff 由 Spring Security
 *    默认响应头（HeaderWriterFilter）对所有请求统一添加，无需在此重复配置；
 * 2. 上传文件名由服务端生成 UUID，不含用户输入，杜绝路径穿越与脚本上传。
 */
@Configuration
@ConditionalOnProperty(prefix = "stellar.upload", name = "dir")
public class WebMvcConfig implements WebMvcConfigurer {

    private final String uploadDir;

    public WebMvcConfig(@Value("${stellar.upload.dir}") String uploadDir) {
        this.uploadDir = uploadDir;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 用 Path#toUri 生成合法 file:/// URI；直接拼 "file:" + Windows 路径会得到非法 URL
        String location = Paths.get(uploadDir).toAbsolutePath().normalize().toUri().toString();
        if (!location.endsWith("/")) {
            location += "/";
        }
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(location)
                .setCachePeriod(3600);
    }
}
