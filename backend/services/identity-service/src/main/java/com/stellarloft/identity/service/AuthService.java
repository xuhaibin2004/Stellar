package com.stellarloft.identity.service;

import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.dto.LoginRequest;
import com.stellarloft.identity.vo.LoginResponse;
import com.stellarloft.identity.vo.LoginUserResponse;
import com.stellarloft.identity.dto.RefreshRequest;
import com.stellarloft.identity.dto.RegisterRequest;
import com.stellarloft.identity.vo.RegisterResponse;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.dto.LogoutRequest;
import com.stellarloft.identity.dto.TwoFactorEnrollEnableRequest;
import com.stellarloft.identity.vo.TwoFactorEnrollEnableResponse;
import com.stellarloft.identity.dto.TwoFactorVerifyRequest;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.identity.vo.TwoFactorEnableResponse;
import com.stellarloft.identity.vo.TwoFactorSetupResponse;
import com.stellarloft.identity.api.TwoFactorVerification;
import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.JwtTokenProvider;
import com.stellarloft.security.revocation.TokenRevocationStore;
import com.stellarloft.identity.entity.User;
import lombok.extern.slf4j.Slf4j;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 认证服务：注册 / 登录 / 刷新 / 登出 / 两步验证编排。
 *
 * <p>吊销语义：登出把当前 access token 的 jti 拉黑（TTL = 剩余有效期）；
 * 改密 / 重置 / 强制下线 / 注销走 {@code revokeAllByUserId}，同时写用户级 min_iat。
 * 挑战令牌只能消费一次，重复提交按「登录验证已失效」处理。
 */
@Slf4j
@Service
public class AuthService {

    private final UserService userService;
    private final UserTokenService userTokenService;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final JwtProperties jwtProperties;
    private final TokenService tokenService;
    private final LoginRateLimiter loginRateLimiter;
    private final TwoFactorService twoFactorService;
    private final TokenRevocationStore revocationStore;
    private final LoginAuditRecorder loginAuditRecorder;
    private final RegistrationService registrationService;
    private final TransactionTemplate transactionTemplate;
    /** 身份域文本防线：注册用户名 / 昵称 / 简介 / 技术栈（阶段四接入动态词库） */
    private final SensitiveContentGuard sensitiveContentGuard;

    /**
     * 账号不存在时用来「陪跑」一次 BCrypt 的哑哈希：让「账号不存在」与「密码错误」耗时同量级，
     * 避免用响应时间区分账号是否存在。启动时算一次（约 80ms），之后每次登录复用。
     */
    private final String dummyPasswordHash;

    /*
     * 登录限流三维度：单点爆破 / 分布式打同一账号 / 单 IP 撞库海量账号。
     * 三个桶相互独立，任一超限即 429（对外不暴露是哪个维度触发）。
     */
    /** IP × 账号：5 次 / 1 分钟（最贴近「人肉试错」的粒度） */
    private static final int IP_ACCOUNT_LIMIT = 5;
    private static final Duration IP_ACCOUNT_WINDOW = Duration.ofMinutes(1);
    /** 纯账号：15 次 / 10 分钟（挡分布式代理池） */
    private static final int ACCOUNT_LIMIT = 15;
    private static final Duration ACCOUNT_WINDOW = Duration.ofMinutes(10);
    /** 纯 IP：30 次 / 1 分钟（挡单 IP 撞库） */
    private static final int IP_LIMIT = 30;
    private static final Duration IP_WINDOW = Duration.ofMinutes(1);

