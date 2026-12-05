package com.stellarloft.content.client;

import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.api.UserSearchItem;
import com.stellarloft.identity.api.UserSearchPage;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@link UserFacade} 的读缓存装饰器。
 *
 * <p>只缓存「短时间内可容忍陈旧」的读取：作者摘要 / 声望等级 / 作者快照 / 关注列表 / 用户名解析。
 * 守卫类写入直接穿透；作者计数写入成功后主动驱逐该用户，避免先审后发规则读到旧内容数。
 *
 * <p>声望变更后主动清该用户的等级缓存：等级是从 reputation 算出来的，
 * 不清的话用户涨了 200 分还要等 TTL 才看到 L3。
 */
public class CachingUserFacade implements UserFacade {

    private final UserFacade delegate;
    private final UserSnapshotCache cache;

    public CachingUserFacade(UserFacade delegate, UserSnapshotCache cache) {
        this.delegate = delegate;
        this.cache = cache;
    }

    @Override
    public UserBrief requireActiveUser(Long userId) {
        return delegate.requireActiveUser(userId);
    }

    @Override
    public void assertCanCreateContent(Long userId) {
        delegate.assertCanCreateContent(userId);
    }

    @Override
    public ReputationLevel levelOf(Long userId) {
        if (userId == null) {
            return delegate.levelOf(null);
        }
        return cache.level(userId, delegate::levelOf);
    }

    @Override
    public AuthorSnapshot authorSnapshot(Long userId) {
        if (userId == null) {
            return delegate.authorSnapshot(null);
        }
        return cache.snapshot(userId, delegate::authorSnapshot);
    }

    @Override
    public Map<Long, UserBrief> findBriefs(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        return cache.briefs(ids, delegate::findBriefs);
    }

    @Override
    public List<Long> listFolloweeIds(Long userId) {
        if (userId == null) {
            return delegate.listFolloweeIds(null);
        }
        return cache.followees(userId, delegate::listFolloweeIds);
    }

    @Override
    public Map<String, Long> findActiveUserIdsByUsernames(Collection<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return Map.of();
        }
        return cache.activeUserIds(usernames, delegate::findActiveUserIdsByUsernames);
    }

    @Override
    public Set<BlockPair> checkBlockedPairs(Collection<BlockPair> pairs) {
        // 刻意不缓存：安全守卫上容忍陈旧等于给绕过留窗口
        return delegate.checkBlockedPairs(pairs);
    }

    @Override
    public Set<BlockPair> findBlockedPairs(Collection<BlockPair> pairs) {
        return delegate.findBlockedPairs(pairs);
    }

    @Override
    public List<Long> listBlockedRelationIds(Long viewerId) {
        // 刻意不缓存：拉黑关系变化后必须立即生效，且 identity 侧已有带主动失效的 BlockCache
        if (viewerId == null) {
            return List.of();
        }
        return delegate.listBlockedRelationIds(viewerId);
    }

    @Override
    public void adjustPostCount(Long userId, int delta) {
        delegate.adjustPostCount(userId, delta);
        evict(userId);
    }

    @Override
    public void adjustLikeReceivedCount(Long userId, int delta) {
        delegate.adjustLikeReceivedCount(userId, delta);
    }

    @Override
    public void adjustAnswerCount(Long userId, int delta) {
        delegate.adjustAnswerCount(userId, delta);
        evict(userId);
    }

    @Override
    public UserSearchPage searchUsers(List<String> patterns, String q, String prefix, String sort,
                                      int offset, int limit, Collection<Long> excludeUserIds) {
        // 搜索不缓存：结果依赖关键词 / 拉黑关系 / 实时投影，命中率低且一致性要求高
        return delegate.searchUsers(patterns, q, prefix, sort, offset, limit, excludeUserIds);
    }

    @Override
    public List<UserSearchItem> suggestUsers(String q, String prefix, String pattern, int limit,
                                             Collection<Long> excludeUserIds) {
        return delegate.suggestUsers(q, prefix, pattern, limit, excludeUserIds);
    }

    @Override
    public List<UserProfileSyncedEvent> projectionPage(long afterId, int limit) {
        return delegate.projectionPage(afterId, limit);
    }

    @Override
    public void adjustAcceptedAnswerCount(Long userId, int delta) {
        delegate.adjustAcceptedAnswerCount(userId, delta);
        evict(userId);
    }

    @Override
    public void adjustQuestionCount(Long userId, int delta) {
        delegate.adjustQuestionCount(userId, delta);
        evict(userId);
    }

    @Override
    public void adjustReputation(Long userId, ReputationAction action, String targetType, Long targetId) {
        delegate.adjustReputation(userId, action, targetType, targetId);
        if (userId != null) {
            cache.evict(userId);
        }
    }

    @Override
    public void revokePostInteractions(Long authorId, Long postId, int likeCount, int favoriteCount) {
        delegate.revokePostInteractions(authorId, postId, likeCount, favoriteCount);
        if (authorId != null) {
            cache.evict(authorId);
        }
    }

    @Override
    public void revokeAnswerInteractions(Long authorId, Long answerId, int upvoteCount) {
        delegate.revokeAnswerInteractions(authorId, answerId, upvoteCount);
        if (authorId != null) {
            cache.evict(authorId);
        }
    }

    @Override
    public void awardBadge(Long userId, String badgeCode) {
        delegate.awardBadge(userId, badgeCode);
    }

    private void evict(Long userId) {
        if (userId != null) {
            cache.evict(userId);
        }
    }
}
