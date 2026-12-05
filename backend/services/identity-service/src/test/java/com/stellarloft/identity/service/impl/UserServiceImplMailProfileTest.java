package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.MailUserProfile;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.ReputationLogMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserTechTagMapper;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.service.UserPunishmentExpiryService;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.common.cache.UserSnapshotCache;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@code mailProfile} 契约回归：mail 域用户目录的唯一数据来源。
 *
 * <p>三条不变量：
 * <ol>
 *   <li>不存在 / 已注销（{@code selectById} 被 {@code @TableLogic} 过滤）→ 20004；</li>
 *   <li><b>不过滤 status</b>：封禁用户仍须能收到账号安全邮件；</li>
 *   <li>只回 username / email / nickname，不泄露密码哈希、手机号等字段。</li>
 * </ol>
 */
class UserServiceImplMailProfileTest {

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), User.class);
    }

    private UserMapper userMapper;
    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        service = new UserServiceImpl(
                userMapper,
                mock(UserTechTagMapper.class),
                mock(UserFollowMapper.class),
                mock(ReputationLogMapper.class),
                mock(BadgeService.class),
                mock(ApplicationEventPublisher.class),
                mock(BlockService.class),
                mock(UserTokenService.class),
                mock(UserSnapshotCache.class),
                mock(UserPunishmentExpiryService.class),
                mock(SensitiveContentGuard.class));
    }

    @Test
    void returnsProfileForBannedUser() {
        User banned = new User();
        banned.setId(7L);
        banned.setUsername("alice");
        banned.setEmail("alice@example.com");
        banned.setNickname("小艾");
        banned.setStatus(User.STATUS_BANNED);
        banned.setPasswordHash("$2a$10$should-never-leak");
        when(userMapper.selectById(7L)).thenReturn(banned);

        MailUserProfile profile = service.mailProfile(7L);

        assertThat(profile.userId()).isEqualTo(7L);
        assertThat(profile.username()).isEqualTo("alice");
        assertThat(profile.email()).isEqualTo("alice@example.com");
        assertThat(profile.nickname()).isEqualTo("小艾");
        assertThat(profile.deleted()).isFalse();
    }

    @Test
    void missingOrDeletedUserThrows20004() {
        when(userMapper.selectById(9L)).thenReturn(null);

        assertThatThrownBy(() -> service.mailProfile(9L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    void nullUserIdIsNotFoundWithoutQuery() {
        assertThatThrownBy(() -> service.mailProfile(null))
                .isInstanceOf(BizException.class);
    }
}