    public AuthService(UserService userService, UserTokenService userTokenService,
                       PasswordEncoder passwordEncoder, JwtTokenProvider jwtTokenProvider,
                       JwtProperties jwtProperties, TokenService tokenService,
                       LoginRateLimiter loginRateLimiter, TwoFactorService twoFactorService,
                       TokenRevocationStore revocationStore, LoginAuditRecorder loginAuditRecorder,
                       RegistrationService registrationService,
                       TransactionTemplate transactionTemplate,
                       SensitiveContentGuard sensitiveContentGuard) {
        this.userService = userService;
        this.userTokenService = userTokenService;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.jwtProperties = jwtProperties;
        this.tokenService = tokenService;
        this.loginRateLimiter = loginRateLimiter;
        this.twoFactorService = twoFactorService;
        this.revocationStore = revocationStore;
        this.loginAuditRecorder = loginAuditRecorder;
        this.registrationService = registrationService;
        this.transactionTemplate = transactionTemplate;
        this.sensitiveContentGuard = sensitiveContentGuard;
        this.dummyPasswordHash = passwordEncoder.encode(java.util.UUID.randomUUID().toString());
    }

    /**
     * 注册：成功返回 201（不自动登录，由前端跳转登录页）。
     *
     * <p>本轮口径：手机号注册关闭、邮箱必须通过 6 位验证码（{@link RegistrationService}），
     * 校验通过后建号即写入 {@code email_verified_at}，新账号无需再走「登录后验证邮箱」。
     *
     * <p>唯一性预检查 + 唯一键冲突兜底，保证并发下也返回准确的业务码；
     * BCrypt 仍放在事务外，避免持连接等待哈希。
     */
    public RegisterResponse register(RegisterRequest request) {
        String username = request.username().trim().toLowerCase();
        String email = StringUtils.hasText(request.email()) ? request.email().trim().toLowerCase() : null;
        String phone = StringUtils.hasText(request.phone()) ? request.phone().trim() : null;

        // 策略与验证码都在事务外：验证码错误不该占用数据库连接
        boolean emailProven = registrationService.assertRegistrationAllowed(email, phone, request.emailCode());
        // 敏感词必须在 verifyEmailCode **之前**：后者会消耗一次验证码尝试次数（max-verify-attempts=5），
        // 若排在它后面，用户会因为「用户名含敏感词」被白白烧掉一次机会，改名重试几次就把码烧光了。
        sensitiveContentGuard.assertClean(username);
        registrationService.verifyEmailCode(email, request.emailCode());

        // BCrypt 是 CPU 密集操作，放在事务外，避免持有数据库连接等待哈希
        String passwordHash = passwordEncoder.encode(request.password());

        RegisterResponse response = transactionTemplate.execute(status -> {
            vertifyKeyWordExist(username, email, phone);

            User user = new User();
            user.setUsername(username);
            user.setEmail(email);
            user.setPhone(phone);
            user.setPasswordHash(passwordHash);
            user.setNickname(username);
            user.setRole(User.ROLE_USER);
            user.setStatus(User.STATUS_ACTIVE);
            if (email != null && emailProven) {
                // 验证码已证明邮箱归属：直接标记已验证，2FA / 注销等依赖已验证邮箱的能力对新账号立即可用
                user.setEmailVerifiedAt(java.time.LocalDateTime.now());
            }
            try {
                userService.createUser(user);
            } catch (DuplicateKeyException e) {
                // 并发兜底：普通 SELECT 在 RR 下仍读旧快照，必须用当前读复查冲突项。
                if (userService.existsUsernameForUpdate(username)) {
                    throw new BizException(ErrorCode.USERNAME_EXISTS);
                }
                if (email != null && userService.existsEmailForUpdate(email)) {
                    throw new BizException(ErrorCode.EMAIL_EXISTS);
                }
                if (phone != null && userService.existsPhoneForUpdate(phone)) {
                    throw new BizException(ErrorCode.PHONE_EXISTS);
                }
                throw new BizException(ErrorCode.DUPLICATE_RESOURCE, "注册信息冲突，请重试");
            }
            log.info("新用户注册: userId={}, username={}", user.getId(), user.getUsername());
            return new RegisterResponse(user.getId(), user.getUsername());
        });
        // 建号成功后才删码：用户名冲突等失败场景允许用户用同一个正确码换参数重试
        registrationService.consumeEmailCode(email);
        return response;
    }

