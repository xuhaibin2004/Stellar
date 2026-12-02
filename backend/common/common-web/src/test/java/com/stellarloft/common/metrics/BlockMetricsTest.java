package com.stellarloft.common.metrics;

import com.stellarloft.identity.api.BlockDirection;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BlockMetricsTest {

    private SimpleMeterRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        Metrics.addRegistry(registry);
    }

    @AfterEach
    void tearDown() {
        Metrics.removeRegistry(registry);
        registry.close();
    }

    @Test
    void recordsEveryOperationResult() {
        BlockMetrics.recordOperation("block", "created");
        BlockMetrics.recordOperation("block", "idempotent");
        BlockMetrics.recordOperation("block", "duplicate_race");
        BlockMetrics.recordOperation("unblock", "deleted");
        BlockMetrics.recordOperation("unblock", "noop");

        assertThat(operation("block", "created")).isEqualTo(1.0);
        assertThat(operation("block", "idempotent")).isEqualTo(1.0);
        assertThat(operation("block", "duplicate_race")).isEqualTo(1.0);
        assertThat(operation("unblock", "deleted")).isEqualTo(1.0);
        assertThat(operation("unblock", "noop")).isEqualTo(1.0);
    }

    @Test
    void mapsEveryBlockDirection() {
        BlockMetrics.recordIntercepted("identity", "dir_target", BlockDirection.BLOCKED_BY_TARGET);
        BlockMetrics.recordIntercepted("identity", "dir_actor", BlockDirection.BLOCKED_BY_ACTOR);
        BlockMetrics.recordIntercepted("identity", "dir_mutual", BlockDirection.MUTUAL);

        assertThat(intercepted("identity", "dir_target", "by_target")).isEqualTo(1.0);
        assertThat(intercepted("identity", "dir_actor", "by_actor")).isEqualTo(1.0);
        assertThat(intercepted("identity", "dir_mutual", "mutual")).isEqualTo(1.0);
    }

    @Test
    void skipsNoneAndNullDirections() {
        BlockMetrics.recordIntercepted("identity", "none_enum", BlockDirection.NONE);
        BlockMetrics.recordIntercepted("identity", "null_enum", (BlockDirection) null);

        assertThat(registry.find("stellar.block.intercepted").tag("scene", "none_enum").meter()).isNull();
        assertThat(registry.find("stellar.block.intercepted").tag("scene", "null_enum").meter()).isNull();
    }

    @Test
    void mapsBooleanDirectionsAndSkipsBothFalse() {
        BlockMetrics.recordIntercepted("content", "bool_target", true, false);
        BlockMetrics.recordIntercepted("content", "bool_actor", false, true);
        BlockMetrics.recordIntercepted("content", "bool_mutual", true, true);
        BlockMetrics.recordIntercepted("content", "bool_none", false, false);

        assertThat(intercepted("content", "bool_target", "by_target")).isEqualTo(1.0);
        assertThat(intercepted("content", "bool_actor", "by_actor")).isEqualTo(1.0);
        assertThat(intercepted("content", "bool_mutual", "mutual")).isEqualTo(1.0);
        assertThat(registry.find("stellar.block.intercepted").tag("scene", "bool_none").meter()).isNull();
    }

    private double operation(String action, String result) {
        return registry.get("stellar.block.operations")
                .tag("action", action)
                .tag("result", result)
                .counter()
                .count();
    }

    private double intercepted(String service, String scene, String direction) {
        return registry.get("stellar.block.intercepted")
                .tag("service", service)
                .tag("scene", scene)
                .tag("direction", direction)
                .counter()
                .count();
    }
}
