package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.api.ContentPurgeResult;
import com.stellarloft.identity.service.AccountRemoteDataPurger;
import com.stellarloft.identity.service.ContentPurgeAdjustmentApplier;
import com.stellarloft.identity.vo.AccountDeletionConfirmInfoResponse;
import com.stellarloft.identity.vo.AccountDeletionConfirmResponse;
import com.stellarloft.identity.dto.AccountDeletionRequestRequest;
import com.stellarloft.identity.vo.AccountDeletionRequestResponse;
import com.stellarloft.identity.vo.AccountDeletionStatusResponse;
import com.stellarloft.identity.service.AccountDeletionService;
import com.stellarloft.identity.api.TwoFactorVerification;
import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.service.AccountTokenService;
import com.stellarloft.identity.domain.service.AccountTokenPurpose;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.util.MailMask;
import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.config.MailClientProperties;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.outbox.UserProjectionOutbox;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.service.UserTokenService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 注销编排（两阶段）。
 *
 * <ol>
 *   <li><b>冻结</b>（本地短事务）：{@code status=DISABLED} + {@code deletion_frozen_at} + 全量吊销令牌，
 *       账号立即无法登录 / 写操作，旧 access token 因用户级 min_iat 立刻失效；</li>
 *   <li><b>远端清理</b>（事务外，幂等）：mail → notification → governance → content；</li>
 *   <li><b>本地收尾</b>（短事务）：消费 token、回写计数/声望修正、按参与者顺序匿名化 + 逻辑删除。</li>
 * </ol>
 *
 * <p>这样即使远端任一服务失败，账号也只会停在「冻结」态，绝不会以半残活跃态继续对外产生数据；
 * 用户用同一未消费 token 重试即可从第 2 步幂等续跑。
 *
 * <p>编排方不预先锁用户行：关注清理必须先按用户 ID 升序锁定全部关联用户（含本人），
 * 否则「先锁本人、再回头锁更小 ID」会与关注/取消关注形成 AB-BA 死锁。
 */
@Slf4j
@Service
public class AccountDeletionServiceImpl implements AccountDeletionService {

    /** 注销冻结时写入的停用理由：后台据此区分「注销冻结」与管理员停用 */
    static final String DELETION_FREEZE_REASON = "账号注销进行中";

    private final UserService userService;
    private final UserMapper userMapper;
    private final AccountTokenService tokenService;
    private final UserTokenService userTokenService;
    private final AccountMailClient accountMailClient;
    private final MailClientProperties mailProperties;
    private final PasswordEncoder passwordEncoder;
    private final TwoFactorService twoFactorService;
    private final List<UserDeletionParticipant> participants;
    private final AccountRemoteDataPurger remoteDataPurger;
    private final ContentPurgeAdjustmentApplier adjustmentApplier;
    private final TransactionTemplate transactionTemplate;
    /** 冻结态必须同步到 content 投影，否则会出现 identity=DISABLED / content=ACTIVE 的窗口分裂 */
    private final UserProjectionOutbox userProjectionOutbox;

    public AccountDeletionServiceImpl(
            UserService userService,
            UserMapper userMapper,
            AccountTokenService tokenService,
            UserTokenService userTokenService,
            AccountMailClient accountMailClient,
            MailClientProperties mailProperties,
            PasswordEncoder passwordEncoder,
            TwoFactorService twoFactorService,
            List<UserDeletionParticipant> participants,
            AccountRemoteDataPurger remoteDataPurger,
            ContentPurgeAdjustmentApplier adjustmentApplier,
            PlatformTransactionManager transactionManager,
            UserProjectionOutbox userProjectionOutbox) {
        this.userService = userService;
        this.userMapper = userMapper;
        this.tokenService = tokenService;
        this.userTokenService = userTokenService;
        this.accountMailClient = accountMailClient;
        this.mailProperties = mailProperties;
        this.passwordEncoder = passwordEncoder;
        this.twoFactorService = twoFactorService;
        this.participants = sortAndValidate(participants);
        this.remoteDataPurger = remoteDataPurger;
        this.adjustmentApplier = adjustmentApplier;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.userProjectionOutbox = userProjectionOutbox;
    }

