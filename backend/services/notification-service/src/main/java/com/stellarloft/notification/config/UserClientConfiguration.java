package com.stellarloft.notification.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.notification.client.CachingUserFacade;
import com.stellarloft.notification.client.UserFacade;
import com.stellarloft.notification.client.UserFeignApi;
import com.stellarloft.notification.client.UserFeignFacade;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 用户 RPC 装配：Feign 实现 + 读缓存装饰器，对外只暴露一个 {@link UserFacade} Bean。 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = UserFeignApi.class)
public class UserClientConfiguration {

    @Bean
    public UserFacade userFacade(UserFeignApi userFeignApi, UserSnapshotCache userSnapshotCache,
                                 ObjectMapper objectMapper) {
        return new CachingUserFacade(new UserFeignFacade(userFeignApi, objectMapper), userSnapshotCache);
    }
}
