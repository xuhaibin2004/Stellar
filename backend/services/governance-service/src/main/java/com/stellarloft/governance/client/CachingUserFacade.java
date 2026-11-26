package com.stellarloft.governance.client;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.UserBrief;

import java.util.Collection;
import java.util.Map;

/**
 * {@link UserFacade} 的读缓存装饰器（governance 侧）。
 *
 * <p>只缓存展示用的作者摘要：举报列表、公告列表这类页面每行都要作者信息，
 * 一页 20 条就是 20 次 RPC；缓存后整页只发一次批量查询。
 *
 * <p>授权路径不经过缓存：{@link #requireActiveUser(Long)} 与 {@link #roleOf(Long)}
 * 直接委托远端，确保角色 / 封禁状态是实时的；后台分页与封禁/禁言命令同样不缓存。
 */
public class CachingUserFacade implements UserFacade {

    private final UserFacade delegate;
    private final UserSnapshotCache cache;

    public CachingUserFacade(UserFacade delegate, UserSnapshotCache cache) {
        this.delegate = delegate;
        this.cache = cache;
    }

    /** 展示用途，允许 fail-open；授权请使用 {@link #requireActiveUser(Long)} / {@link #roleOf(Long)} */
    @Override
    public Map<Long, UserBrief> findBriefs(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        return cache.briefs(ids, delegate::findBriefs);
    }

    /** 授权用：直连远端，不读缓存 */
    @Override
    public UserBrief requireActiveUser(Long userId) {
        return delegate.requireActiveUser(userId);
    }

    @Override
    public PageResult<AdminUserItem> adminPage(String keyword, String status, int page, int pageSize) {
        return delegate.adminPage(keyword, status, page, pageSize);
    }

    @Override
    public AdminUserItem ban(Long operatorId, Long targetId, Integer days, String reason) {
        AdminUserItem item = delegate.ban(operatorId, targetId, days, reason);
        if (targetId != null) {
            cache.evict(targetId);
        }
        return item;
    }

    @Override
    public AdminUserItem unban(Long operatorId, Long targetId) {
        AdminUserItem item = delegate.unban(operatorId, targetId);
        if (targetId != null) {
            cache.evict(targetId);
        }
        return item;
    }

    @Override
    public AdminUserItem mute(Long operatorId, Long targetId, int days, String reason) {
        return delegate.mute(operatorId, targetId, days, reason);
    }

    @Override
    public AdminUserItem unmute(Long operatorId, Long targetId) {
        return delegate.unmute(operatorId, targetId);
    }

    /** 授权用：直连远端，不读缓存 */
    @Override
    public String roleOf(Long userId) {
        return delegate.roleOf(userId);
    }
}
