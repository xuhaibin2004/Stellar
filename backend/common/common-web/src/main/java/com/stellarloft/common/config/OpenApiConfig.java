package com.stellarloft.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * OpenAPI（Swagger UI）配置：挂 /swagger-ui.html，全局 Bearer 鉴权按钮。
 */
@Configuration
public class OpenApiConfig {

    private static final String SCHEME_NAME = "bearerAuth";

    @Bean
    public OpenAPI stellarOpenApi(
            @Value("${spring.application.name:stellar-service}") String applicationName,
            @Value("${stellar.openapi.description:}") String customDescription) {
        String description = StringUtils.hasText(customDescription)
                ? customDescription
                : "程序员社区论坛 —— 服务接口（" + applicationName + "）";
        return new OpenAPI()
                .info(new Info()
                        .title("繁星阁 StellarLoft API")
                        .description(description)
                        .version("0.2.0-SNAPSHOT"))
                .components(new Components().addSecuritySchemes(SCHEME_NAME,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("登录接口返回的 accessToken")))
                .addSecurityItem(new SecurityRequirement().addList(SCHEME_NAME));
    }
}
