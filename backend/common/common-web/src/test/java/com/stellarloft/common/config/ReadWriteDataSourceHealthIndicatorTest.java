package com.stellarloft.common.config;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReadWriteDataSourceHealthIndicatorTest {

    @Test
    void borrowsAndValidatesBothConnectionsAndReportsSqlException() throws SQLException {
        var read = mock(HikariDataSource.class);
        var write = mock(HikariDataSource.class);
        var connection = mock(Connection.class);
        when(read.isRunning()).thenReturn(true);
        when(write.isRunning()).thenReturn(true);
        when(read.getConnection()).thenReturn(connection);
        when(connection.isValid(2)).thenReturn(true);
        when(write.getConnection()).thenThrow(new SQLException("sensitive connection information"));

        var health = new ReadWriteDataSourceHealthIndicator(read, write).health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails().get("write").toString())
                .contains("SQLException").doesNotContain("sensitive connection information");
        verify(read).getConnection();
        verify(write).getConnection();
        verify(connection).close();
    }

    @Test
    void masksUserInfoAndCaseInsensitiveSensitiveParameters() {
        assertThat(ReadWriteDataSourceHealthIndicator.mask(
                "jdbc:mysql://user:pass@db/foo?PassWord=sensitive&token=abc&ssl=true"))
                .isEqualTo("jdbc:mysql://***@db/foo?PassWord=***&token=***&ssl=true");
        assertThat(ReadWriteDataSourceHealthIndicator.mask("jdbc:h2:mem:test;PWD=value"))
                .isEqualTo("jdbc:h2:mem:test;PWD=***");
        assertThat(ReadWriteDataSourceHealthIndicator.mask("jdbc:oracle:thin:joe/pass@db:1521"))
                .isEqualTo("jdbc:oracle:thin:***@db:1521");
    }

    @Test
    void budgetValidationWorksWithoutDataSource() {
        new ApplicationContextRunner().withUserConfiguration(DataSourcePoolBudgetValidator.class)
                .run(context -> context.getBean(DataSourcePoolBudgetValidator.class).validate());
    }
}
