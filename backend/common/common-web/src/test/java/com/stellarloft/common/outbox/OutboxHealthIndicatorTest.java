package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OutboxHealthIndicatorTest {

    @Test
    void reportsDownOnDatabaseFailureAndSkipsUnconfiguredProducers() {
        var mapper = mock(OutboxMapper.class);
        var properties = new OutboxProperties();
        var indicator = new OutboxHealthIndicator(mapper, properties);
        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
        verifyNoInteractions(mapper);

        properties.setHealthProducers(List.of("identity"));
        when(mapper.countByStatus("identity", "FAILED"))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));
        var result = indicator.health();
        assertThat(result.getStatus()).isEqualTo(Status.DOWN);
        assertThat(result.getDetails()).containsEntry("error", "DataAccessResourceFailureException");
    }
}
