package com.stellarloft.common.config;

import com.stellarloft.common.config.ReadWriteDataSourceConfiguration.DataSourceRole;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;

class ReadWriteDataSourceConfigurationTest {

    @AfterEach
    void cleanup() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void routesReadOnlyTransactionAndHttpGetToReadPool() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        assertThat(ReadWriteDataSourceConfiguration.resolveLookupKey()).isEqualTo(DataSourceRole.READ);

        TransactionSynchronizationManager.setActualTransactionActive(false);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest("GET", "/api/posts")));
        assertThat(ReadWriteDataSourceConfiguration.resolveLookupKey()).isEqualTo(DataSourceRole.READ);
    }

    @Test
    void routesWriteTransactionAndHttpPostToWritePool() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest("GET", "/api/posts")));
        assertThat(ReadWriteDataSourceConfiguration.resolveLookupKey()).isEqualTo(DataSourceRole.WRITE);

        TransactionSynchronizationManager.setActualTransactionActive(false);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest("POST", "/api/posts")));
        assertThat(ReadWriteDataSourceConfiguration.resolveLookupKey()).isEqualTo(DataSourceRole.WRITE);

        RequestContextHolder.resetRequestAttributes();
        assertThat(ReadWriteDataSourceConfiguration.resolveLookupKey()).isEqualTo(DataSourceRole.WRITE);
    }

    @Test
    void bindsRoleUrlsAndForcesReadPoolReadOnly() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:h2:mem:default")
                .withProperty("spring.datasource.username", "default-user")
                .withProperty("spring.datasource.password", "default-pass");
        RwSplitProperties properties = new RwSplitProperties();
        properties.getRead().setUrl("jdbc:h2:mem:read-pool");
        properties.getRead().setMaximumPoolSize(3);
        properties.getWrite().setJdbcUrl("jdbc:h2:mem:write-pool");
        properties.getWrite().setMaximumPoolSize(4);

        ReadWriteDataSourceConfiguration configuration = new ReadWriteDataSourceConfiguration();
        try (HikariDataSource read = configuration.readDataSource(environment, properties);
             HikariDataSource write = configuration.writeDataSource(environment, properties)) {
            assertThat(read.getJdbcUrl()).isEqualTo("jdbc:h2:mem:read-pool");
            assertThat(read.isReadOnly()).isTrue();
            assertThat(read.getPoolName()).isEqualTo("stellar-read-pool");
            assertThat(read.getMaximumPoolSize()).isEqualTo(3);

            assertThat(write.getJdbcUrl()).isEqualTo("jdbc:h2:mem:write-pool");
            assertThat(write.isReadOnly()).isFalse();
            assertThat(write.getPoolName()).isEqualTo("stellar-write-pool");
            assertThat(write.getMaximumPoolSize()).isEqualTo(4);
        }
    }

    @Test
    void fallsBackToSpringDatasourceWhenRoleUrlMissing() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:h2:mem:fallback");
        RwSplitProperties properties = new RwSplitProperties();

        ReadWriteDataSourceConfiguration configuration = new ReadWriteDataSourceConfiguration();
        try (HikariDataSource read = configuration.readDataSource(environment, properties);
             HikariDataSource write = configuration.writeDataSource(environment, properties)) {
            assertThat(read.getJdbcUrl()).isEqualTo("jdbc:h2:mem:fallback");
            assertThat(write.getJdbcUrl()).isEqualTo("jdbc:h2:mem:fallback");
        }
    }
}
