package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.identity.entity.UserToken;
import com.stellarloft.identity.event.UserSessionsRevokedEvent;
import com.stellarloft.identity.map.UserTokenMapper;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.revocation.TokenRevocationStore;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserTokenServiceImplTest {

    private static final Long USER_ID = 42L;

    private final UserTokenMapper userTokenMapper = mock(UserTokenMapper.class);
    private final TokenRevocationStore revocationStore = mock(TokenRevocationStore.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final JwtProperties jwtProperties = new JwtProperties();

    private UserTokenServiceImpl service;

    @BeforeAll
    static void initEntityMetadata() {
        // LambdaUpdateWrapper 解析 UserToken::getUserId 依赖 MyBatis-Plus 的实体元数据缓存，
        // 纯单测没有 Mapper 扫描，需手动初始化一次
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                UserToken.class);
    }

    @BeforeEach
    void setUp() {
        jwtProperties.setAccessTokenExpireMinutes(30);
        service = new UserTokenServiceImpl(userTokenMapper, revocationStore, jwtProperties, eventPublisher);
    }

    @Test
    void revokeAllByUserIdWritesUserLevelMinIat() {
        when(userTokenMapper.update(any(), any())).thenReturn(2);

        int revoked = service.revokeAllByUserId(USER_ID);

        assertThat(revoked).isEqualTo(2);
        verify(revocationStore).revokeAll(USER_ID, Duration.ofMinutes(30));
        verify(eventPublisher).publishEvent(new UserSessionsRevokedEvent(USER_ID, UserTokenService.REASON_ALL));
    }

    @Test
    void revokeAllByUserIdStillRevokesAccessTokensWhenNoRefreshTokenMatched() {
        // 没有未吊销的 refresh token 也要写 min_iat：改密 / 强制下线时 access token 必须立刻失效
        when(userTokenMapper.update(any(), any())).thenReturn(0);

        assertThat(service.revokeAllByUserId(USER_ID)).isZero();

        verify(revocationStore).revokeAll(USER_ID, Duration.ofMinutes(30));
        verify(eventPublisher).publishEvent(new UserSessionsRevokedEvent(USER_ID, UserTokenService.REASON_ALL));
    }

    @Test
    void revokeOthersReturnsSessionIdsForAccessTokenRevocation() {
        UserToken row = new UserToken();
        row.setId(9L);
        row.setSessionId("session-9");
        row.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(userTokenMapper.selectList(any())).thenReturn(List.of(row));
        when(userTokenMapper.update(any(), any())).thenReturn(1);

        UserTokenService.RevokeOthersResult result = service.revokeOthers(USER_ID, "device-a");

        assertThat(result.count()).isEqualTo(1);
        assertThat(result.sessionIds()).containsExactly("session-9");
    }

    @Test
    void markRevokedOnlyTouchesTheRow() {
        when(userTokenMapper.update(any(), any())).thenReturn(1);

        assertThat(service.markRevoked(9L)).isTrue();

        verifyNoInteractions(revocationStore);
    }
}
