package com.stellarloft.governance.client;

import org.springframework.cloud.openfeign.FeignClient;

/** 内容域（POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT）处置目标 Feign 客户端。 */
@FeignClient(
        name = "stellar-content",
        contextId = "governanceContentTargetFeignApi",
        path = "/internal/moderation/targets",
        configuration = UserFeignSupportConfig.class)
public interface ContentModerationTargetFeignApi extends ModerationTargetFeignContract {
}
