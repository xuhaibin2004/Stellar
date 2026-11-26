package com.stellarloft;

import com.stellarloft.gateway.GatewayForwardedProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 繁星阁 API 网关启动入口（{@code stellar-gateway:8080}，基于 Spring Cloud Gateway WebFlux + Nacos + Sentinel）。
 */
@SpringBootApplication
@EnableConfigurationProperties(GatewayForwardedProperties.class)
public class StellarGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(StellarGatewayApplication.class, args);
    }
}
