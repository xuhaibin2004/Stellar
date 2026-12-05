package com.stellarloft.content.client;

import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.api.UserSearchItem;
import com.stellarloft.identity.api.UserSearchPage;

import java.util.Collection;import java.util.List;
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

    /** 调整被采纳回答数（采纳 +1 / 切换或删除已采纳 -1；采纳榜只读该计数） */
    void adjustAcceptedAnswerCount(Long userId, int delta);

    void adjustQuestionCount(Long userId, int delta);

    /**
     * 用户搜索（数据所有者 identity 执行）：content 库没有 t_user，搜索必须走内部接口。
     *
     * <p>失败策略是 <b>fail-closed</b>：身份服务不可用时抛错，而不是返回「0 条结果」——
     * 让用户看到「搜不到」比 500 更有误导性。
     */
    UserSearchPage searchUsers(List<String> patterns, String q, String prefix, String sort,
                               int offset, int limit, Collection<Long> excludeUserIds);

    /** 搜索联想（用户名 / 昵称），最多 limit 条 */
    List<UserSearchItem> suggestUsers(String q, String prefix, String pattern, int limit,
                                      Collection<Long> excludeUserIds);

    /** 投影回填游标（运维）：按 id 升序导出未注销用户的投影快照 */
    List<UserProfileSyncedEvent> projectionPage(long afterId, int limit);

    void adjustReputation(Long userId, ReputationAction action, String targetType, Long targetId);

    void revokePostInteractions(Long authorId, Long postId, int likeCount, int favoriteCount);

    void revokeAnswerInteractions(Long authorId, Long answerId, int upvoteCount);

    void awardBadge(Long userId, String badgeCode);
}