    /**
     * 登录：account 自动识别；账号不存在与密码错误返回同一提示（防账号枚举），
     * 且账号不存在时也跑一次 BCrypt（防计时侧信道）。
     *
     * <p>限流三维度（任一超限即 429/30002）：IP×账号 5 次/分钟、纯账号 15 次/10 分钟、纯 IP 30 次/分钟。
     * 成功登录只清零 IP×账号与账号维度；纯 IP 桶按窗口自然过期。
     */
    public LoginResponse login(LoginRequest request, String ip, String userAgent) {
        return loginInternal(request, ip, userAgent, null, false);
    }

    /** 控制器用：把 X-Device-Id 落到新 refresh token 行 */
    public LoginResponse login(LoginRequest request, String ip, String userAgent, String deviceId) {
        return loginInternal(request, ip, userAgent, deviceId, true);
    }

    private LoginResponse loginInternal(LoginRequest request, String ip, String userAgent,
                                        String deviceId, boolean deviceAware) {
        String account = request.account().trim();
        String accountKey = account.toLowerCase();
        String ipAccountKey = "login:" + ip + "|" + accountKey;
        String accountWideKey = "login-account:" + accountKey;
        String ipWideKey = "login-ip:" + ip;

        try {
            // 三维度原子「预检 + 占位」：并发穿透会在 BCrypt 之前被拦截为 429，不再放大 CPU（RACE-01）
            loginRateLimiter.tryAcquireAll(List.of(
                    new LoginRateLimiter.Dimension(ipAccountKey, IP_ACCOUNT_LIMIT, IP_ACCOUNT_WINDOW),
                    new LoginRateLimiter.Dimension(accountWideKey, ACCOUNT_LIMIT, ACCOUNT_WINDOW),
                    new LoginRateLimiter.Dimension(ipWideKey, IP_LIMIT, IP_WINDOW)
            ));
        } catch (BizException e) {
            // 审计只记「被限流」，不记是哪个维度触发（日志/审计都不该给攻击者反馈）
            loginAuditRecorder.record(null, account, LoginAuditRecorder.RATE_LIMITED,
                    "TOO_MANY_REQUESTS", ip, userAgent);
            throw e;
        }

        User user = findByAccount(account);
        if (user == null) {
            // 陪跑一次 BCrypt：让「账号不存在」与「密码错误」的响应耗时同量级
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            auditLoginFailure(null, account, ip, userAgent);
            throw new BizException(ErrorCode.BAD_CREDENTIALS);
        }
        if (!StringUtils.hasText(user.getPasswordHash())) {
            // OAuth 自动注册且尚未设置密码的账号：同样陪跑一次哑哈希 BCrypt，避免计时差异与空哈希告警，不暴露账号形态
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            auditLoginFailure(user.getId(), account, ip, userAgent);
            throw new BizException(ErrorCode.BAD_CREDENTIALS);
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            auditLoginFailure(user.getId(), account, ip, userAgent);
            throw new BizException(ErrorCode.BAD_CREDENTIALS);
        }
        // 治理域：封禁校验下沉到 UserService（含到期惰性恢复），登录与刷新共用同一口径。
        // 刻意放在密码校验之后：未认证的攻击者不该能从响应差异里探到封禁状态。
        try {
            userService.requireLoginAllowed(user.getId());
        } catch (BizException e) {
            loginAuditRecorder.record(user.getId(), account, LoginAuditRecorder.BLOCKED,
                    e.getErrorCode().name(), ip, userAgent);
            throw e;
        }
        resetLoginFailures(ipAccountKey, accountWideKey);
        return issuePostCredentialLogin(user, account, null, ip, userAgent, deviceId, deviceAware);
    }

