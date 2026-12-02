package com.stellarloft.content.client;

import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * content 侧使用的用户能力契约（远程 identity 服务的防腐层）。
 *
 * <p>只声明 content 实际调用的方法，不依赖 identity 的内部实体/实现类。
 */
public interface UserFacade {

    UserBrief requireActiveUser(Long userId);

    void assertCanCreateContent(Long userId);

    ReputationLevel levelOf(Long userId);

    AuthorSnapshot authorSnapshot(Long userId);

    Map<Long, UserBrief> findBriefs(Collection<Long> ids);

    List<Long> listFolloweeIds(Long userId);

    Map<String, Long> findActiveUserIdsByUsernames(Collection<String> usernames);

    /**
     * 写守卫专用：批量校验拉黑关系，<b>fail-closed</b>。
     *
     * <p>identity 不可用（超时 / 5xx / 空响应）一律抛 {@code 50000}，让本次写操作失败。
     * 写路径放行等于让拉黑当场失效，这与 {@link #requireActiveUser} 的守卫口径一致。
     */
    Set<BlockPair> checkBlockedPairs(Collection<BlockPair> pairs);

    /**
     * 读展示 / 旁路预筛专用：批量校验拉黑关系，<b>fail-open</b>。
     *
     * <p>identity 不可用时退化为「无拉黑关系」。只允许 {@code MentionServiceImpl} 这类
     * 不影响主事务的旁路使用；<b>写守卫必须用 {@link #checkBlockedPairs}</b>。
     */
    Set<BlockPair> findBlockedPairs(Collection<BlockPair> pairs);

    /**
     * 读展示 / 过滤专用：合并返回「我拉黑的」与「拉黑我的」用户 ID（identity 侧有界缓存）。
     *
     * <p>游客（{@code viewerId == null}）直接返回空列表且不发 RPC；远端不可用时 fail-open
     * 返回空列表，避免读路径因身份服务抖动整体雪崩。写守卫必须使用 {@link #checkBlockedPairs}。
     */
    List<Long> listBlockedRelationIds(Long viewerId);

    void adjustPostCount(Long userId, int delta);

    void adjustLikeReceivedCount(Long userId, int delta);

    void adjustAnswerCount(Long userId, int delta);

    void adjustQuestionCount(Long userId, int delta);

    void adjustReputation(Long userId, ReputationAction action, String targetType, Long targetId);

    void revokePostInteractions(Long authorId, Long postId, int likeCount, int favoriteCount);

    void revokeAnswerInteractions(Long authorId, Long answerId, int upvoteCount);

    void awardBadge(Long userId, String badgeCode);
}
