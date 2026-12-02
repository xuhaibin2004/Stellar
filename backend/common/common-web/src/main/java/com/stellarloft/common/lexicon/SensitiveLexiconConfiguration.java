package com.stellarloft.common.lexicon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.config.SensitiveWordMatcherConfiguration;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.moderation.api.SensitiveWordConstants;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * 动态敏感词词库的同步引擎装配。
 *
 * <p><b>与 {@link SensitiveWordMatcherConfiguration} 的分工</b>：后者只做「配置字符串 → 匹配内核 Bean」，
 * 本类做「内核 + 拉取 SPI → 热更新引擎」。分成两个类是为了让前者保持纯适配器形态——
 * 它的既有用例直接 {@code new} 出来断言，一行都不用改，正好成为「无 Supplier 时行为与现网一致」
 * 的未修改证据。
 *
 * <p><b>三层条件</b>：
 * <ol>
 *   <li>{@code stellar.moderation.sensitive-lexicon.enabled}（缺省 true）——总开关，
 *       关掉后本类所有 Bean 都不注册，系统退回「启动环境变量静态词表」模式。</li>
 *   <li>{@code stellar.redis.enabled=true}——只有开了 Redis 才注册 Redis 发布器与订阅管理器。</li>
 *   <li>是否注册 {@link SensitiveWordSnapshotSupplier}——<b>不用 {@code @ConditionalOnBean} 判断</b>，
 *       由 {@link SensitiveWordSyncCoordinator#hasSupplier()} 在运行时用 {@link ObjectProvider} 解析。
 *       原因见该类 javadoc。</li>
 * </ol>
 *
 * <p><b>发布器为什么用两个互斥的 {@code @ConditionalOnProperty} 而不是
 * {@code @ConditionalOnMissingBean} 配对</b>：在组件扫描的 {@code @Configuration} 里，
 * {@code @ConditionalOnMissingBean} 的结果依赖 {@code @Bean} 方法的注册顺序（Spring 官方文档
 * 明确只在自动配置里可靠）。改用「Redis 开 → Redis 实现；Redis 关/缺省 → Noop」这种
 * 属性互斥，结果与顺序无关。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SensitiveLexiconProperties.class)
@ConditionalOnProperty(prefix = "stellar.moderation.sensitive-lexicon", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class SensitiveLexiconConfiguration {

    /**
     * 同步中枢：无论有没有 Supplier 都注册（无 Supplier 时全程惰性），
     * 这样业务方注入它不会有「Bean 不存在」的坑。
     */
    @Bean
    @ConditionalOnMissingBean
    public SensitiveWordSyncCoordinator sensitiveWordSyncCoordinator(
            SensitiveWordMatcher matcher,
            ObjectProvider<SensitiveWordSnapshotSupplier> supplierProvider,
            SensitiveLexiconProperties properties) {
        return new SensitiveWordSyncCoordinator(matcher, supplierProvider, properties);
    }

    /** Redis 开启时的发布器：只发版本号信号 */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
    public SensitiveWordSyncPublisher redisSensitiveWordSyncPublisher(StringRedisTemplate redisTemplate,
                                                                     ObjectMapper objectMapper) {
        return new RedisSensitiveWordSyncPublisher(redisTemplate, objectMapper);
    }

    /** Redis 关闭（或未配置）时的空实现：全站靠周期对账收敛 */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false",
            matchIfMissing = true)
    public SensitiveWordSyncPublisher noopSensitiveWordSyncPublisher() {
        return new NoopSensitiveWordSyncPublisher();
    }

    /** 广播订阅器：把信号解析后交给协调器 */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass({StringRedisTemplate.class, RedisMessageListenerContainer.class})
    @ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
    public SensitiveWordSyncSubscriber sensitiveWordSyncSubscriber(ObjectMapper objectMapper,
                                                                   SensitiveWordSyncCoordinator coordinator) {
        return new SensitiveWordSyncSubscriber(objectMapper, coordinator);
    }

    /**
     * 弹性订阅管理器。
     *
     * <p>容器在这里 {@code new} 出来交给管理器局部持有，<b>不注册成 Bean</b>——
     * 一旦暴露，notification 的 {@code ssePushListenerContainer} 或将来任何监听器都可能被注入
     * 到别人的容器里，造成订阅串台。
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass({StringRedisTemplate.class, RedisMessageListenerContainer.class})
    @ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
    public ResilientSensitiveWordSyncManager sensitiveWordSyncListenerContainer(
            RedisConnectionFactory connectionFactory,
            SensitiveWordSyncSubscriber subscriber,
            SensitiveWordSyncCoordinator coordinator) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setBeanName("sensitiveWordSyncListenerContainer");
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(subscriber, new ChannelTopic(SensitiveWordConstants.REDIS_SYNC_CHANNEL));
        return new ResilientSensitiveWordSyncManager(container, coordinator);
    }
}
