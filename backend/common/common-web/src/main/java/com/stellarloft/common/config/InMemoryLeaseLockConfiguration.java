package com.stellarloft.common.config;

import com.stellarloft.common.redis.InMemoryLeaseLock;
import com.stellarloft.common.redis.LeaseLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryLeaseLockConfiguration {

    @Bean
    @ConditionalOnMissingBean(LeaseLock.class)
    public LeaseLock<?> inMemoryLeaseLock() {
        return new InMemoryLeaseLock();
    }
}
