package com.stellarloft.governance.client;

import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 治理侧写命令缓存失效回归：角色升降 / DISABLED 启停 / 人工调分都会影响
 * brief / level / snapshot 缓存，四者必须先委派后失效；roleOf 是实时授权读，
 * 与封禁/禁言命令一样不读缓存、也不触发失效。
 */
class CachingUserFacadeTest {

    private final UserFeignFacade delegate = mock(UserFeignFacade.class);
    private final UserSnapshotCache cache = mock(UserSnapshotCache.class);
    private final CachingUserFacade facade = new CachingUserFacade(delegate, cache);

    private static AdminUserItem item() {
        return new AdminUserItem(7L, "u7", "昵称7", "USER", "ACTIVE", null, null, null, 0, 0, 0,
                LocalDateTime.now());
    }

    @Test
    void roleChangeEvictsUserSnapshot() {
        AdminUserItem item = item();
        when(delegate.updateRole(9L, 7L, "MODERATOR")).thenReturn(item);

        assertThat(facade.updateRole(9L, 7L, "MODERATOR")).isSameAs(item);

        verify(delegate).updateRole(9L, 7L, "MODERATOR");
        verify(cache, times(1)).evict(7L);
    }

    @Test
    void disableUserEvictsUserSnapshot() {
        AdminUserItem item = item();
        when(delegate.disableUser(9L, 7L, "长期灌水")).thenReturn(item);

        assertThat(facade.disableUser(9L, 7L, "长期灌水")).isSameAs(item);

        verify(delegate).disableUser(9L, 7L, "长期灌水");
        verify(cache, times(1)).evict(7L);
    }

    @Test
    void enableUserEvictsUserSnapshot() {
        AdminUserItem item = item();
        when(delegate.enableUser(9L, 7L)).thenReturn(item);

        assertThat(facade.enableUser(9L, 7L)).isSameAs(item);

        verify(delegate).enableUser(9L, 7L);
        verify(cache, times(1)).evict(7L);
    }

    @Test
    void reputationAdjustEvictsUserSnapshot() {
        AdminReputationAdjustResponse response = new AdminReputationAdjustResponse(7L, 10, -50, -10, 0,
                ReputationLevel.L1);
        when(delegate.adjustReputationByAdmin(9L, 7L, -50, "刷分处罚")).thenReturn(response);

        assertThat(facade.adjustReputationByAdmin(9L, 7L, -50, "刷分处罚")).isSameAs(response);

        verify(delegate).adjustReputationByAdmin(9L, 7L, -50, "刷分处罚");
        verify(cache, times(1)).evict(7L);
    }

    @Test
    void roleOfIsRealtimeReadAndNeverEvicts() {
        when(delegate.roleOf(7L)).thenReturn("ADMIN");

        assertThat(facade.roleOf(7L)).isEqualTo("ADMIN");

        verify(delegate).roleOf(7L);
        verifyNoInteractions(cache);
    }

    @Test
    void rolesOfIsRealtimeFailClosedAndNeverTouchesCache() {
        when(delegate.rolesOf(List.of(10L, 11L))).thenReturn(Map.of(10L, "USER"));

        assertThat(facade.rolesOf(List.of(10L, 11L))).isEqualTo(Map.of(10L, "USER"));

        verify(delegate).rolesOf(List.of(10L, 11L));
        verifyNoInteractions(cache);
    }

    @Test
    void verifyBannedCredentialsIsRealtimeDirectCallAndNeverTouchesCache() {
        BannedAccountVerifyRequest request = new BannedAccountVerifyRequest("stellar_dev", "pwd", "1.2.3.4", "UA");
        BannedAccountSnapshot snapshot = new BannedAccountSnapshot(7L, LocalDateTime.of(2099, 1, 1, 0, 0), "spam");
        when(delegate.verifyBannedCredentials(request)).thenReturn(snapshot);

        assertThat(facade.verifyBannedCredentials(request)).isSameAs(snapshot);

        verify(delegate).verifyBannedCredentials(request);
        verifyNoInteractions(cache);
    }

    @Test
    void punishmentStatusIsRealtimeDirectCallAndNeverTouchesCache() {
        UserPunishmentSnapshot snapshot = new UserPunishmentSnapshot(7L, "BANNED",
                LocalDateTime.of(2099, 1, 1, 0, 0), null, "spam");
        when(delegate.punishmentStatus(7L)).thenReturn(snapshot);

        assertThat(facade.punishmentStatus(7L)).isSameAs(snapshot);

        verify(delegate).punishmentStatus(7L);
        verifyNoInteractions(cache);
    }
}
