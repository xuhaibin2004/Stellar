package com.stellarloft.identity.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 服务间内部调用共享令牌配置（{@code stellar.internal.*}）。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.internal")
public class CoreInternalProperties {

    public static final String HEADER_NAME = "X-Internal-Token";

    /** 服务间内部接口共享密钥；非 dev 环境必填 */
    private String token = "";
}
