package com.stellarloft.content.config;

import com.stellarloft.common.redis.LeaseLock;

import com.stellarloft.content.map.PostMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.map.PostViewMapper;
import com.stellarloft.content.map.QuestionViewMapper;
import com.stellarloft.content.map.ViewReceiptMapper;
import com.stellarloft.content.support.view.ViewDailyBuffer;
import com.stellarloft.content.support.view.ViewCounter;
import com.stellarloft.content.support.view.ViewFlushJob;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 浏览计数增量回刷与按日浏览行落库的装配；调度开关由 {@link ContentSchedulingConfig} 统一开启。
 *
 * <p>{@code stellar.view.buffered=false} 时整块关闭：浏览回到「每次首访直写数据库」的旧路径
 * （{@code t_post_view_daily} 继续承担去重职责），用于 Redis 长期不可用或需要强实时计数的场景。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "stellar.view", name = "buffered", havingValue = "true", matchIfMissing = true)
public class ViewBufferingConfig {

    @Bean
    public ViewFlushJob viewFlushJob(ViewCounter viewCounter,
                                     ViewDailyBuffer viewDailyBuffer,
                                     PostMapper postMapper,
                                     QuestionMapper questionMapper,
                                     PostViewMapper postViewMapper,
                                     QuestionViewMapper questionViewMapper,
                                     ViewReceiptMapper viewReceiptMapper,
                                     PlatformTransactionManager transactionManager,
                                     MeterRegistry meterRegistry,
                                     LeaseLock<?> leaseLock) {
        return new ViewFlushJob(viewCounter, viewDailyBuffer, postMapper, questionMapper,
                postViewMapper, questionViewMapper, viewReceiptMapper, transactionManager, meterRegistry, leaseLock);
    }
}
