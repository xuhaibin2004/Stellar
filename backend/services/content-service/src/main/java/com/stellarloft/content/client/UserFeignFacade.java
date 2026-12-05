package com.stellarloft.content.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.remote.RemoteErrors;
import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.api.UserSearchItem;
import com.stellarloft.identity.api.UserSearchPage;
import com.stellarloft.identity.api.UserSearchQuery;
import com.stellarloft.identity.api.UserSuggestQuery;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * {@link UserFacade} 的 Feign 实现。
 *
 * <p>失败策略按「调用方能否继续工作」分三类，这是刻意的取舍：
 * <ul>
 *   <li><b>守卫类</b>（{@code requireActiveUser} / {@code assertCanCreateContent} /
 *       {@code checkBlockedPairs}）：fail-closed。
 *       身份服务不可用时放行等于让封禁用户或已拉黑用户绕过检查，宁可让这次请求失败。</li>
 *   <li><b>读取类</b>（作者摘要、关注列表、等级、快照、{@code findBlockedPairs} 旁路预筛）：
 *       fail-open 返回空/默认值。列表页少显示一个昵称，好过整页 500。</li>
 *   <li><b>计数类写入</b>（发帖数、获赞数、声望、徽章）：吞掉异常只告警。
 *       这些都是派生计数，丢一次可由后续重算补偿；让发帖事务因它回滚才是真故障。</li>
 * </ul>
 *
 * <p>业务错误（远端返回 4xx + 业务 code）不吞：那是调用方的参数/权限问题，必须原样上抛。
 */
public class UserFeignFacade implements UserFacade {

    private static final Logger log = LoggerFactory.getLogger(UserFeignFacade.class);

    private final UserFeignApi api;
    private final ObjectMapper objectMapper;

    public UserFeignFacade(UserFeignApi api, ObjectMapper objectMapper) {
        this.api = api;
        this.objectMapper = objectMapper;
    }

    @Override
    public UserBrief requireActiveUser(Long userId) {
        return unwrap("requireActiveUser", userId, () -> api.requireActiveUser(userId));
    }

    @Override
    public void assertCanCreateContent(Long userId) {
        unwrap("assertCanCreateContent", userId, () -> api.assertCanCreateContent(userId));
    }

    @Override
    public ReputationLevel levelOf(Long userId) {
        return readOr("levelOf", userId, () -> unwrap("levelOf", userId, () -> api.levelOf(userId)),
                ReputationLevel.of(0));
    }

    @Override
    public AuthorSnapshot authorSnapshot(Long userId) {
        return readOr("authorSnapshot", userId,
                () -> unwrap("authorSnapshot", userId, () -> api.authorSnapshot(userId)),
                new AuthorSnapshot("USER", 0L, 0));
    }

    @Override
    public Map<Long, UserBrief> findBriefs(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        return readOr("findBriefs", null, () -> unwrap("findBriefs", null, () -> api.findBriefs(ids)), Map.of());
    }

    @Override
    public List<Long> listFolloweeIds(Long userId) {
        return readOr("listFolloweeIds", userId,
                () -> unwrap("listFolloweeIds", userId, () -> api.listFolloweeIds(userId)), List.of());
    }

