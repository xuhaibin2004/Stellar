package com.stellarloft.identity.service;

import com.stellarloft.identity.client.GitHubOAuthClient.GitHubUserProfile;
import com.stellarloft.identity.converter.UserOAuthAccountConverter;
import com.stellarloft.identity.domain.service.OAuthUsernameGenerator;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserOAuthAccount;
import com.stellarloft.identity.map.UserOAuthAccountMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 第三方 OAuth 首次自动建号事务编排器。
 *
 * <p>独立为单独 Spring Bean，确保调用方（{@code OAuthServiceImpl}）在遇到并发
 * {@code DuplicateKeyException} 时由独立新事务重试，避免同类自调用绕过代理或污染已回滚事务。
 *
 * <p><b>敏感词在这里是「软兜底」而不是「拒收」</b>（阶段四）：
 * GitHub 的 {@code login} / {@code name} / {@code bio} 是第三方数据，用户自己控制不了。
 * 若按注册路径那样抛 {@code 400/10001}，一个 GitHub 主页简介恰好触发某个词的新用户
 * <b>将永久无法通过第三方登录</b>——这比放过一个词严重得多。因此这里改为
 * 「命中就换成干净的等价物，仍然建号成功」：
 * <ol>
 *   <li>{@code username} 命中 → 改用 {@code gh_<10 位随机>}（与用户名冲突兜底同一个生成器）；</li>
 *   <li>{@code nickname} 命中 → 回退为已确认干净的 {@code username}；</li>
 *   <li>{@code bio} 命中 → 置 {@code null}（简介本来就是可选项）。</li>
 * </ol>
 * 用户随后可以自己进「个人资料」修改，那时走的是 {@code UserServiceImpl#updateMyProfile}
 * 的<b>硬拒收</b>路径——主动输入必须干净，第三方数据只做兜底。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OAuthAccountProvisioner {

    /**
     * 用户名软兜底的重试次数。
     *
     * <p>随机 10 位小写字母数字的碰撞概率极低，正常情况下第 1 次就干净；这里给 8 次只是
     * 为了在「词库把常见字母组合全收了」这种极端配置下仍有机会拿到干净值。
     * <b>8 次全命中也不阻断登录</b>——见类注释的取舍。
     */
    private static final int USERNAME_SANITIZE_ATTEMPTS = 8;

    private final UserService userService;
    private final UserOAuthAccountMapper oauthAccountMapper;
    /** 身份域文本防线；{@code identity-enabled=false} 时 {@code contains} 恒 false，行为退回改造前 */
    private final SensitiveContentGuard sensitiveContentGuard;

    /**
     * 在同一事务内创建无密码本地用户（{@code password_hash = ""}）与第三方绑定记录。
     */
    @Transactional
    public User provisionNewUser(String provider, GitHubUserProfile profile, String username) {
        LocalDateTime now = LocalDateTime.now();

        // 1) 用户名：命中则换 gh_ 随机串（不阻断）
        String safeUsername = sanitizeUsername(username);
        // 2) 昵称：命中则回退为已确认干净的用户名（不阻断）
        String nickname = OAuthUsernameGenerator.normalizeNickname(profile.name(), profile.login(), safeUsername);
        if (sensitiveContentGuard.contains(nickname)) {
            nickname = safeUsername;
        }
        // 3) 简介：命中则置空（不阻断）
        String bio = OAuthUsernameGenerator.normalizeBio(profile.bio());
        if (bio != null && sensitiveContentGuard.contains(bio)) {
            bio = null;
        }

        User user = new User();
        user.setUsername(safeUsername);
        if (StringUtils.hasText(profile.verifiedEmail())) {
            user.setEmail(profile.verifiedEmail());
            user.setEmailVerifiedAt(now);
        }
        user.setPhone(null);
        // 延续 V1/UserMapper 约定：空串表示尚未设置本地登录密码（不可密码登录，可后续通过 /api/account/password/set 设密）
        user.setPasswordHash("");
        user.setNickname(nickname);
        user.setAvatarUrl(OAuthUsernameGenerator.sanitizeAvatarUrl(profile.avatarUrl()));
        user.setBio(bio);
        user.setRole(User.ROLE_USER);
        user.setStatus(User.STATUS_ACTIVE);
        userService.createUser(user);

        UserOAuthAccount binding = UserOAuthAccountConverter.toEntity(user.getId(), provider, profile, now);
        oauthAccountMapper.insert(binding);
        return user;
    }

    /**
     * 用户名软兜底：命中敏感词就换成随机生成的 {@code gh_<10 位>}。
     *
     * <p>只记录「发生了替换」这一事实，<b>绝不记录词条或原始 login</b>——
     * 日志里出现 GitHub login 属于第三方账号信息外泄。
     */
    private String sanitizeUsername(String username) {
        if (!StringUtils.hasText(username) || !sensitiveContentGuard.contains(username)) {
            return username;
        }
        String candidate = null;
        for (int attempt = 0; attempt < USERNAME_SANITIZE_ATTEMPTS; attempt++) {
            candidate = OAuthUsernameGenerator.fallbackUsername();
            if (!sensitiveContentGuard.contains(candidate)) {
                log.info("GitHub 自动建号用户名命中敏感词，已改用随机用户名（attempt={}）", attempt + 1);
                return candidate;
            }
        }
        // 极端配置（词库覆盖了大量字母组合）：仍然建号，绝不阻断第三方登录
        log.warn("GitHub 自动建号用户名连续 {} 次随机兜底仍命中敏感词，仍按最后一次随机值建号以不阻断登录",
                USERNAME_SANITIZE_ATTEMPTS);
        return candidate;
    }
}
