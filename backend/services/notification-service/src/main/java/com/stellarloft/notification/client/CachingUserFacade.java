package com.stellarloft.notification.client;

import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.UserBrief;

import java.util.Collection;
import java.util.Map;

/** {@link UserFacade} 的读缓存装饰器（notification 侧）：只缓存作者摘要。 */
public class CachingUserFacade implements UserFacade {

    private final UserFacade delegate;
    private final UserSnapshotCache cache;

    public CachingUserFacade(UserFacade delegate, UserSnapshotCache cache) {
        this.delegate = delegate;
        this.cache = cache;
    }

    @Override
    public Map<Long, UserBrief> findBriefs(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        return cache.briefs(ids, delegate::findBriefs);
    }

    @Override
    public Map<Long, UserBrief> requireBriefs(Collection<Long> ids) {
        return delegate.requireBriefs(ids);
    }

    @Override
    public UserBrief requireActiveUser(Long userId) {
        return delegate.requireActiveUser(userId);
    }

    @Override
    public void assertCanCreateContent(Long userId) {
        delegate.assertCanCreateContent(userId);
    }
}