    @Override
    public Map<String, Long> findActiveUserIdsByUsernames(Collection<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return Map.of();
        }
        return readOr("findActiveUserIdsByUsernames", null,
                () -> unwrap("findActiveUserIdsByUsernames", null,
                        () -> api.findActiveUserIdsByUsernames(usernames)), Map.of());
    }

    @Override
    public Set<BlockPair> checkBlockedPairs(Collection<BlockPair> pairs) {
        List<BlockPair> valid = normalizePairs(pairs);
        if (valid.isEmpty()) {
            return Set.of();
        }
        // 守卫类：走 unwrap，远端不可用即 50000，绝不放行
        Set<BlockPair> blocked = unwrap("checkBlockedPairs", null, () -> api.findBlockedPairs(valid));
        if (blocked == null) {
            // 空响应不能当成「无拉黑关系」——那等于把守卫静默关掉
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务返回空拉黑结果");
        }
        return blocked;
    }

    @Override
    public Set<BlockPair> findBlockedPairs(Collection<BlockPair> pairs) {
        List<BlockPair> valid = normalizePairs(pairs);
        if (valid.isEmpty()) {
            return Set.of();
        }
        return readOr("findBlockedPairs", null,
                () -> unwrap("findBlockedPairs", null, () -> api.findBlockedPairs(valid)), Set.of());
    }

    @Override
    public List<Long> listBlockedRelationIds(Long viewerId) {
        if (viewerId == null) {
            // 游客视角零开销：不发 RPC，也不参与任何缓存
            return List.of();
        }
        return readOr("listBlockedRelationIds", viewerId,
                () -> unwrap("listBlockedRelationIds", viewerId,
                        () -> api.listBlockedRelationIds(viewerId)),
                List.of());
    }

    /** 去掉 null 与半空 Pair 并去重；空结果由调用方短路，不发起 RPC */
    private static List<BlockPair> normalizePairs(Collection<BlockPair> pairs) {
        if (pairs == null || pairs.isEmpty()) {
            return List.of();
        }
        return pairs.stream()
                .filter(Objects::nonNull)
                .filter(pair -> pair.blockerId() != null && pair.blockedId() != null)
                .distinct()
                .toList();
    }

    @Override
    public void adjustPostCount(Long userId, int delta) {
        fireAndForget("adjustPostCount", userId, () -> api.adjustPostCount(userId, delta));
    }

    @Override
    public void adjustLikeReceivedCount(Long userId, int delta) {
        fireAndForget("adjustLikeReceivedCount", userId, () -> api.adjustLikeReceivedCount(userId, delta));
    }

    @Override
    public void adjustAnswerCount(Long userId, int delta) {
        fireAndForget("adjustAnswerCount", userId, () -> api.adjustAnswerCount(userId, delta));
    }

    @Override
    public UserSearchPage searchUsers(List<String> patterns, String q, String prefix, String sort,
                                      int offset, int limit, Collection<Long> excludeUserIds) {
        // 搜索是内容域读路径，但数据在 identity：失败即抛错（fail-closed），不能假装「没搜到」
        UserSearchQuery query = new UserSearchQuery(patterns, q, prefix, sort, offset, limit,
                toIdList(excludeUserIds));
        UserSearchPage page = unwrap("searchUsers", null, () -> api.searchUsers(query));
        return page == null ? new UserSearchPage(List.of(), 0) : page;
    }

    @Override
    public List<UserSearchItem> suggestUsers(String q, String prefix, String pattern, int limit,
                                             Collection<Long> excludeUserIds) {
        UserSuggestQuery query = new UserSuggestQuery(q, prefix, pattern, limit, toIdList(excludeUserIds));
        List<UserSearchItem> items = unwrap("suggestUsers", null, () -> api.suggestUsers(query));
        return items == null ? List.of() : items;
    }

    @Override
    public List<UserProfileSyncedEvent> projectionPage(long afterId, int limit) {
        List<UserProfileSyncedEvent> page = unwrap("projectionPage", null,
                () -> api.projectionPage(afterId, limit));
        return page == null ? List.of() : page;
    }

    private static List<Long> toIdList(Collection<Long> ids) {
        return ids == null || ids.isEmpty() ? null : ids.stream().filter(Objects::nonNull).distinct().toList();
    }

    @Override
    public void adjustAcceptedAnswerCount(Long userId, int delta) {
        fireAndForget("adjustAcceptedAnswerCount", userId, () -> api.adjustAcceptedAnswerCount(userId, delta));
    }

    @Override
    public void adjustQuestionCount(Long userId, int delta) {
        fireAndForget("adjustQuestionCount", userId, () -> api.adjustQuestionCount(userId, delta));
    }

    @Override
    public void adjustReputation(Long userId, ReputationAction action, String targetType, Long targetId) {
        fireAndForget("adjustReputation", userId,
                () -> api.adjustReputation(userId, action.name(), targetType, targetId));
    }

    @Override
    public void revokePostInteractions(Long authorId, Long postId, int likeCount, int favoriteCount) {
        fireAndForget("revokePostInteractions", authorId,
                () -> api.revokePostInteractions(authorId, postId, likeCount, favoriteCount));
    }

    @Override
    public void revokeAnswerInteractions(Long authorId, Long answerId, int upvoteCount) {
        fireAndForget("revokeAnswerInteractions", authorId,
                () -> api.revokeAnswerInteractions(authorId, answerId, upvoteCount));
    }

    @Override
    public void awardBadge(Long userId, String badgeCode) {
        fireAndForget("awardBadge", userId, () -> api.awardBadge(userId, badgeCode));
    }

    // ===== 统一拆封与失败处理 =====

    /** 守卫类：远端不可用即抛 50000，业务错误原样上抛 */
    private <T> T unwrap(String op, Long userId, RemoteCall<ApiResponse<T>> call) {
        ApiResponse<T> response;
        try {
            response = call.execute();
        } catch (FeignException e) {
            throw translate(op, userId, e);
        }
        if (response == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务返回空响应: " + op);
        }
        if (response.code() != ErrorCode.SUCCESS.getCode()) {
            throw new BizException(ErrorCode.of(response.code()), response.message());
        }
        return response.data();
    }

    /** 读取类：任何异常都退化成兜底值 */
    private <T> T readOr(String op, Long userId, RemoteCall<T> call, T fallback) {
        try {
            T value = call.execute();
            return value == null ? fallback : value;
        } catch (RuntimeException e) {
            warnOnce(op, userId, e);
            return fallback;
        }
    }

    /** 计数类写入：异常只告警，绝不让它中断调用方事务 */
    private void fireAndForget(String op, Long userId, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            warnOnce(op, userId, e);
        }
    }

    private BizException translate(String op, Long userId, FeignException e) {
        int status = e.status();
        if (status > 0) {
            BizException bizException = RemoteErrors.toBizException(status, e.contentUTF8(), objectMapper);
            log.debug("身份服务返回业务错误: op={}, userId={}, status={}, code={}",
                    op, userId, status, bizException.getErrorCode().getCode());
            return bizException;
        }
        log.warn("身份服务不可用: op={}, userId={}, err={}", op, userId, e.getMessage());
        return new BizException(ErrorCode.INTERNAL_ERROR, "身份服务不可用，请稍后重试");
    }

    private static void warnOnce(String op, Long userId, RuntimeException e) {
        log.warn("身份服务调用降级: op={}, userId={}, err={}", op, userId, e.toString());
    }

    @FunctionalInterface
    private interface RemoteCall<T> {
        T execute();
    }
}
