package com.stellarloft.identity.service.impl;

import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.ReputationLogMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserTechTagMapper;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserPunishmentExpiryService;
import com.stellarloft.identity.service.UserTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserServiceImplCacheInvalidationTest {

    @Test
    void avatarAndCountChangesEvictUserCache() {
        UserMapper userMapper = mock(UserMapper.class);
        UserSnapshotCache cache = mock(UserSnapshotCache.class);
        when(userMapper.update(any(), any())).thenReturn(1);
        UserServiceImpl service = service(userMapper, cache);

        service.updateAvatarUrl(7L, "/uploads/avatars/a.png");
        service.adjustPostCount(7L, 1);

        verify(cache, times(2)).evictAfterCommit(7L);
    }

    @Test
    void createUserInvalidatesUsernameIndex() {
        UserMapper userMapper = mock(UserMapper.class);
        UserSnapshotCache cache = mock(UserSnapshotCache.class);
        when(userMapper.insert(any(User.class))).thenReturn(1);
        UserServiceImpl service = service(userMapper, cache);

        service.createUser(new User());

        verify(cache).evictUsernameIndexAfterCommit();
    }

    private static UserServiceImpl service(UserMapper userMapper, UserSnapshotCache cache) {
        return new UserServiceImpl(
                userMapper,
                mock(UserTechTagMapper.class),
                mock(UserFollowMapper.class),
                mock(ReputationLogMapper.class),
                mock(BadgeService.class),
                mock(ApplicationEventPublisher.class),
                mock(BlockService.class),
                mock(UserTokenService.class),
                cache,
                mock(UserPunishmentExpiryService.class),
                mock(SensitiveContentGuard.class));
    }
}
