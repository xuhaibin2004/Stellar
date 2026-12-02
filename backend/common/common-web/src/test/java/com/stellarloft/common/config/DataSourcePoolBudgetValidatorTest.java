package com.stellarloft.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 连接池预算校验必须能在没有数据源的切片上下文（如 {@code @WebMvcTest}）里安全启动。
 */
class DataSourcePoolBudgetValidatorTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ValidatorConfig.class);

    @Test
    void startsAndSkipsWhenNoDataSourceBeanIsPresent() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(DataSourcePoolBudgetValidator.class);

            context.getBean(DataSourcePoolBudgetValidator.class).validate();

            assertThat(context).hasNotFailed();
        });
    }

    @Test
    void warnsInsteadOfFailingWhenMaxConnectionsCannotBeRead() throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("no route to db"));

        runner.withBean("dataSource", DataSource.class, () -> dataSource).run(context -> {
            assertThat(context).hasNotFailed();

            context.getBean(DataSourcePoolBudgetValidator.class).validate();

            assertThat(context).hasNotFailed();
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class ValidatorConfig {
        @Bean
        DataSourcePoolBudgetValidator dataSourcePoolBudgetValidator(ObjectProvider<DataSource> dataSources) {
            return new DataSourcePoolBudgetValidator(dataSources);
        }
    }
}
