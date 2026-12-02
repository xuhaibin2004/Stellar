package com.stellarloft.common.lexicon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.config.SensitiveWordMatcherConfiguration;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 装配用例：三层条件（lexicon 开关 / Redis 开关 / Supplier 是否存在）与默认参数绑定。
 */
class SensitiveLexiconConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SensitiveWordMatcherConfiguration.class, SensitiveLexiconConfiguration.class)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    @DisplayName("Redis 关闭：发布器退化为 Noop，不注册订阅相关 Bean")
    void redisDisabledFallsBackToNoopPublisher() {
        runner.withPropertyValues("stellar.redis.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SensitiveWordSyncPublisher.class);
            assertThat(context.getBean(SensitiveWordSyncPublisher.class))
                    .isInstanceOf(NoopSensitiveWordSyncPublisher.class);
            assertThat(context).doesNotHaveBean(SensitiveWordSyncSubscriber.class);
            assertThat(context).doesNotHaveBean(ResilientSensitiveWordSyncManager.class);
            // 协调器始终存在：业务方注入它不会有「Bean 不存在」的坑
            assertThat(context).hasSingleBean(SensitiveWordSyncCoordinator.class);
            assertThat(context.getBean(SensitiveWordSyncCoordinator.class).hasSupplier()).isFalse();
        });
    }

    @Test
    @DisplayName("Redis 关闭且该键完全没配：同样退化为 Noop（matchIfMissing）")
    void missingRedisPropertyAlsoFallsBack() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SensitiveWordSyncPublisher.class))
                    .isInstanceOf(NoopSensitiveWordSyncPublisher.class);
        });
    }

    @Test
    @DisplayName("Redis 开启：注册 Redis 发布器与弹性订阅管理器，但不暴露裸的监听容器 Bean")
    void redisEnabledRegistersRedisPublisherAndManager() {
        runner.withPropertyValues("stellar.redis.enabled=true")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(SensitiveWordSyncPublisher.class))
                            .isInstanceOf(RedisSensitiveWordSyncPublisher.class);
                    assertThat(context).hasSingleBean(SensitiveWordSyncSubscriber.class);
                    assertThat(context).hasSingleBean(ResilientSensitiveWordSyncManager.class);
                    // 裸容器绝不能成为 Bean：否则会与 notification 的 SSE 容器串台
                    assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
                    assertThat(context.getBean(ResilientSensitiveWordSyncManager.class).isSubscribed())
                            .isFalse();
                });
    }

    @Test
    @DisplayName("总开关关闭：动态词库相关 Bean 全部缺席，只留匹配内核")
    void lexiconSwitchOffRemovesEveryBean() {
        runner.withPropertyValues("stellar.moderation.sensitive-lexicon.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SensitiveWordMatcher.class);
                    assertThat(context).doesNotHaveBean(SensitiveLexiconProperties.class);
                    assertThat(context).doesNotHaveBean(SensitiveWordSyncCoordinator.class);
                    assertThat(context).doesNotHaveBean(SensitiveWordSyncPublisher.class);
                    assertThat(context).doesNotHaveBean(ResilientSensitiveWordSyncManager.class);
                });
    }

    @Test
    @DisplayName("默认参数绑定：30s 对账 / 15s 首延迟 / 300ms 抖动 / 启动重试开启")
    void defaultsAreBound() {
        runner.run(context -> {
            SensitiveLexiconProperties properties = context.getBean(SensitiveLexiconProperties.class);
            assertThat(properties.isEnabled()).isTrue();
            assertThat(properties.isSyncEnabled()).isTrue();
            assertThat(properties.getSyncIntervalMs()).isEqualTo(30_000L);
            assertThat(properties.getSyncInitialDelayMs()).isEqualTo(15_000L);
            assertThat(properties.getMaxJitterMs()).isEqualTo(300L);
            assertThat(properties.isStartupRetries()).isTrue();
        });
    }

    @Test
    @DisplayName("显式覆盖参数生效")
    void explicitOverridesAreBound() {
        runner.withPropertyValues(
                "stellar.moderation.sensitive-lexicon.sync-interval-ms=5000",
                "stellar.moderation.sensitive-lexicon.sync-enabled=false",
                "stellar.moderation.sensitive-lexicon.max-jitter-ms=0").run(context -> {
            SensitiveLexiconProperties properties = context.getBean(SensitiveLexiconProperties.class);
            assertThat(properties.getSyncIntervalMs()).isEqualTo(5_000L);
            assertThat(properties.isSyncEnabled()).isFalse();
            assertThat(properties.getMaxJitterMs()).isZero();
        });
    }
}