    /**
     * 第三方 OAuth 登录完成段（单一真相源）：复用封禁校验、TOTP 2FA 挑战、强制 2FA 注册、
     * 双 Token 签发（含 X-Device-Id）与登录审计，确保与密码登录安全策略零漂移。
     */
    public LoginResponse completeOAuthLogin(User user, String auditAccount, String providerTag,
                                            String ip, String userAgent, String deviceId) {
        try {
            userService.requireLoginAllowed(user.getId());
        } catch (BizException e) {
            loginAuditRecorder.record(user.getId(), auditAccount, LoginAuditRecorder.BLOCKED,
                    e.getErrorCode().name(), ip, userAgent);
            throw e;
        }
        return issuePostCredentialLogin(user, auditAccount, providerTag, ip, userAgent, deviceId, true);
    }

    private LoginResponse issuePostCredentialLogin(User user, String auditAccount, String providerTag,
                                                   String ip, String userAgent, String deviceId,
                                                   boolean deviceAware) {
        if (twoFactorService.isEnabled(user.getId())) {
            String challenge = jwtTokenProvider.createTwoFactorChallenge(user.getId(), user.getRole());
            log.info("主凭证校验通过，等待两步验证: userId={}, provider={}", user.getId(), providerTag);
            String reason = providerTag == null ? "TWO_FACTOR_REQUIRED" : providerTag + "_2FA";
            loginAuditRecorder.record(user.getId(), auditAccount, LoginAuditRecorder.CHALLENGE,
                    reason, ip, userAgent);
            return LoginResponse.challenge(challenge,
                    jwtProperties.getTwoFactorChallengeMinutes() * 60);
        }
        if (user.getTotpRequired() != null && user.getTotpRequired() == 1) {
            // 管理员强制两步验证：主凭证已通过但必须先完成注册，不签发任何 token
            String challenge = jwtTokenProvider.createTwoFactorChallenge(user.getId(), user.getRole());
            log.info("主凭证校验通过，等待强制两步验证注册: userId={}, provider={}", user.getId(), providerTag);
            String reason = providerTag == null ? "TWO_FACTOR_ENROLL_REQUIRED" : providerTag + "_2FA_ENROLL";
            loginAuditRecorder.record(user.getId(), auditAccount, LoginAuditRecorder.CHALLENGE,
                    reason, ip, userAgent);
            return LoginResponse.enrollChallenge(challenge,
                    jwtProperties.getTwoFactorChallengeMinutes() * 60);
        }
        LoginResponse response = deviceAware
                ? buildLoginResponse(user, ip, userAgent, deviceId, false, null)
                : buildLoginResponse(user, ip, userAgent, false, null);
        loginAuditRecorder.record(user.getId(), auditAccount, LoginAuditRecorder.SUCCESS, providerTag, ip, userAgent);
        return response;
    }

    /** 失败：限流名额已在入口原子占位，这里仅审计一条 FAILED（审计失败不影响登录结果） */
    private void auditLoginFailure(Long userId, String account, String ip, String userAgent) {
        loginAuditRecorder.record(userId, account, LoginAuditRecorder.FAILED, "BAD_CREDENTIALS", ip, userAgent);
    }

    private void resetLoginFailures(String ipAccountKey, String accountWideKey) {
        // IP 维度桶不清零：否则攻击者每失败若干次就用自有账号成功登录一次，
        // 可无限重置同一 IP 的撞库计数。IP 桶按窗口自然过期。
        loginRateLimiter.resetAll(List.of(ipAccountKey, accountWideKey));
    }

