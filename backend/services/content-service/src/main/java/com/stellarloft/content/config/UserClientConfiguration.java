package com.stellarloft.content.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.content.client.CachingUserFacade;
import com.stellarloft.content.client.IdentityCommandFeignApi;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.client.UserFeignApi;
import com.stellarloft.content.client.UserFeignFacade;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 用户 RPC 装配：Feign 客户端 → 远程实现 → 缓存装饰器，对外只暴露一个 {@link UserFacade} Bean。
 *
 * <p>用 {@code @Bean} 而不是给两个实现都打 {@code @Component}，是为了避免注入歧义——
 * 装饰器必须确定性地包住远程实现。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {UserFeignApi.class, IdentityCommandFeignApi.class})
public class UserClientConfiguration {

    @Bean
    public UserFacade userFacade(UserFeignApi userFeignApi, UserSnapshotCache userSnapshotCache,
                                 ObjectMapper objectMapper) {
        return new CachingUserFacade(new UserFeignFacade(userFeignApi, objectMapper), userSnapshotCache);
    }
}
