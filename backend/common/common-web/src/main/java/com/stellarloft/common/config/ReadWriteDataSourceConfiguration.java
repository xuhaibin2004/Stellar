package com.stellarloft.common.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.sql.DataSource;
import java.util.Map;

/**
 * 读写分离双连接池装配（PERF-01 / PERF-03）。
 *
 * <p>为读路径（{@code @Transactional(readOnly = true)} 或 HTTP {@code GET/HEAD}）与写路径
 * 分配独立 Hikari 池；读池强制 {@code readOnly=true}，写操作误路由会直接失败。
 * 角色级 URL 支持 {@code url} 与 {@code jdbc-url} 两种写法，未配置时回退
 * {@code spring.datasource.*}。
 *
 * <p>外层 {@link LazyConnectionDataSourceProxy} 保证命中缓存、未实际触发 JDBC 的只读事务
 * 不会提前借用物理连接。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass({HikariDataSource.class, AbstractRoutingDataSource.class, LazyConnectionDataSourceProxy.class})
@ConditionalOnProperty(prefix = "stellar.datasource.rw-split", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(RwSplitProperties.class)
public class ReadWriteDataSourceConfiguration {

    enum DataSourceRole {
        READ,
        WRITE
    }

    @Bean(name = "readDataSource", destroyMethod = "close")
    public HikariDataSource readDataSource(Environment environment, RwSplitProperties properties) {
        return buildPool(environment, properties.getRead(), true, "stellar-read-pool");
    }

    @Bean(name = "writeDataSource", destroyMethod = "close")
    public HikariDataSource writeDataSource(Environment environment, RwSplitProperties properties) {
        return buildPool(environment, properties.getWrite(), false, "stellar-write-pool");
    }

    @Bean
    @Primary
    public DataSource routingDataSource(@Qualifier("readDataSource") HikariDataSource readPool,
                                        @Qualifier("writeDataSource") HikariDataSource writePool) {
        AbstractRoutingDataSource routing = new AbstractRoutingDataSource() {
            @Override
            protected Object determineCurrentLookupKey() {
                return resolveLookupKey();
            }
        };
        routing.setTargetDataSources(Map.of(
                DataSourceRole.READ, readPool,
                DataSourceRole.WRITE, writePool
        ));
        routing.setDefaultTargetDataSource(writePool);
        routing.afterPropertiesSet();
        return new LazyConnectionDataSourceProxy(routing);
    }

    static DataSourceRole resolveLookupKey() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    ? DataSourceRole.READ
                    : DataSourceRole.WRITE;
        }
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttrs) {
            String method = servletAttrs.getRequest().getMethod();
            if (HttpMethod.GET.matches(method) || HttpMethod.HEAD.matches(method)) {
                return DataSourceRole.READ;
            }
        }
        return DataSourceRole.WRITE;
    }

    private static HikariDataSource buildPool(Environment environment,
                                              RwSplitProperties.Pool role,
                                              boolean readOnly,
                                              String defaultPoolName) {
        HikariConfig config = new HikariConfig();
        // 先应用全局 Hikari 默认值，再应用角色覆盖
        Binder.get(environment).bind("spring.datasource.hikari", Bindable.ofInstance(config));

        String url = firstText(role.getJdbcUrl(), role.getUrl(),
                environment.getProperty("stellar.datasource.rw-split." + roleName(readOnly) + ".jdbc-url"),
                environment.getProperty("stellar.datasource.rw-split." + roleName(readOnly) + ".url"),
                environment.getProperty("spring.datasource.url"));
        if (StringUtils.hasText(url)) {
            config.setJdbcUrl(url);
        }
        String username = firstText(role.getUsername(), environment.getProperty("spring.datasource.username"));
        if (StringUtils.hasText(username)) {
            config.setUsername(username);
        }
        String password = firstText(role.getPassword(), environment.getProperty("spring.datasource.password"));
        if (password != null) {
            config.setPassword(password);
        }
        applyInt(role.getMaximumPoolSize(), environment,
                "stellar.datasource.rw-split." + roleName(readOnly) + ".maximum-pool-size",
                config::setMaximumPoolSize);
        applyInt(role.getMinimumIdle(), environment,
                "stellar.datasource.rw-split." + roleName(readOnly) + ".minimum-idle",
                config::setMinimumIdle);
        applyLong(role.getConnectionTimeout(), environment,
                "stellar.datasource.rw-split." + roleName(readOnly) + ".connection-timeout",
                config::setConnectionTimeout);
        applyLong(role.getMaxLifetime(), environment,
                "stellar.datasource.rw-split." + roleName(readOnly) + ".max-lifetime",
                config::setMaxLifetime);
        applyLong(role.getKeepaliveTime(), environment,
                "stellar.datasource.rw-split." + roleName(readOnly) + ".keepalive-time",
                config::setKeepaliveTime);

        config.setReadOnly(readOnly);
        config.setPoolName(defaultPoolName);
        config.setRegisterMbeans(true);
        return new HikariDataSource(config);
    }

    private static String roleName(boolean readOnly) {
        return readOnly ? "read" : "write";
    }

    private static String firstText(String... values) {
        for (String value : values) {
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return null;
    }

    private static void applyInt(Integer value, Environment environment, String key,
                                 java.util.function.IntConsumer setter) {
        Integer resolved = value != null ? value : environment.getProperty(key, Integer.class);
        if (resolved != null) {
            setter.accept(resolved);
        }
    }

    private static void applyLong(Long value, Environment environment, String key,
                                  java.util.function.LongConsumer setter) {
        Long resolved = value != null ? value : environment.getProperty(key, Long.class);
        if (resolved != null) {
            setter.accept(resolved);
        }
    }
}
