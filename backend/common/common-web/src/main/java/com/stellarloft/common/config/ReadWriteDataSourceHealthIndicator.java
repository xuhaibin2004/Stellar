package com.stellarloft.common.config;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 读写双池健康检查：同时暴露 active/idle/total/waiting，任一池停止即 DOWN。
 */
@Component
@ConditionalOnClass(HealthIndicator.class)
@ConditionalOnProperty(prefix = "stellar.datasource.rw-split", name = "enabled", havingValue = "true")
public class ReadWriteDataSourceHealthIndicator implements HealthIndicator {

    private final HikariDataSource readPool;
    private final HikariDataSource writePool;

    public ReadWriteDataSourceHealthIndicator(@Qualifier("readDataSource") HikariDataSource readPool,
                                              @Qualifier("writeDataSource") HikariDataSource writePool) {
        this.readPool = readPool;
        this.writePool = writePool;
    }

    @Override
    public Health health() {
        boolean up = readPool.isRunning() && writePool.isRunning();
        return (up ? Health.up() : Health.down())
                .withDetail("read", poolDetails(readPool))
                .withDetail("write", poolDetails(writePool))
                .build();
    }

    private static java.util.Map<String, Object> poolDetails(HikariDataSource pool) {
        HikariPoolMXBean mx = pool.getHikariPoolMXBean();
        java.util.Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("running", pool.isRunning());
        details.put("jdbcUrl", mask(pool.getJdbcUrl()));
        if (mx != null) {
            details.put("active", mx.getActiveConnections());
            details.put("idle", mx.getIdleConnections());
            details.put("total", mx.getTotalConnections());
            details.put("waiting", mx.getThreadsAwaitingConnection());
        }
        return details;
    }

    private static String mask(String url) {
        if (url == null) {
            return null;
        }
        int at = url.indexOf('@');
        return at < 0 ? url : url.substring(0, url.indexOf("//") + 2) + "***@" + url.substring(at + 1);
    }
}
