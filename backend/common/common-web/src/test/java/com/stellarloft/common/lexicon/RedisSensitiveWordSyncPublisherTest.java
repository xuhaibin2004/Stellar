package com.stellarloft.common.lexicon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.moderation.api.SensitiveWordConstants;
import com.stellarloft.moderation.api.SensitiveWordSyncSignal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisSensitiveWordSyncPublisherTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("发到约定频道，载荷只有版本号/时间/原因，绝不含词条")
    void publishesVersionOnlySignal() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisSensitiveWordSyncPublisher publisher = new RedisSensitiveWordSyncPublisher(redis, objectMapper);

        publisher.publishReloadSignal(42L, "SENSITIVE_WORD_CREATE");

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(redis).convertAndSend(eq(SensitiveWordConstants.REDIS_SYNC_CHANNEL), payload.capture());

        SensitiveWordSyncSignal signal =
                objectMapper.readValue(payload.getValue(), SensitiveWordSyncSignal.class);
        // JacksonConfig 把 long 全局序列化成字符串，这里同时守住 String → long 的往返
        assertThat(signal.version()).isEqualTo(42L);
        assertThat(signal.reason()).isEqualTo("SENSITIVE_WORD_CREATE");
        assertThat(payload.getValue()).doesNotContain("word", "normalizedWord", "matchMode");
    }

    @Test
    @DisplayName("Redis 抛异常时吞掉：数据库已提交，广播失败不能让管理员看到 500")
    void redisFailureIsSwallowed() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.convertAndSend(anyString(), anyString()))
                .thenThrow(new IllegalStateException("Redis 连接被拒绝"));
        RedisSensitiveWordSyncPublisher publisher = new RedisSensitiveWordSyncPublisher(redis, objectMapper);

        assertThatCode(() -> publisher.publishReloadSignal(1L, "SENSITIVE_WORD_CREATE"))
                .doesNotThrowAnyException();
        // 连续两次都要吞：第二次走的是限频 WARN 分支，不是异常分支
        assertThatCode(() -> publisher.publishReloadSignal(2L, "SENSITIVE_WORD_DELETE"))
                .doesNotThrowAnyException();
        verify(redis, times(2)).convertAndSend(anyString(), anyString());
    }

    @Test
    @DisplayName("reason 为 null 时序列化成空串，不产生 null 字段")
    void nullReasonBecomesEmpty() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisSensitiveWordSyncPublisher publisher = new RedisSensitiveWordSyncPublisher(redis, objectMapper);

        publisher.publishReloadSignal(3L, null);

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(redis).convertAndSend(eq(SensitiveWordConstants.REDIS_SYNC_CHANNEL), payload.capture());
        SensitiveWordSyncSignal signal =
                objectMapper.readValue(payload.getValue(), SensitiveWordSyncSignal.class);
        assertThat(signal.reason()).isEmpty();
        assertThat(signal.version()).isEqualTo(3L);
    }
}
