package com.stellarloft.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 网关转发头配置。
 *
 * <p>{@code allowed-hosts} 只匹配 host（端口不参与匹配），支持精确域名与
 * {@code *.example.com} 子域通配。为空表示不向下游转发 {@code X-Forwarded-Host}。
 */
@ConfigurationProperties(prefix = "stellar.gateway")
public class GatewayForwardedProperties {

    private List<String> allowedHosts = new ArrayList<>();

    public List<String> getAllowedHosts() {
        return allowedHosts;
    }

    public void setAllowedHosts(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts == null ? new ArrayList<>() : allowedHosts;
    }
}
