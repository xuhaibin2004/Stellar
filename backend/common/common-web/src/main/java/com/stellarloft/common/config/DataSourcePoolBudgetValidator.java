package com.stellarloft.common.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.ObjectProvider;

import javax.sql.DataSource;

/**
 * 连接池预算校验：按「单实例总池大小 × 期望实例数 + 预留」核对 MySQL max_connections。
 *
 * <p>默认只告警；cloud 环境通过 stellar.datasource.budget.fail-fast=true 启动失败，
 * 避免扩容后把数据库连接打满。
 */
@Slf4j
@Component
public class DataSourcePoolBudgetValidator {

    private final ObjectProvider<DataSource> dataSources;

    @Value("${stellar.datasource.budget.enabled:true}")
    private boolean enabled;

    @Value("${stellar.datasource.budget.cluster-pool-size:64}")
    private int clusterPoolSize;

    @Value("${stellar.datasource.budget.expected-instances:2}")
    private int expectedInstances;

    @Value("${stellar.datasource.budget.reserve:20}")
    private int reserve;

    @Value("${stellar.datasource.budget.fail-fast:false}")
    private boolean failFast;

    public DataSourcePoolBudgetValidator(ObjectProvider<DataSource> dataSources) {
        this.dataSources = dataSources;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void validate() {
        if (!enabled) {
            return;
        }
        DataSource dataSource = dataSources.getIfAvailable();
        if (dataSource == null) {
            return;
        }
        Integer maxConnections;
        try {
            maxConnections = new JdbcTemplate(dataSource)
                    .queryForObject("SELECT @@max_connections", Integer.class);
        } catch (RuntimeException e) {
            log.warn("连接池预算校验跳过：无法读取 @@max_connections: {}", e.toString());
            return;
        }
        if (maxConnections == null) {
            return;
        }
        long required = (long) clusterPoolSize * expectedInstances + reserve;
        if (maxConnections < required) {
            String message = "连接池预算不足: max_connections=" + maxConnections
                    + ", 需要=" + clusterPoolSize + "×" + expectedInstances + "+" + reserve
                    + "=" + required + "；请提高 MySQL max_connections 或下调各服务池大小";
            if (failFast) {
                throw new IllegalStateException(message);
            }
            log.error(message);
            return;
        }
        log.info("连接池预算校验通过: max_connections={}, required={}", maxConnections, required);
    }
}
