package com.stellarloft.common.config;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 读写双池健康检查：同时暴露 active/idle/total/waiting，任一池停止即 DOWN。
 */
@Component
@ConditionalOnClass(HealthIndicator.class)
@ConditionalOnProperty(prefix = "stellar.datasource.rw-split", name = "enabled", havingValue = "true")
public class ReadWriteDataSourceHealthIndicator implements HealthIndicator {

    private static final Pattern USERINFO = Pattern.compile("(://)[^/?;]*@");
    private static final Pattern ORACLE_USERINFO = Pattern.compile("(?i)^(jdbc:oracle:thin:)[^/@?]+/[^@?]+@");
    private static final Pattern SENSITIVE_PARAMETER = Pattern.compile(
            "(?i)([?&;](?:password|passwd|pwd|secret|token)=)[^&;]*");
    private final HikariDataSource readPool;
    private final HikariDataSource writePool;

    public ReadWriteDataSourceHealthIndicator(@Qualifier("readDataSource") HikariDataSource readPool,
                                              @Qualifier("writeDataSource") HikariDataSource writePool) {
        this.readPool = readPool;
        this.writePool = writePool;
    }

    @Override
    public Health health() {
        var read = poolDetails(readPool);
        var write = poolDetails(writePool);
        boolean up = Boolean.TRUE.equals(read.get("healthy")) && Boolean.TRUE.equals(write.get("healthy"));
        return (up ? Health.up() : Health.down())
                .withDetail("read", read)
                .withDetail("write", write)
                .build();
    }

    private static Map<String, Object> poolDetails(HikariDataSource pool) {
        HikariPoolMXBean mx = pool.getHikariPoolMXBean();
        Map<String, Object> details = new LinkedHashMap<>();
        boolean running = pool.isRunning();
        details.put("running", running);
        boolean healthy = false;
        if (running) {
            try (var connection = pool.getConnection()) {
                healthy = connection.isValid(2);
            } catch (SQLException e) {
                healthy = false;
                details.put("error", e.getClass().getSimpleName());
            }
        }
        details.put("healthy", healthy);
        details.put("jdbcUrl", mask(pool.getJdbcUrl()));
        if (mx != null) {
            details.put("active", mx.getActiveConnections());
            details.put("idle", mx.getIdleConnections());
            details.put("total", mx.getTotalConnections());
            details.put("waiting", mx.getThreadsAwaitingConnection());
        }
        return details;
    }

    static String mask(String url) {
        if (url == null) {
            return null;
        }
        String masked = USERINFO.matcher(url).replaceFirst("$1***@");
        masked = ORACLE_USERINFO.matcher(masked).replaceFirst("$1***@");
        return SENSITIVE_PARAMETER.matcher(masked).replaceAll("$1***");
    }
}
