package com.stellarloft.content.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * identity 内部用户接口的 Feign 声明（content 侧）。
 *
 * <p>只暴露 content 真正会调用的 15 个端点；返回 {@link ApiResponse} 由
 * {@link UserFeignFacade} 统一拆封，调用方不接触协议细节。
 */
@FeignClient(
        name = "stellar-identity",
        contextId = "contentUserFeignApi",
        path = "/internal/users",
        configuration = UserFeignSupportConfig.class)
public interface UserFeignApi {

    @GetMapping("/{userId}")
    ApiResponse<UserBrief> requireActiveUser(@PathVariable("userId") Long userId);

    @PostMapping("/{userId}/create-check")
    ApiResponse<Void> assertCanCreateContent(@PathVariable("userId") Long userId);

    @GetMapping("/{userId}/level")
    ApiResponse<ReputationLevel> levelOf(@PathVariable("userId") Long userId);

    @GetMapping("/{userId}/snapshot")
    ApiResponse<AuthorSnapshot> authorSnapshot(@PathVariable("userId") Long userId);

    @PostMapping("/briefs")
    ApiResponse<Map<Long, UserBrief>> findBriefs(@RequestBody Collection<Long> ids);

    @GetMapping("/{userId}/followees")
    ApiResponse<List<Long>> listFolloweeIds(@PathVariable("userId") Long userId);

    @PostMapping("/ids-by-usernames")
    ApiResponse<Map<String, Long>> findActiveUserIdsByUsernames(@RequestBody Collection<String> usernames);

    @PostMapping("/blocks/batch")
    ApiResponse<Set<BlockPair>> findBlockedPairs(@RequestBody Collection<BlockPair> pairs);

    @GetMapping("/{userId}/block-relations")
    ApiResponse<List<Long>> listBlockedRelationIds(@PathVariable("userId") Long userId);

    @PostMapping("/{userId}/counters/posts")
    ApiResponse<Void> adjustPostCount(@PathVariable("userId") Long userId, @RequestParam("delta") int delta);

    @PostMapping("/{userId}/counters/likes")
    ApiResponse<Void> adjustLikeReceivedCount(@PathVariable("userId") Long userId, @RequestParam("delta") int delta);

    @PostMapping("/{userId}/counters/answers")
    ApiResponse<Void> adjustAnswerCount(@PathVariable("userId") Long userId, @RequestParam("delta") int delta);

    @PostMapping("/{userId}/counters/questions")
    ApiResponse<Void> adjustQuestionCount(@PathVariable("userId") Long userId, @RequestParam("delta") int delta);

    @PostMapping("/{userId}/reputation")
    ApiResponse<Void> adjustReputation(@PathVariable("userId") Long userId,
                                       @RequestParam("action") String action,
                                       @RequestParam(value = "targetType", required = false) String targetType,
                                       @RequestParam(value = "targetId", required = false) Long targetId);

    @PostMapping("/{userId}/revoke/post")
    ApiResponse<Void> revokePostInteractions(@PathVariable("userId") Long userId,
                                             @RequestParam("postId") Long postId,
                                             @RequestParam("likeCount") int likeCount,
                                             @RequestParam("favoriteCount") int favoriteCount);

    @PostMapping("/{userId}/revoke/answer")
    ApiResponse<Void> revokeAnswerInteractions(@PathVariable("userId") Long userId,
                                               @RequestParam("answerId") Long answerId,
                                               @RequestParam("upvoteCount") int upvoteCount);

    @PostMapping("/{userId}/badges")
    ApiResponse<Void> awardBadge(@PathVariable("userId") Long userId,
                                 @RequestParam("badgeCode") String badgeCode);
}
