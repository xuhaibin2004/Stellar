package com.stellarloft.notification.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.notification.service.NotificationStreamService;
import com.stellarloft.notification.support.RedisSsePushPublisher;
import com.stellarloft.notification.support.ResilientSseBroadcastManager;
import com.stellarloft.notification.support.SsePushPublisher;
import com.stellarloft.notification.support.SsePushSubscriber;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * SSE 跨实例广播装配：{@code stellar.redis.enabled=true} 时把推送改为 Redis Pub/Sub。
 *
 * <p>关闭时本类整体不生效，{@link NotificationStreamService} 退回「只投递本机连接」的单实例行为，
 * 单测与无 Redis 的本地启动都不受影响。
 *
 * <p>开启但 Redis 失联时不再拖垮启动（冒烟 BUG-02）：订阅容器由
 * {@link ResilientSseBroadcastManager} 弹性托管（失败后台重试）；发布失败向上抛出，离线推送由数据库通知兜底。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass({StringRedisTemplate.class, RedisMessageListenerContainer.class})
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class SseBroadcastConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public SsePushPublisher ssePushPublisher(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        return new RedisSsePushPublisher(redisTemplate, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public SsePushSubscriber ssePushSubscriber(ObjectMapper objectMapper,
                                               NotificationStreamService notificationStreamService) {
        return new SsePushSubscriber(objectMapper, notificationStreamService);
    }

    @Bean
    @ConditionalOnMissingBean(name = "ssePushListenerContainer")
    public ResilientSseBroadcastManager ssePushListenerContainer(RedisConnectionFactory connectionFactory,
                                                                 SsePushSubscriber ssePushSubscriber,
                                                                 @Value("${stellar.notification.sse.health-check-interval-ms:60000}")
                                                                 long healthCheckIntervalMillis) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setBeanName("ssePushListenerContainer");
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(ssePushSubscriber, new ChannelTopic(RedisSsePushPublisher.CHANNEL));
        return new ResilientSseBroadcastManager(container,
                ResilientSseBroadcastManager.RETRY_INTERVAL_MILLIS, healthCheckIntervalMillis);
    }
}
