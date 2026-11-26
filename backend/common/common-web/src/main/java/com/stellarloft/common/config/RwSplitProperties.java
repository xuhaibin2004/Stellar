package com.stellarloft.common.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 读写分离双池配置。角色级配置覆盖 spring.datasource / spring.datasource.hikari。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.datasource.rw-split")
public class RwSplitProperties {

    private boolean enabled;
    private Pool read = new Pool();
    private Pool write = new Pool();

    @Getter
    @Setter
    public static class Pool {
        /** 兼容常见写法；与 jdbcUrl 同时存在时 jdbcUrl 优先 */
        private String url;
        private String jdbcUrl;
        private String username;
        private String password;
        private Integer maximumPoolSize;
        private Integer minimumIdle;
        private Long connectionTimeout;
        private Long maxLifetime;
        private Long keepaliveTime;
    }
}
