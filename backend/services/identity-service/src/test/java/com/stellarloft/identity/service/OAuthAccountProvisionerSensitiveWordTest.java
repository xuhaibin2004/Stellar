package com.stellarloft.identity.service;

import com.stellarloft.common.sensitive.MatchMode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.common.sensitive.SensitiveWordRule;
import com.stellarloft.identity.client.GitHubOAuthClient.GitHubUserProfile;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserOAuthAccount;
import com.stellarloft.identity.map.UserOAuthAccountMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * GitHub 首次建号的敏感词「软兜底」：命中就换成干净等价物，<b>绝不阻断登录</b>。
 *
 * <p><b>为什么这里不能像注册那样拒收</b>：{@code login} / {@code name} / {@code bio} 都是
 * 第三方数据，用户自己控制不了。若按注册路径抛 {@code 400/10001}，
 * 一个 GitHub 主页简介恰好触发某个词的新用户<b>将永久无法通过第三方登录</b>——
 * 既不能改 GitHub 资料（他可能根本不知道是哪个词），也没有别的入口能建号。
 * 所以三档降级是：用户名换随机串、昵称退回用户名、简介置空；三档都发生也照样建号成功。
 *
 * <p>本类每条用例都断言「没有抛异常」+「{@code createUser} 恰好被调用一次」，
 * 因为「降级了但没建号」与「直接拒收」对用户是同一个结果，必须一起守住。
 */
class OAuthAccountProvisionerSensitiveWordTest {

    private static final long USER_ID = 100L;
    private static final String PROVIDER = "GITHUB";

    private UserService userService;
    private UserOAuthAccountMapper oauthAccountMapper;
    private SensitiveWordMatcher matcher;
    private OAuthAccountProvisioner provisioner;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        oauthAccountMapper = mock(UserOAuthAccountMapper.class);
        when(userService.createUser(any(User.class))).thenAnswer(invocation -> {
            User created = invocation.getArgument(0);
            created.setId(USER_ID);
            return created;
        });

        matcher = new SensitiveWordMatcher("");
        provisioner = new OAuthAccountProvisioner(userService, oauthAccountMapper,
                new SensitiveContentGuard(matcher, true));
    }

    @Test
    void cleanProfileIsStoredAsIs() {
        User created = provisioner.provisionNewUser(PROVIDER,
                profile("octocat", "The Octocat", "Java / 后端"), "octocat");

        assertThat(created.getUsername()).isEqualTo("octocat");
        assertThat(created.getNickname()).isEqualTo("The Octocat");
        assertThat(created.getBio()).isEqualTo("Java / 后端");
        verify(userService).createUser(any(User.class));
        verify(oauthAccountMapper).insert(any(UserOAuthAccount.class));
    }

    @Test
    void sensitiveLoginFallsBackToRandomUsernameAndStillCreatesTheAccount() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("porn", MatchMode.CONTAINS)), 1L);

        User created = assertCreates(
                profile("porn_star", null, null), "porn_star");

        // gh_ + 10 位随机小写字母数字：恒满足 ^[a-z0-9_]{3,20}$，且不含被命中的子串
        assertThat(created.getUsername()).matches("^gh_[a-z0-9]{10}$");
        // 昵称原本会继承 login（同样命中），于是退回已确认干净的用户名
        assertThat(created.getNickname()).isEqualTo(created.getUsername());
    }

    @Test
    void sensitiveNicknameFallsBackToTheAlreadyCleanUsername() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("porn", MatchMode.CONTAINS)), 1L);

        User created = assertCreates(profile("octocat", "porn lover", "Java / 后端"), "octocat");

        // 用户名干净 → 保持不变；昵称命中 → 退回用户名
        assertThat(created.getUsername()).isEqualTo("octocat");
        assertThat(created.getNickname()).isEqualTo("octocat");
        // 简介干净 → 保留
        assertThat(created.getBio()).isEqualTo("Java / 后端");
    }

    @Test
    void sensitiveBioIsDroppedToNull() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("porn", MatchMode.CONTAINS)), 1L);

        User created = assertCreates(profile("octocat", "The Octocat", "I love porn"), "octocat");

        assertThat(created.getUsername()).isEqualTo("octocat");
        assertThat(created.getNickname()).isEqualTo("The Octocat");
        // 简介本来就是可选项：置 null 而不是塞一句占位文案，避免再次命中
        assertThat(created.getBio()).isNull();
    }

    @Test
    void allThreeFieldsHittingStillCreatesTheAccount() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("porn", MatchMode.CONTAINS)), 1L);

        User created = assertCreates(profile("porn_star", "porn lover", "porn"), "porn_star");

        assertThat(created.getUsername()).matches("^gh_[a-z0-9]{10}$");
        assertThat(created.getNickname()).isEqualTo(created.getUsername());
        assertThat(created.getBio()).isNull();
        // 三档降级同时发生也只有一个结果：账号建成了
        assertThat(created.getId()).isEqualTo(USER_ID);
    }

    @Test
    void disablingTheSwitchKeepsTheOriginalProfile() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("porn", MatchMode.CONTAINS)), 1L);
        OAuthAccountProvisioner disabled = new OAuthAccountProvisioner(userService, oauthAccountMapper,
                new SensitiveContentGuard(matcher, false));

        User created = disabled.provisionNewUser(PROVIDER,
                profile("porn_star", "porn lover", "porn"), "porn_star");

        // 灰度关闭 = 回到阶段四之前的行为，一个字段都不改
        assertThat(created.getUsername()).isEqualTo("porn_star");
        assertThat(created.getNickname()).isEqualTo("porn lover");
        assertThat(created.getBio()).isEqualTo("porn");
    }

    /** 断言「没有抛异常」并且恰好建号一次，再返回被写入的用户 */
    private User assertCreates(GitHubUserProfile profile, String username) {
        User[] holder = new User[1];
        assertThatCode(() -> holder[0] = provisioner.provisionNewUser(PROVIDER, profile, username))
                .doesNotThrowAnyException();
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userService).createUser(captor.capture());
        assertThat(captor.getValue()).isSameAs(holder[0]);
        return holder[0];
    }

    private static GitHubUserProfile profile(String login, String name, String bio) {
        return new GitHubUserProfile("gh-uid-1", login, name, null, bio, "dev@example.com");
    }
}