    /**
     * 申诉系统内部口径：无登录态封禁凭证核验（{@code POST /internal/users/verify-banned-credentials}）。
     * 与 {@link #login(LoginRequest, String, String)} 完全同口径的安全要求，但<b>不签发任何 JWT</b>：
     *
     * <ul>
     *   <li>复用 {@link #loginRateLimiter} 的三维度限流（IP×账号 / 纯账号 / 纯 IP），超限抛 429/30002；</li>
     *   <li>账号不存在 / 无密码哈希 / 密码不匹配，统一跑一次 {@link #dummyPasswordHash} 防计时侧信道，
     *       统一抛 {@link ErrorCode#BAD_CREDENTIALS}（防账号枚举）；</li>
     *   <li>密码验证通过后才做「是否处于封禁状态」判断——绝不能在密码验证前把封禁态暴露给未鉴权的调用方；
     *       账号未封禁或已到期自动解封，抛 {@link ErrorCode#STATE_NOT_ALLOWED}；</li>
     *   <li>验证通过且确为 BANNED 时返回 {@link BannedAccountSnapshot}。</li>
     * </ul>
     */
    public BannedAccountSnapshot verifyBannedCredentials(BannedAccountVerifyRequest request) {
        // 契约 DTO 位于零框架依赖的 common-api（无 jakarta 校验注解），内部调用方传空字段时
        // 必须显式拦成 400/10001，不能让 account.trim() 等调用一路抛到 NPE 变成 500
        if (request == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请求体不能为空");
        }
        if (!StringUtils.hasText(request.account())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "账号不能为空");
        }
        if (!StringUtils.hasText(request.password())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "密码不能为空");
        }
        if (!StringUtils.hasText(request.clientIp())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "clientIp 不能为空");
        }
        String account = request.account().trim();
        String accountKey = account.toLowerCase();
        String ip = request.clientIp();
        // 独立的 key 命名空间（ban-verify:），避免与真实登录共用限流桶互相误伤：
        // 一边是「忘记密码的真实用户」，一边是「被封禁想申诉的用户」，两者都不该互相占对方的尝试次数。
        String ipAccountKey = "ban-verify:" + ip + "|" + accountKey;
        String accountWideKey = "ban-verify-account:" + accountKey;
        String ipWideKey = "ban-verify-ip:" + ip;

        loginRateLimiter.tryAcquireAll(List.of(
                new LoginRateLimiter.Dimension(ipAccountKey, IP_ACCOUNT_LIMIT, IP_ACCOUNT_WINDOW),
                new LoginRateLimiter.Dimension(accountWideKey, ACCOUNT_LIMIT, ACCOUNT_WINDOW),
                new LoginRateLimiter.Dimension(ipWideKey, IP_LIMIT, IP_WINDOW)
        ));

        User user = findByAccount(account);
        if (user == null) {
            // 陪跑一次哑哈希 BCrypt：让「账号不存在」与「密码错误」的响应耗时同量级
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            throw new BizException(ErrorCode.BAD_CREDENTIALS);
        }
        if (!StringUtils.hasText(user.getPasswordHash())) {
            // OAuth 自动注册且尚未设置密码的账号：同样陪跑一次哑哈希，不暴露账号形态
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            throw new BizException(ErrorCode.BAD_CREDENTIALS);
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BizException(ErrorCode.BAD_CREDENTIALS);
        }
        // 密码已验证通过：此时才允许读取封禁状态，绝不能提前到密码校验之前
        UserPunishmentSnapshot snapshot = userService.punishmentStatus(user.getId());
        if (!User.STATUS_BANNED.equals(snapshot.status())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号未处于封禁状态，无需提交封禁申诉");
        }
        return new BannedAccountSnapshot(user.getId(), snapshot.bannedUntil(), snapshot.punishReason());
    }

    /**
     * 149 两步验证登录：用 5 分钟挑战令牌 + 6 位 TOTP / 恢复码换取双 token。
     * 挑战无效 / 过期 / 伪造统一 10003；验证码错误 10007；事务内完成「消费 + 签发 refresh token」。
     */
    @Transactional
    public LoginResponse verifyTwoFactor(TwoFactorVerifyRequest request, String ip,
                                         String userAgent, String deviceId) {
        JwtTokenProvider.TwoFactorChallenge challenge = parseChallenge(request.challengeToken());
        User user = userService.findById(challenge.userId())
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED, "登录验证已失效，请重新登录"));
        userService.requireLoginAllowed(user.getId());
        String rateLimitKey = "2fa-login:" + user.getId();
        loginRateLimiter.tryAcquire(rateLimitKey);
        TwoFactorVerification verification = twoFactorService.verifyLogin(user.getId(), request.code());
        if (verification.outcome() == TwoFactorVerification.Outcome.INVALID) {
            loginAuditRecorder.record(user.getId(), user.getUsername(), LoginAuditRecorder.FAILED,
                    "TWO_FACTOR_INVALID", ip, userAgent);
            throw new BizException(ErrorCode.TWO_FACTOR_INVALID);
        }
        // 挑战令牌只能用一次：验证通过后立刻标记，重放同一挑战令牌 → 10003
        consumeChallenge(challenge.jti());
        loginRateLimiter.reset(rateLimitKey);
        boolean recovery = verification.outcome() == TwoFactorVerification.Outcome.RECOVERY_CODE;
        log.info("两步验证通过: userId={}, recoveryCode={}", user.getId(), recovery);
        LoginResponse response = buildLoginResponse(user, ip, userAgent, deviceId, recovery,
                verification.remainingRecoveryCodes());
        loginAuditRecorder.record(user.getId(), user.getUsername(), LoginAuditRecorder.SUCCESS,
                recovery ? "TWO_FACTOR_RECOVERY_CODE" : "TWO_FACTOR_TOTP", ip, userAgent);
        return response;
    }

    /**
     * 198 强制两步验证注册种子（公开）：挑战令牌（scope=2fa）是唯一凭证。
     * 守卫：被强制且未启用才可注册（否则 409/20005）；挑战无效 / 过期 → 401/10003；
     * setup 覆盖旧种子语义直接可用。
     *
     * <p>限流键 {@code 2fa-enroll-setup:} 与 enable 侧（{@code 2fa-enroll-enable:}）<b>完全分离</b>：
     * 此前两者共用一个键且 setup 成功后会 reset，导致「连续试错码失败 → 重调 setup → 失败计数清零」，
     * 等于给了攻击者一个免费的重置入口。
     */
    public TwoFactorSetupResponse enrollTwoFactorSetup(String challengeToken) {
        User user = requireEnrollUser(challengeToken);
        loginRateLimiter.tryAcquire("2fa-enroll-setup:" + user.getId());
        requireEnrollable(user);
        TwoFactorSetupResponse response = twoFactorService.setup(user.getId());
        // 刻意不 reset：setup 本身不产生「验证码失败」，reset 只会掩盖 enable 侧的失败计数
        log.info("强制两步验证注册种子已生成: userId={}", user.getId());
        return response;
    }

    /**
     * 199 注册确认 + 登录一步完成：码错 401/10007；成功生成 10 个恢复码（明文只出现一次）
     * 并签发双 token（镜像 verifyTwoFactor 的签发段，同一事务）。
     */
    @Transactional
    public TwoFactorEnrollEnableResponse enrollTwoFactorEnable(TwoFactorEnrollEnableRequest request,
                                                               String ip, String userAgent, String deviceId) {
        JwtTokenProvider.TwoFactorChallenge challenge = parseChallenge(request.challengeToken());
        User user = requireEnrollUser(challenge);
        String rateLimitKey = "2fa-enroll-enable:" + user.getId();
        loginRateLimiter.tryAcquire(rateLimitKey);
        requireEnrollable(user);
        TwoFactorEnableResponse enabled;
        try {
            enabled = twoFactorService.enable(user.getId(), request.code());
        } catch (BizException e) {
            throw e;
        }
        // 与 setup 不同：enable 是挑战令牌的最后一站，成功后立即作废（setup 可先于 enable 调用，不标记）
        consumeChallenge(challenge.jti());
        loginRateLimiter.reset(rateLimitKey);
        log.info("强制两步验证注册完成: userId={}", user.getId());
        LoginResponse login = buildLoginResponse(user, ip, userAgent, deviceId, false, null);
        loginAuditRecorder.record(user.getId(), user.getUsername(), LoginAuditRecorder.SUCCESS,
                "TWO_FACTOR_ENROLL_COMPLETED", ip, userAgent);
        return new TwoFactorEnrollEnableResponse(
                login.accessToken(), login.refreshToken(), login.tokenType(), login.expiresIn(),
                login.user(), false, false, null, 0, false,
                enabled.recoveryCodesRemaining(), enabled.recoveryCodes());
    }

    /** enroll 共用：挑战解析（统一 10003）→ 读用户 → 登录许可 */
    private User requireEnrollUser(String challengeToken) {
        return requireEnrollUser(parseChallenge(challengeToken));
    }

    private User requireEnrollUser(JwtTokenProvider.TwoFactorChallenge challenge) {
        User user = userService.findById(challenge.userId())
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED, "登录验证已失效，请重新登录"));
        userService.requireLoginAllowed(user.getId());
        return user;
    }

    /** 挑战令牌解析：无效 / 过期 / 伪造统一 10003 */
    private JwtTokenProvider.TwoFactorChallenge parseChallenge(String challengeToken) {
        try {
            return jwtTokenProvider.parseTwoFactorChallenge(challengeToken);
        } catch (JwtException | IllegalArgumentException e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录验证已失效，请重新登录");
        }
    }

    /** 挑战令牌单次消费：Redis / 内存存储记录 jti，重复使用按失效处理 */
    private void consumeChallenge(String jti) {
        Duration ttl = Duration.ofMinutes(jwtProperties.getTwoFactorChallengeMinutes());
        if (!revocationStore.markChallengeUsed(jti, ttl)) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录验证已失效，请重新登录");
        }
    }

    /** enroll 守卫：必须「被强制且未启用」；已启用或未被强制 → 409/20005（只看状态，不泄露其他信号） */
    private void requireEnrollable(User user) {
        boolean enabled = user.getTotpEnabledAt() != null && user.getTotpSecret() != null;
        if (enabled || user.getTotpRequired() == null || user.getTotpRequired() != 1) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前无需注册两步验证");
        }
    }

    /**
     * 刷新：旧 refreshToken 立即失效（轮换），返回与登录相同结构的新令牌。
     * 先校验令牌与用户状态，再轮换；任一检查失败都不会落新令牌。
     */
    @Transactional
    public LoginResponse refresh(RefreshRequest request, String ip, String userAgent) {
        return refresh(request, ip, userAgent, null);
    }

    /** 控制器用：轮换后的新 token 行保留当前 deviceId；refresh 不要求第二步 */
    @Transactional
    public LoginResponse refresh(RefreshRequest request, String ip, String userAgent, String deviceId) {
        TokenService.RefreshTokenValidation session = tokenService.validate(request.refreshToken(), ip, userAgent);
        User user = userService.findById(session.userId())
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED));
        userService.requireLoginAllowed(user.getId());
        requireTwoFactorEnrollmentComplete(user);
        String effectiveDeviceId = StringUtils.hasText(deviceId) ? deviceId : session.deviceId();
        TokenService.RotatedRefreshToken rotated =
                tokenService.rotate(session, userAgent, ip, effectiveDeviceId);
        String accessToken = jwtTokenProvider.createAccessToken(
                user.getId(), user.getRole(), rotated.sessionId());
        return assembleLoginResponse(user, accessToken, rotated.rawToken(), false, null);
    }

    /**
     * 登出：吊销属于当前用户的 refreshToken，并把当前 access token 拉黑（剩余有效期）。
     * 未带 access token 时只吊销 refreshToken；令牌无效一律 401（由 tokenService 判定）。
     */
    public void logout(LogoutRequest request, Long currentUserId, String accessToken) {
        String sessionId = tokenService.revoke(request.refreshToken(), currentUserId);
        if (StringUtils.hasText(sessionId)) {
            revocationStore.revokeSession(sessionId,
                    Duration.ofMinutes(jwtProperties.getAccessTokenExpireMinutes()));
        }
        blacklistCurrentAccessToken(accessToken);
    }

    /** 登出的 access token 立刻失效：jti 进黑名单，TTL 取剩余有效期（过期 token 无需处理） */
    private void blacklistCurrentAccessToken(String accessToken) {
        if (!StringUtils.hasText(accessToken)) {
            return;
        }
        try {
            Claims claims = jwtTokenProvider.parseAccessToken(accessToken);
            if (claims.getId() == null || claims.getExpiration() == null) {
                return;
            }
            Duration remaining = Duration.between(Instant.now(), claims.getExpiration().toInstant());
            if (remaining.isNegative() || remaining.isZero()) {
                return;
            }
            revocationStore.blacklist(claims.getId(), remaining);
            log.info("登出已吊销 access token: userId={}", currentUserIdOf(claims));
        } catch (JwtException | IllegalArgumentException e) {
            // 已过期 / 已失效的 token 不必再拉黑，登出本身仍然成功
            log.debug("登出时无法解析 access token，跳过黑名单: {}", e.getMessage());
        }
    }

    private static Long currentUserIdOf(Claims claims) {
        try {
            return Long.valueOf(claims.getSubject());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** account 自动识别：含 @ → 邮箱；11 位纯数字 → 手机号；否则按用户名（小写） */
    private User findByAccount(String account) {
        if (account.contains("@")) {
            return userService.findByEmail(account.toLowerCase()).orElse(null);
        }
        if (account.matches("\\d{11}")) {
            return userService.findByPhone(account).orElse(null);
        }
        return userService.findByUsername(account.toLowerCase()).orElse(null);
    }

    private LoginResponse buildLoginResponse(User user, String ip, String userAgent,
                                             boolean usedRecoveryCode,
                                             Integer recoveryCodesRemaining) {
        return buildLoginResponse(user, ip, userAgent, null, usedRecoveryCode, recoveryCodesRemaining);
    }

    private LoginResponse buildLoginResponse(User user, String ip, String userAgent, String deviceId,
                                             boolean usedRecoveryCode,
                                             Integer recoveryCodesRemaining) {
        String sessionId = UUID.randomUUID().toString();
        String accessToken = jwtTokenProvider.createAccessToken(user.getId(), user.getRole(), sessionId);
        TokenService.IssuedRefreshToken issued =
                tokenService.issue(user.getId(), userAgent, ip, deviceId, sessionId);
        return assembleLoginResponse(user, accessToken, issued.rawToken(),
                usedRecoveryCode, recoveryCodesRemaining);
    }

    /** 管理员强制 2FA 但用户尚未完成注册时，refresh 不得签发新令牌 */
    private void requireTwoFactorEnrollmentComplete(User user) {
        if (user.getTotpRequired() != null && user.getTotpRequired() == 1
                && !twoFactorService.isEnabled(user.getId())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "管理员已要求开启两步验证，请重新登录完成设置");
        }
    }

    private LoginResponse assembleLoginResponse(User user, String accessToken, String refreshToken,
                                                boolean usedRecoveryCode,
                                                Integer recoveryCodesRemaining) {
        List<String> techTags = userService.listTechTags(user.getId());
        LoginUserResponse userResponse = com.stellarloft.identity.converter.UserConverter.toLogin(user, techTags);
        return new LoginResponse(accessToken, refreshToken, "Bearer",
                jwtProperties.getAccessTokenExpireMinutes() * 60, userResponse,
                false, null, 0, usedRecoveryCode, recoveryCodesRemaining, false);
    }


    private void vertifyKeyWordExist(String username, String email, String phone) {
        if (userService.existsUsername(username)) {
            throw new BizException(ErrorCode.USERNAME_EXISTS);
        }
        if (email != null && userService.existsEmail(email)) {
            throw new BizException(ErrorCode.EMAIL_EXISTS);
        }
        if (phone != null && userService.existsPhone(phone)) {
            throw new BizException(ErrorCode.PHONE_EXISTS);
        }
    }
}
