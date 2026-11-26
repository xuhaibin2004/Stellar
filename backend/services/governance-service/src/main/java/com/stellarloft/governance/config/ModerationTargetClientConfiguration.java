package com.stellarloft.governance.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.governance.client.ContentModerationTargetFeignApi;
import com.stellarloft.governance.client.IdentityModerationTargetFeignApi;
import com.stellarloft.governance.client.ModerationTargetFeignContract;
import com.stellarloft.governance.client.NotificationModerationTargetFeignApi;
import com.stellarloft.governance.client.RemoteModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 治理处置目标 SPI 跨服务装配：为 {@link ReportTargetType#ALL} 八类目标注册远程 Feign 代理。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {
        ContentModerationTargetFeignApi.class,
        IdentityModerationTargetFeignApi.class,
        NotificationModerationTargetFeignApi.class
})
public class ModerationTargetClientConfiguration {

    @Bean
    public ModerationTargetHandler postModerationTargetHandler(ContentModerationTargetFeignApi api, ObjectMapper mapper) {
        return contentHandler(ReportTargetType.POST, api, mapper);
    }

    @Bean
    public ModerationTargetHandler commentModerationTargetHandler(ContentModerationTargetFeignApi api, ObjectMapper mapper) {
        return contentHandler(ReportTargetType.COMMENT, api, mapper);
    }

    @Bean
    public ModerationTargetHandler questionModerationTargetHandler(ContentModerationTargetFeignApi api, ObjectMapper mapper) {
        return contentHandler(ReportTargetType.QUESTION, api, mapper);
    }

    @Bean
    public ModerationTargetHandler answerModerationTargetHandler(ContentModerationTargetFeignApi api, ObjectMapper mapper) {
        return contentHandler(ReportTargetType.ANSWER, api, mapper);
    }

    @Bean
    public ModerationTargetHandler answerCommentModerationTargetHandler(ContentModerationTargetFeignApi api, ObjectMapper mapper) {
        return contentHandler(ReportTargetType.ANSWER_COMMENT, api, mapper);
    }

    @Bean
    public ModerationTargetHandler questionCommentModerationTargetHandler(ContentModerationTargetFeignApi api, ObjectMapper mapper) {
        return contentHandler(ReportTargetType.QUESTION_COMMENT, api, mapper);
    }

    @Bean
    public ModerationTargetHandler userModerationTargetHandler(IdentityModerationTargetFeignApi api, ObjectMapper mapper) {
        return new RemoteModerationTargetHandler(ReportTargetType.USER, api, mapper, "身份服务");
    }

    @Bean
    public ModerationTargetHandler messageModerationTargetHandler(NotificationModerationTargetFeignApi api, ObjectMapper mapper) {
        return new RemoteModerationTargetHandler(ReportTargetType.MESSAGE, api, mapper, "通知服务");
    }

    private static ModerationTargetHandler contentHandler(String targetType,
                                                          ModerationTargetFeignContract api,
                                                          ObjectMapper mapper) {
        return new RemoteModerationTargetHandler(targetType, api, mapper, "内容服务");
    }
}
