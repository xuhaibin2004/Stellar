package com.stellarloft.content.client;

import com.stellarloft.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * content → identity 的派生数据命令 Feign 客户端（Outbox relay 专用）。
 *
 * <p>每个命令携带 Outbox event_id，identity 以 (consumer,event_id) 幂等消费。
 */
@FeignClient(
        name = "stellar-identity",
        contextId = "contentIdentityCommandFeignApi",
        path = "/internal/users",
        configuration = UserFeignSupportConfig.class)
public interface IdentityCommandFeignApi {

    @PostMapping("/{userId}/counters/posts")
    ApiResponse<Void> adjustPostCount(@RequestHeader("X-Event-Id") String eventId,
                                      @PathVariable("userId") Long userId,
                                      @RequestParam("delta") int delta);

    @PostMapping("/{userId}/counters/likes")
    ApiResponse<Void> adjustLikeReceivedCount(@RequestHeader("X-Event-Id") String eventId,
                                              @PathVariable("userId") Long userId,
                                              @RequestParam("delta") int delta);

    @PostMapping("/{userId}/counters/answers")
    ApiResponse<Void> adjustAnswerCount(@RequestHeader("X-Event-Id") String eventId,
                                        @PathVariable("userId") Long userId,
                                        @RequestParam("delta") int delta);

    @PostMapping("/{userId}/counters/questions")
    ApiResponse<Void> adjustQuestionCount(@RequestHeader("X-Event-Id") String eventId,
                                          @PathVariable("userId") Long userId,
                                          @RequestParam("delta") int delta);

    @PostMapping("/{userId}/counters/accepted-answers")
    ApiResponse<Void> adjustAcceptedAnswerCount(@RequestHeader("X-Event-Id") String eventId,
                                                @PathVariable("userId") Long userId,
                                                @RequestParam("delta") int delta);

    @PostMapping("/{userId}/reputation")
    ApiResponse<Void> adjustReputation(@RequestHeader("X-Event-Id") String eventId,
                                       @PathVariable("userId") Long userId,
                                       @RequestParam("action") String action,
                                       @RequestParam(value = "targetType", required = false) String targetType,
                                       @RequestParam(value = "targetId", required = false) Long targetId);

    @PostMapping("/{userId}/revoke/post")
    ApiResponse<Void> revokePostInteractions(@RequestHeader("X-Event-Id") String eventId,
                                             @PathVariable("userId") Long userId,
                                             @RequestParam("postId") Long postId,
                                             @RequestParam("likeCount") int likeCount,
                                             @RequestParam("favoriteCount") int favoriteCount);

    @PostMapping("/{userId}/revoke/answer")
    ApiResponse<Void> revokeAnswerInteractions(@RequestHeader("X-Event-Id") String eventId,
                                               @PathVariable("userId") Long userId,
                                               @RequestParam("answerId") Long answerId,
                                               @RequestParam("upvoteCount") int upvoteCount);

    @PostMapping("/{userId}/badges")
    ApiResponse<Void> awardBadge(@RequestHeader("X-Event-Id") String eventId,
                                 @PathVariable("userId") Long userId,
                                 @RequestParam("badgeCode") String badgeCode);
}
