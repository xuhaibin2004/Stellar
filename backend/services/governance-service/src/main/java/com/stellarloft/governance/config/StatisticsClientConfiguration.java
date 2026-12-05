package com.stellarloft.governance.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.governance.client.ContentStatsFeignApi;
import com.stellarloft.governance.client.FeignStatisticsSnapshotFacade;
import com.stellarloft.governance.client.IdentityStatsFeignApi;
import com.stellarloft.governance.client.MailStatsFeignApi;
import com.stellarloft.governance.client.StatisticsSnapshotFacade;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 三域统计快照 RPC 装配：identity / content / mail 各一个 Feign 客户端，
 * 对外只暴露一个 {@link StatisticsSnapshotFacade} Bean。
 *
 * <p>垂直拆分的直接结果：治理域只读自己库里的 {@code t_report} / {@code t_moderation_log}，
 * 其余维度全部经这里取回。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {
        IdentityStatsFeignApi.class,
        ContentStatsFeignApi.class,
        MailStatsFeignApi.class
})
public class StatisticsClientConfiguration {

    @Bean
    public StatisticsSnapshotFacade statisticsSnapshotFacade(IdentityStatsFeignApi identityStatsFeignApi,
                                                             ContentStatsFeignApi contentStatsFeignApi,
                                                             MailStatsFeignApi mailStatsFeignApi,
                                                             ObjectMapper objectMapper) {
        return new FeignStatisticsSnapshotFacade(
                identityStatsFeignApi, contentStatsFeignApi, mailStatsFeignApi, objectMapper);
    }
}