    private static List<UserDeletionParticipant> sortAndValidate(List<UserDeletionParticipant> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IllegalStateException("注销参与者不能为空");
        }
        Set<Integer> seen = new HashSet<>();
        for (UserDeletionParticipant p : raw) {
            if (!seen.add(p.order())) {
                throw new IllegalStateException("注销参与者 order 重复: " + p.order());
            }
        }
        return raw.stream()
                .sorted(Comparator.comparingInt(UserDeletionParticipant::order))
                .toList();
    }

    @Override
    public AccountDeletionRequestResponse request(Long userId, AccountDeletionRequestRequest request) {
        User snapshot = userById(userId);
        if (!User.STATUS_ACTIVE.equals(snapshot.getStatus())) {
            userService.requireActiveUser(userId);
            snapshot = userById(userId);
        }
        UserService.requireVerifiedEmail(snapshot);
        String passwordHash = snapshot.getPasswordHash();
        if (!StringUtils.hasText(passwordHash)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号尚未设置密码，请先设置登录密码后再注销");
        }
        if (!passwordEncoder.matches(request.password(), passwordHash)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "密码不正确");
        }
        PendingMail pending = transactionTemplate.execute(status -> {
            User user = lockActiveUser(userId);
            UserService.requireVerifiedEmail(user);
            if (!Objects.equals(user.getPasswordHash(), passwordHash)) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "密码不正确");
            }
            if (user.getTotpEnabledAt() != null) {
                TwoFactorVerification verification = twoFactorService.verifyLogin(userId, request.totpCode());
                if (verification.outcome() == TwoFactorVerification.Outcome.INVALID) {
                    throw new BizException(ErrorCode.VALIDATION_FAILED, "两步验证码不正确");
                }
            }
            var existing = tokenService.findLatestPending(userId, AccountTokenPurpose.DELETE_ACCOUNT);
            if (existing.isPresent()) {
                return PendingMail.reused(user, existing.get().getExpiresAt());
            }
            AccountTokenService.IssuedToken issued =
                    tokenService.issue(userId, AccountTokenPurpose.DELETE_ACCOUNT, null);
            log.info("注销确认令牌签发: userId={}, tokenId={}", userId, issued.tokenId());
            return PendingMail.issued(user, issued);
        });
        if (pending.reused()) {
            return response(pending, "ALREADY_REQUESTED", "PENDING_TOKEN_EXISTS");
        }
        return enqueue(pending);
    }

    @Override
    public AccountDeletionRequestResponse resend(Long userId) {
        userService.requireActiveUser(userId);
        PendingMail pending = transactionTemplate.execute(status -> {
            User user = lockActiveUser(userId);
            UserService.requireVerifiedEmail(user);
            AccountTokenService.IssuedToken issued =
                    tokenService.issue(userId, AccountTokenPurpose.DELETE_ACCOUNT, null);
            log.info("注销确认邮件补发: userId={}, tokenId={}", userId, issued.tokenId());
            return PendingMail.issued(user, issued);
        });
        return enqueue(pending);
    }

    @Override
    public AccountDeletionStatusResponse status(Long userId) {
        return tokenService.findLatestPending(userId, AccountTokenPurpose.DELETE_ACCOUNT)
                .map(row -> new AccountDeletionStatusResponse(true, row.getCreatedAt(), row.getExpiresAt()))
                .orElse(new AccountDeletionStatusResponse(false, null, null));
    }

    @Override
    @Transactional
    public void cancel(Long userId) {
        userService.requireActiveUser(userId);
        tokenService.invalidateUnused(userId, AccountTokenPurpose.DELETE_ACCOUNT);
    }

    @Override
    public AccountDeletionConfirmInfoResponse confirmInfo(String token) {
        AccountToken row = rowByRaw(token);
        if (row == null) {
            return invalidInfo("NOT_FOUND");
        }
        if (row.getUsedAt() != null) {
            return invalidInfo("USED");
        }
        if (!row.getExpiresAt().isAfter(LocalDateTime.now())) {
            return invalidInfo("EXPIRED");
        }
        if (AccountTokenPurpose.parse(row.getPurpose()) != AccountTokenPurpose.DELETE_ACCOUNT) {
            return invalidInfo("INVALID");
        }
        User user = userService.findById(row.getUserId()).orElse(null);
        if (user == null) {
            return invalidInfo("INVALID");
        }
        // 注销冻结中的账号（远端清理未走完）仍持有未消费 token：确认页要继续允许「续跑注销」，
        // 否则用户在远端故障后就再也点不动注销，账号永久停在冻结态。
        if (!User.STATUS_ACTIVE.equals(user.getStatus()) && !isDeletionFrozen(user)) {
            return invalidInfo("INVALID");
        }
        return new AccountDeletionConfirmInfoResponse(
                true, null, maskNickname(user.getNickname()), row.getExpiresAt(), false);
    }

    @Override
    public AccountDeletionConfirmResponse confirm(String token) {
        AccountToken row = rowByRaw(token);
        if (row == null || AccountTokenPurpose.parse(row.getPurpose()) != AccountTokenPurpose.DELETE_ACCOUNT) {
            return new AccountDeletionConfirmResponse(false, "INVALID", null);
        }
        if (row.getUsedAt() != null) {
            return new AccountDeletionConfirmResponse(false, "USED", null);
        }
        if (!row.getExpiresAt().isAfter(LocalDateTime.now())) {
            return new AccountDeletionConfirmResponse(false, "EXPIRED", null);
        }
        User user = userService.findById(row.getUserId()).orElse(null);
        if (user == null) {
            return new AccountDeletionConfirmResponse(false, "INVALID", null);
        }
        // 1) 先在本地短事务里冻结账号并踢下线：之后无论远端清理成功与否，
        //    账号都不会以「半残活跃态」继续登录 / 发内容。
        if (!freezeBeforeRemotePurge(user)) {
            return new AccountDeletionConfirmResponse(false, "INVALID", null);
        }
        // 2) 退出短事务后做网络调用（不持锁），远端接口幂等，失败时同一 token 可重试续跑。
        ContentPurgeResult purgeResult = remoteDataPurger.purge(user.getId());

        // 3) 远端全部成功后才消费 token、回写计数修正并完成本地匿名化 + 逻辑删除。
        Boolean consumed = transactionTemplate.execute(status -> {
            if (!tokenService.consume(row.getId())) {
                return false;
            }
            adjustmentApplier.apply(purgeResult);
            executeDeletion(user.getId());
            return true;
        });
        if (!Boolean.TRUE.equals(consumed)) {
            return new AccountDeletionConfirmResponse(false, "USED", null);
        }

        log.info("账号注销成功: userId={}", user.getId());
        return new AccountDeletionConfirmResponse(true, null, MailMask.maskEmail(user.getEmail()));
    }

    /**
     * 远端清理前的本地短事务：把账号推进到「注销冻结」态并立即吊销全部令牌。
     *
     * <p>冻结态 = {@code status=DISABLED} + {@code deletion_frozen_at} 非空。只看 DISABLED 是不够的：
     * 管理员停用的账号也是 DISABLED，那种账号不得借注销链接自行清空数据。
     *
     * @return true = 可以继续清理远端数据（本次刚冻结，或此前已冻结、同一 token 幂等续跑）
     */
    private boolean freezeBeforeRemotePurge(User user) {
        if (isDeletionFrozen(user)) {
            return true;
        }
        if (!User.STATUS_ACTIVE.equals(user.getStatus())) {
            return false;
        }
        Boolean frozen = transactionTemplate.execute(status -> {
            boolean updated = userMapper.freezeForDeletion(user.getId(), LocalDateTime.now(),
                    DELETION_FREEZE_REASON) > 0;
            if (updated) {
                // 与状态变更同一事务：refresh 条件吊销 + 用户级 min_iat 使已签发的 access token 立即失效
                userTokenService.revokeAllByUserId(user.getId());
                // 冻结态必须立刻同步到 content 投影：远端清理可能中途失败并重试，
                // 不同步会留下 identity=DISABLED 而 content=ACTIVE 的窗口分裂（P1-3）。
                userProjectionOutbox.sync(userMapper.selectById(user.getId()));
            }
            return updated;
        });
        if (Boolean.TRUE.equals(frozen)) {
            return true;
        }
        // 条件更新落空 = 并发 confirm 抢先冻结 / 账号刚被停用或封禁：重读一次再判断
        User latest = userService.findById(user.getId()).orElse(null);
        return latest != null && isDeletionFrozen(latest);
    }

    /** 注销冻结态：DISABLED 且带 V54 冻结标记（管理员停用没有该标记） */
    private static boolean isDeletionFrozen(User user) {
        return User.STATUS_DISABLED.equals(user.getStatus()) && user.getDeletionFrozenAt() != null;
    }

    @Transactional
    public void executeDeletion(Long userId) {
        // 只做存在性检查，不在这里加行锁；用户行锁由 FollowCleanupParticipant 按全局升序建立。
        if (userMapper.selectById(userId) == null) {
            return;
        }
        for (UserDeletionParticipant participant : participants) {
            participant.deleteUserData(userId);
        }
    }

    private AccountToken rowByRaw(String token) {
        if (!StringUtils.hasText(token)) {
            return null;
        }
        return tokenService.findByRaw(token).orElse(null);
    }

    private User lockActiveUser(Long userId) {
        User user = userMapper.selectByIdForUpdate(userId);
        if (user == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        if (!User.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
        return user;
    }

    private AccountDeletionRequestResponse enqueue(PendingMail pending) {
        String link = mailProperties.getBaseUrl() + "/account/delete-confirm?token=" + pending.issued().rawToken();
        String dedupeKey = "account-deletion:" + pending.user().getId() + ":" + pending.issued().tokenId();
        try {
            MailEnqueueResult result = accountMailClient.sendAccountDeletionConfirmRequired(
                    pending.user().getId(), pending.user().getEmail(), pending.issued().tokenId(),
                    link, pending.issued().expiresAt(), dedupeKey);
            String status = result == null || !StringUtils.hasText(result.status()) ? "FAILED" : result.status();
            if ("FAILED".equals(status)) {
                return response(pending, status, "MAIL_RPC_FAILED");
            }
            return response(pending, status, result.reason());
        } catch (RuntimeException e) {
            log.warn("注销确认邮件入队失败: userId={}, tokenId={}, err={}",
                    pending.user().getId(), pending.issued().tokenId(), e.getClass().getSimpleName());
            return response(pending, "FAILED", "MAIL_RPC_FAILED");
        }
    }

    private static AccountDeletionRequestResponse response(PendingMail pending, String status, String reason) {
        return new AccountDeletionRequestResponse(false, MailMask.maskEmail(pending.user().getEmail()),
                pending.expiresAt(), status, reason, !"QUEUED".equals(status));
    }

    private User userById(Long userId) {
        return userService.findById(userId).orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND));
    }

    private record PendingMail(User user, AccountTokenService.IssuedToken issued,
                               LocalDateTime expiresAt, boolean reused) {
        static PendingMail issued(User user, AccountTokenService.IssuedToken issued) {
            return new PendingMail(user, issued, issued.expiresAt(), false);
        }

        static PendingMail reused(User user, LocalDateTime expiresAt) {
            return new PendingMail(user, null, expiresAt, true);
        }
    }

    private static AccountDeletionConfirmInfoResponse invalidInfo(String reason) {
        return new AccountDeletionConfirmInfoResponse(false, reason, null, null, false);
    }

    private static String maskNickname(String nickname) {
        if (!StringUtils.hasText(nickname)) {
            return "*";
        }
        int[] points = nickname.codePoints().toArray();
        return points.length == 1 ? "*" : String.valueOf(Character.toChars(points[0])) + "*";
    }
}
