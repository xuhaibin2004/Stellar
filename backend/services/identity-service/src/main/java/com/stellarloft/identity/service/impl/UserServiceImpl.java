package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.api.MailUserProfile;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.api.UserSearchItem;
import com.stellarloft.identity.api.UserSearchPage;
import com.stellarloft.identity.event.UserProjectionChangedEvent;
import com.stellarloft.identity.outbox.ProjectionVersionGenerator;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.common.metrics.BlockMetrics;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.BlockDirection;
import com.stellarloft.identity.listener.BadgeEvaluationEvent;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.ReputationLogItem;
import com.stellarloft.identity.dto.UpdateMeRequest;
import com.stellarloft.identity.converter.UserConverter;
import com.stellarloft.identity.converter.UserTechTagConverter;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserCard;
import com.stellarloft.identity.vo.UserDetailResponse;
import com.stellarloft.identity.vo.UserProfileResponse;
import com.stellarloft.identity.api.UserRef;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserTechTag;
import com.stellarloft.identity.entity.ReputationLog;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserTechTagMapper;
import com.stellarloft.identity.map.ReputationLogMapper;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.service.UserPunishmentExpiryService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import com.stellarloft.common.util.SqlLikeSupport;

/**
 * 用户模块服务实现。
 */
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    /** 每人技术栈标签上限 */
    public static final int MAX_TECH_TAGS = 8;

    /** 内部搜索单页上限（防止调用方传超大 limit 拖垮库） */
    static final int MAX_SEARCH_PAGE_SIZE = 100;
    /** 内部搜索拉黑过滤 ID 上限（与 BlockService 的关系列表上限同量级） */
    static final int MAX_SEARCH_EXCLUDES = 1000;
    /** 投影回填单批上限 */
    static final int MAX_PROJECTION_PAGE_SIZE = 500;

    /** 限期封禁天数上限（null 表示永久） */
    public static final int MAX_BAN_DAYS = 3650;

    /** 禁言天数上限 */
    public static final int MAX_MUTE_DAYS = 365;

    /** 处罚原因长度上限（与 t_user.punish_reason VARCHAR(255) 对齐） */
    public static final int MAX_REASON_LENGTH = 255;

    /** 可授予的角色集合（与 V1 注释口径一致：角色提升此前只能运维手工 SQL，V48 起走后台） */
    private static final List<String> ASSIGNABLE_ROLES =
            List.of(User.ROLE_USER, User.ROLE_MODERATOR, User.ROLE_ADMIN);

    /** @ 链接跳转用的用户名格式（与注册规则一致；非法格式与「查无此人」不可区分） */
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{3,20}$");

    /** 禁言提示里的到期时间格式（只到分钟，不暴露秒级精度） */
    private static final DateTimeFormatter PUNISH_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final UserMapper userMapper;
    private final UserTechTagMapper userTechTagMapper;
    /** 关注关系与 user 同模块，可直接用 Mapper（跨模块才必须走 Service） */
    private final UserFollowMapper userFollowMapper;
    /** 声望账本与徽章都在 user 模块内，可直接注入（跨模块才必须走 Service 门面） */
    private final ReputationLogMapper reputationLogMapper;
    private final BadgeService badgeService;
    private final ApplicationEventPublisher eventPublisher;
    /** 屏蔽关系与 user 同模块；BlockServiceImpl 不反向依赖 UserService，注入不成环 */
    private final BlockService blockService;
    /** 封禁必须同时吊销 refresh token 并写用户级 min_iat，使已签发 access token 立即失效 */
    private final UserTokenService userTokenService;
    /** 用户画像读缓存的主动失效入口；写事务提交后执行，避免旧数据回填 */
    private final UserSnapshotCache userSnapshotCache;
    private final UserPunishmentExpiryService punishmentExpiryService;
    /** 身份域文本防线：昵称 / 简介 / 技术栈标签（阶段四接入动态词库） */
    private final SensitiveContentGuard sensitiveContentGuard;

    @Override
    public boolean existsUsername(String username) {
        return userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getUsername, username)) > 0;
    }

    @Override
    public boolean existsEmail(String email) {
        return userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getEmail, email)) > 0;
    }

    @Override
    public boolean existsPhone(String phone) {
        return userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getPhone, phone)) > 0;
    }

    @Override
    public boolean existsUsernameForUpdate(String username) {
        return userMapper.selectIdByUsernameForUpdate(username) != null;
    }

    @Override
    public boolean existsEmailForUpdate(String email) {
        return userMapper.selectIdByEmailForUpdate(email) != null;
    }

    @Override
    public boolean existsPhoneForUpdate(String phone) {
        return userMapper.selectIdByPhoneForUpdate(phone) != null;
    }

    @Override
    public User createUser(User user) {
        userMapper.insert(user);
        userSnapshotCache.evictUsernameIndexAfterCommit();
        // 投影同步：新用户必须出现在 content 的可见性判断里，否则其内容会被当成「作者不存在」
        publishProjection(user);
        return user;
    }

    @Override
    public Optional<User> findById(Long id) {
        return Optional.ofNullable(userMapper.selectById(id));
    }

    @Override
    public Optional<User> findByUsername(String username) {
        return Optional.ofNullable(userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, username)));
    }

    @Override
    public Optional<User> findByEmail(String email) {
        return Optional.ofNullable(userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getEmail, email)));
    }

    @Override
    public Optional<User> findByPhone(String phone) {
        return Optional.ofNullable(userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getPhone, phone)));
    }

    @Override
    public UserDetailResponse getMyDetail(Long userId) {
        User user = requireUser(userId);
        return UserConverter.toDetail(user, listTechTags(userId));
    }

    @Override
    public UserProfileResponse getPublicProfile(Long userId) {
        return getPublicProfile(userId, null);
    }

    @Override
    public UserProfileResponse getPublicProfile(Long userId, Long viewerId) {
        User user = requireUser(userId);
        if (viewerId == null || viewerId.equals(userId)) {
            return UserConverter.toProfile(user, listTechTags(userId),
                    isFollowing(viewerId, userId), false);
        }
        BlockDirection direction = blockService.checkDirection(viewerId, userId);
        if (direction == BlockDirection.BLOCKED_BY_TARGET || direction == BlockDirection.MUTUAL) {
            BlockMetrics.recordIntercepted("identity", "profile", direction);
            throw new BizException(ErrorCode.FORBIDDEN, "对方已限制查看主页");
        }
        if (direction == BlockDirection.BLOCKED_BY_ACTOR) {
            BlockMetrics.recordIntercepted("identity", "profile", direction);
            return UserConverter.toBlockedShellProfile(user);
        }
        return UserConverter.toProfile(user, listTechTags(userId),
                isFollowing(viewerId, userId), false);
    }

    @Override
    @Transactional
    public UserDetailResponse updateMyProfile(Long userId, UpdateMeRequest request) {
        // 归一化昵称/简介
        String nickname = request.nickname().trim();
        String bio = StringUtils.hasText(request.bio()) ? request.bio().trim() : null;
        List<String> techTags = request.techTags() == null ? List.of() : request.techTags();

        // 先归一化并校验标签数量，再动库
        List<String> distinctTags = techTags.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .toList();
        if (distinctTags.size() > MAX_TECH_TAGS) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "技术栈标签最多 " + MAX_TECH_TAGS + " 个");
        }

        // 敏感词校验排在 requireUser / 任何写库动作之前：命中即拒绝，不产生任何数据库往返。
        // 昵称、简介、标签一次性提交给内核（内核内部逐条归一化后扫描，词库为空时零开销）。
        sensitiveContentGuard.assertClean(allProfileTexts(nickname, bio, distinctTags));

        User user = requireUser(userId);
        user.setNickname(nickname);
        user.setBio(bio);
        userMapper.updateById(user);
        // 昵称进入 content 的列表 / 搜索投影
        publishProjection(user);

        // 全量覆盖标签：先删后插（同一事务，失败即回滚）
        userTechTagMapper.delete(new LambdaQueryWrapper<UserTechTag>().eq(UserTechTag::getUserId, userId));
        for (int i = 0; i < distinctTags.size(); i++) {
            UserTechTag tag = new UserTechTag();
            tag.setUserId(userId);
            tag.setTagName(distinctTags.get(i));
            tag.setSortOrder(i);
            tag.setCreatedAt(LocalDateTime.now());
            userTechTagMapper.insert(tag);
        }
        userSnapshotCache.evictAfterCommit(userId);
        return getMyDetail(userId);
    }

    /**
     * 把「昵称 + 简介 + 技术栈标签」摊平成一次内核调用的入参。
     *
     * <p>逐条调用 {@code assertClean} 也能工作，但会让内核重建同一个字符串数组 N 次、
     * 也让日志/指标口径变成「一次保存 = N 次检查」。摊平后一次扫描即可。
     * {@code bio} 为 {@code null} 时内核会跳过（{@code SensitiveWordMatcher} 对 null/空串直接放行）。
     */
    private static String[] allProfileTexts(String nickname, String bio, List<String> distinctTags) {
        String[] texts = new String[2 + distinctTags.size()];
        texts[0] = nickname;
        texts[1] = bio;
        for (int i = 0; i < distinctTags.size(); i++) {
            texts[i + 2] = distinctTags.get(i);
        }
        return texts;
    }

    @Override
    @Transactional
    public void updateAvatarUrl(Long userId, String avatarUrl) {
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getAvatarUrl, avatarUrl));
        userSnapshotCache.evictAfterCommit(userId);
        // 头像进入 content 的作者卡片投影；update 未回填实体，重读一次（主键查，成本可控）。
        // 必须与上面的库更新同事务：否则库更新先提交、Outbox 写入失败，头像投影永久停在旧值（P1-3）。
        publishProjection(userMapper.selectById(userId));
    }

    @Override
    public void updatePasswordHash(Long userId, String passwordHash) {
        int rows = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getPasswordHash, passwordHash));
        if (rows == 0) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
    }

    @Override
    public boolean setInitialPasswordHash(Long userId, String passwordHash) {
        return userMapper.setInitialPasswordHash(userId, passwordHash) > 0;
    }

    @Override
    public void updateEmail(Long userId, String email, LocalDateTime verifiedAt) {
        int rows = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getEmail, email)
                .set(User::getEmailVerifiedAt, verifiedAt));
        if (rows == 0) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
    }

    @Override
    public boolean markEmailVerified(Long userId, LocalDateTime verifiedAt) {
        return userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .isNull(User::getEmailVerifiedAt)
                .set(User::getEmailVerifiedAt, verifiedAt)) > 0;
    }

    // ===== 两步验证轮次新增 =====

    @Override
    public void updateTotpSetup(Long userId, String encryptedSecret) {
        int rows = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getTotpSecret, encryptedSecret)
                .set(User::getTotpEnabledAt, null)
                .set(User::getTotpLastUsedStep, null));
        if (rows == 0) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
    }

    @Override
    public boolean markTotpEnabled(Long userId, LocalDateTime enabledAt, long lastUsedStep) {
        return userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .isNull(User::getTotpEnabledAt)
                .set(User::getTotpEnabledAt, enabledAt)
                .set(User::getTotpLastUsedStep, lastUsedStep)) > 0;
    }

    @Override
    public boolean advanceTotpStep(Long userId, long step) {
        return userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .and(w -> w.isNull(User::getTotpLastUsedStep).or().lt(User::getTotpLastUsedStep, step))
                .set(User::getTotpLastUsedStep, step)) > 0;
    }

    @Override
    public void clearTotp(Long userId) {
        int rows = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getTotpSecret, null)
                .set(User::getTotpEnabledAt, null)
                .set(User::getTotpLastUsedStep, null));
        if (rows == 0) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
    }

    // ===== 管理员账号安全轮次新增 =====

    @Override
    public void updateTotpRequired(Long userId, int required) {
        int rows = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getTotpRequired, required));
        if (rows == 0) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
    }

    @Override
    public List<String> listTechTags(Long userId) {
        return UserTechTagConverter.toTags(userTechTagMapper.selectList(new LambdaQueryWrapper<UserTechTag>()
                .eq(UserTechTag::getUserId, userId)
                .orderByAsc(UserTechTag::getSortOrder)));
    }

    @Override
    public Map<Long, UserBrief> findBriefs(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<Long> distinctIds = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectBatchIds(distinctIds).stream()
                .collect(Collectors.toMap(User::getId, UserConverter::toBrief));
    }

    /**
     * 批量查角色（治理运营轮次新增）：治理批量审核 / 批量处置的 O(1) 预检专用。
     *
     * <p>fail-closed：{@code selectBatchIds} 经 {@code @TableLogic} 自动过滤已注销用户，
     * 不存在的 id 不出现在结果 Map 中；不校验 status，与 {@link #roleOf(Long)} 口径一致。
     */
    @Override
    public UserSearchPage searchUsers(List<String> patterns, String q, String prefix, String sort,
                                      int offset, int limit, List<Long> excludeUserIds) {
        if (patterns == null || patterns.isEmpty()) {
            return new UserSearchPage(List.of(), 0);
        }
        List<Long> excludes = normalizeExcludeIds(excludeUserIds);
        int safeLimit = Math.max(1, Math.min(limit, MAX_SEARCH_PAGE_SIZE));
        int safeOffset = Math.max(0, offset);
        String normalizedSort = sort == null ? "" : sort;
        List<User> rows = userMapper.searchActiveUsers(q, prefix, patterns, normalizedSort,
                safeOffset, safeLimit, excludes);
        long total = userMapper.countSearchUsers(patterns, excludes);
        return new UserSearchPage(rows.stream().map(UserServiceImpl::toSearchItem).toList(), total);
    }

    @Override
    public List<UserSearchItem> suggestUsers(String q, String prefix, String pattern, int limit,
                                             List<Long> excludeUserIds) {
        if (!StringUtils.hasText(pattern)) {
            return List.of();
        }
        int safeLimit = Math.max(1, Math.min(limit, MAX_SEARCH_PAGE_SIZE));
        return userMapper.suggestActiveUsers(q, prefix, pattern, safeLimit,
                        normalizeExcludeIds(excludeUserIds)).stream()
                .map(UserServiceImpl::toSearchItem)
                .toList();
    }

    @Override
    public List<UserProfileSyncedEvent> projectionPage(long afterId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, MAX_PROJECTION_PAGE_SIZE));
        return userMapper.selectProjectionPage(Math.max(0, afterId), safeLimit).stream()
                .map(user -> new UserProfileSyncedEvent(user.getId(), user.getUsername(), user.getNickname(),
                        user.getAvatarUrl(), user.getRole(), user.getStatus(),
                        false, ProjectionVersionGenerator.next(userMapper)))
                .toList();
    }

    private static List<Long> normalizeExcludeIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        // 去空、去重并限制长度：IN 列表过长会拖慢 SQL，拉黑关系本身在上游已有上限
        return ids.stream().filter(Objects::nonNull).distinct().limit(MAX_SEARCH_EXCLUDES).toList();
    }

    private static UserSearchItem toSearchItem(User user) {
        return new UserSearchItem(user.getId(), user.getUsername(), user.getNickname(),
                user.getAvatarUrl(), user.getRole(), user.getBio(), user.getCreatedAt());
    }

    @Override
    public Map<Long, String> rolesOf(Collection<Long> userIds) {        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        List<Long> distinctIds = userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectBatchIds(distinctIds).stream()
                .collect(Collectors.toMap(User::getId, User::getRole, (a, b) -> a, LinkedHashMap::new));
    }

    @Override
    public MailUserProfile mailProfile(Long userId) {
        // selectById 自带 @TableLogic 过滤：已注销与不存在同为 20004，mail 侧无需区分
        User user = userId == null ? null : userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        // 不过滤 status：封禁 / 禁言用户仍要收账号安全邮件
        return new MailUserProfile(user.getId(), user.getUsername(), user.getEmail(),
                user.getNickname(), false);
    }

    @Override
    public UserBrief requireActiveUser(Long userId) {
        // 治理域：先惰性解除到期封禁，再判断状态（到期用户无需等定时任务即可恢复）
        User user = requireUserWithLazyUnban(userId);
        if (!User.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
        return UserConverter.toBrief(user);
    }

    @Override
    public void adjustPostCount(Long userId, int delta) {
        userMapper.adjustPostCount(userId, delta);
        userSnapshotCache.evictAfterCommit(userId);
        // 计数徽章（FIRST_POST / POSTS_10）：只在新计数达标（delta>0）时异步合并评估；只增不撤
        if (delta > 0) {
            eventPublisher.publishEvent(new BadgeEvaluationEvent(userId));
        }
    }

    @Override
    public void adjustLikeReceivedCount(Long userId, int delta) {
        userMapper.adjustLikeReceivedCount(userId, delta);
    }

    @Override
    public void adjustAnswerCount(Long userId, int delta) {
        userMapper.adjustAnswerCount(userId, delta);
        userSnapshotCache.evictAfterCommit(userId);
        // 计数徽章（FIRST_ANSWER / ANSWERS_10）
        if (delta > 0) {
            eventPublisher.publishEvent(new BadgeEvaluationEvent(userId));
        }
    }

    @Override
    public void adjustAcceptedAnswerCount(Long userId, int delta) {
        userMapper.adjustAcceptedAnswerCount(userId, delta);
        userSnapshotCache.evictAfterCommit(userId);
        // 计数徽章（FIRST_ACCEPTED）：被采纳是正向贡献，只在 delta>0 时评估；只增不撤
        if (delta > 0) {
            eventPublisher.publishEvent(new BadgeEvaluationEvent(userId));
        }
    }

    @Override
    public void adjustQuestionCount(Long userId, int delta) {
        userMapper.adjustQuestionCount(userId, delta);
        userSnapshotCache.evictAfterCommit(userId);        // 计数徽章（FIRST_QUESTION）
        if (delta > 0) {
            eventPublisher.publishEvent(new BadgeEvaluationEvent(userId));
        }
    }

    @Override
    public List<Long> listFolloweeIds(Long userId) {
        if (userId == null) {
            return List.of();
        }
        // 最多 500（关注上限），按关注时间倒序取最近 500；超量数据正常情况下不存在
        return userFollowMapper.selectList(new LambdaQueryWrapper<UserFollow>()
                        .eq(UserFollow::getFollowerId, userId)
                        .orderByDesc(UserFollow::getCreatedAt)
                        .orderByDesc(UserFollow::getId)
                        .last("LIMIT " + UserFollow.MAX_FOLLOWING))
                .stream()
                .map(UserFollow::getFolloweeId)
                .toList();
    }

    @Override
    public boolean isFollowing(Long viewerId, Long targetId) {
        if (viewerId == null || targetId == null || viewerId.equals(targetId)) {
            return false;
        }
        return userFollowMapper.selectCount(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerId, viewerId)
                .eq(UserFollow::getFolloweeId, targetId)) > 0;
    }

    @Override
    public Map<Long, UserCard> findCards(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<Long> distinctIds = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectBatchIds(distinctIds).stream()
                .collect(Collectors.toMap(User::getId, UserConverter::toCard));
    }

    // ===== 治理域轮次新增 =====

    @Override
    public void requireLoginAllowed(Long userId) {
        User user = requireUserWithLazyUnban(userId);
        if (!User.STATUS_ACTIVE.equals(user.getStatus())) {
            // 永久封禁、未到期封禁、DISABLED 都在此拒绝；禁言不影响登录
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
    }

    @Override
    public void assertCanCreateContent(Long userId) {
        User user = requireUserWithLazyUnban(userId);
        if (!User.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
        LocalDateTime mutedUntil = user.getMutedUntil();
        if (mutedUntil == null) {
            return;
        }
        if (!mutedUntil.isAfter(LocalDateTime.now())) {
            // 禁言到期：走独立写事务的条件更新（只清禁言字段，不动状态）
            if (punishmentExpiryService.expireMuteIfNeeded(userId)) {
                return;
            }
            // 影响 0 行 = 并发下已被管理员续期禁言 / 改为封禁，或已被别人解除。
            // 必须重读一次再判断：绝不能因为「我以为它到期了」就放行新处罚。
            User latest = requireUser(userId);
            if (!User.STATUS_ACTIVE.equals(latest.getStatus())) {
                throw new BizException(ErrorCode.ACCOUNT_DISABLED);
            }
            mutedUntil = latest.getMutedUntil();
            if (mutedUntil == null || !mutedUntil.isAfter(LocalDateTime.now())) {
                return;
            }
        }
        throw new BizException(ErrorCode.ACCOUNT_MUTED,
                "账号已被禁言至 " + mutedUntil.format(PUNISH_TIME_FORMAT) + "，期间不能发布内容");
    }

    @Override
    public UserPunishmentSnapshot punishmentStatus(Long userId) {
        // 申诉系统内部口径：不走缓存，先惰性解除到期封禁，再惰性清空到期禁言，最后读最新状态
        User user = requireUserWithLazyUnban(userId);
        LocalDateTime mutedUntil = user.getMutedUntil();
        if (mutedUntil != null && !mutedUntil.isAfter(LocalDateTime.now())) {
            // 影响 0 行 = 并发下已被别人解除禁言 / 改为封禁，重读一次拿最新状态，绝不自行假定已解除
            punishmentExpiryService.expireMuteIfNeeded(userId);
            user = requireUser(userId);
        }
        return new UserPunishmentSnapshot(user.getId(), user.getStatus(), user.getBannedUntil(),
                user.getMutedUntil(), user.getPunishReason());
    }

    @Override
    public UserRef reportRef(Long userId) {
        User user = requireUser(userId);
        return UserConverter.toRef(user);
    }

    @Override
    public PageResult<AdminUserItem> adminPage(String keyword, String status, int page, int pageSize) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        // 关键词 trim 后为空（如全空白）→ 空页，避免 LIKE '%%' 放大结果
        String trimmed = keyword == null ? "" : keyword.trim();
        if (StringUtils.hasText(keyword) && trimmed.isEmpty()) {
            return new PageResult<>(List.of(), 0, page, pageSize);
        }
        if (!trimmed.isEmpty()) {
            String word = escapeLike(trimmed);
            wrapper.and(w -> w.like(User::getUsername, word).or().like(User::getNickname, word));
        }
        if (User.STATUS_ACTIVE.equals(status) || User.STATUS_BANNED.equals(status)
                || User.STATUS_DISABLED.equals(status)) {
            wrapper.eq(User::getStatus, status);
        }
        // ALL 或未知值不过滤（后台 status=DISABLED 由治理侧白名单保证，这里兜底）
        wrapper.orderByDesc(User::getCreatedAt).orderByDesc(User::getId);
        Page<User> result = userMapper.selectPage(new Page<>(page, pageSize), wrapper);
        List<AdminUserItem> items = result.getRecords().stream().map(UserConverter::toAdminItem).toList();
        return new PageResult<>(items, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    @Transactional
    public AdminUserItem ban(Long operatorId, Long targetId, Integer days, String reason) {
        User target = requirePunishable(operatorId, targetId);
        String trimmedReason = requireReason(reason);
        LocalDateTime until = null;
        if (days != null) {
            if (days < 1 || days > MAX_BAN_DAYS) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "封禁天数须为 1-3650，或留空表示永久");
            }
            until = LocalDateTime.now().plusDays(days);
        }
        // 封禁覆盖禁言：同时清空 muted_until
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, target.getId())
                .set(User::getStatus, User.STATUS_BANNED)
                .set(User::getBannedUntil, until)
                .set(User::getMutedUntil, null)
                .set(User::getPunishReason, trimmedReason));
        userTokenService.revokeAllByUserId(target.getId());
        userSnapshotCache.evictAfterCommit(target.getId());
        userSnapshotCache.evictUsernameIndexAfterCommit();
        User banned = requireUser(target.getId());
        publishProjection(banned);
        return UserConverter.toAdminItem(banned);
    }

    @Override
    @Transactional
    public AdminUserItem unban(Long operatorId, Long targetId) {
        User target = requirePunishable(operatorId, targetId);
        if (!User.STATUS_BANNED.equals(target.getStatus())) {
            // 幂等：未封禁直接返回；也不把 DISABLED 账号误恢复成 ACTIVE
            return UserConverter.toAdminItem(target);
        }
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, target.getId())
                .set(User::getStatus, User.STATUS_ACTIVE)
                .set(User::getBannedUntil, null)
                .set(User::getPunishReason, null));
        userSnapshotCache.evictAfterCommit(target.getId());
        userSnapshotCache.evictUsernameIndexAfterCommit();
        User unbanned = requireUser(target.getId());
        publishProjection(unbanned);
        return UserConverter.toAdminItem(unbanned);
    }

    @Override
    @Transactional
    public AdminUserItem mute(Long operatorId, Long targetId, int days, String reason) {
        User target = requirePunishable(operatorId, targetId);
        String trimmedReason = requireReason(reason);
        if (days < 1 || days > MAX_MUTE_DAYS) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "禁言天数须为 1-365");
        }
        // 状态机互斥：ban() 会清空 muted_until（封禁覆盖禁言），unmute() 也依赖
        // 「被封禁的用户 muted_until 恒 null」这个前提。若允许对封禁 / 停用账号禁言，
        // 就会产生双处罚叠加并覆写同一个 punish_reason——之后无论自动解封还是手动 unmute，
        // 都会连带清掉另一方的处罚原因。
        requireMuteable(target);
        // 重复禁言以新到期时间覆盖；显式带 status 条件，防止并发期间被另一个管理员 ban() / disable()
        int updated = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, target.getId())
                .eq(User::getStatus, User.STATUS_ACTIVE)
                .set(User::getMutedUntil, LocalDateTime.now().plusDays(days))
                .set(User::getPunishReason, trimmedReason));
        if (updated == 0) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "账号状态已变化，请重试");
        }
        return UserConverter.toAdminItem(requireUser(target.getId()));
    }

    @Override
    @Transactional
    public AdminUserItem unmute(Long operatorId, Long targetId) {
        User target = requirePunishable(operatorId, targetId);
        if (target.getMutedUntil() == null) {
            // 幂等：未禁言直接返回（mute() 已保证封禁 / 停用用户不会有 muted_until，
            // 因此这里不会误清封禁原因）
            return UserConverter.toAdminItem(target);
        }
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, target.getId())
                .set(User::getMutedUntil, null)
                .set(User::getPunishReason, null));
        return UserConverter.toAdminItem(requireUser(target.getId()));
    }

    // ===== 身份与激励后台闭环轮次新增：角色升降 / DISABLED 启停 / 人工调分 =====

    /**
     * 角色升降（仅 ADMIN）。变更后<b>强制吊销全部令牌并清缓存</b>：JWT 内嵌旧 role claim，
     * 只改库不吊销则被降级者在 access token 有效期内（30 分钟）仍持有旧权限；
     * 同时关闭现有 SSE 连接，迫使其重新登录签发带新角色的令牌。
     *
     * <p>守卫链：操作者 ACTIVE ADMIN（Service 第二道防线）→ 合法角色 / 自改拦截 →
     * 目标存在且 ACTIVE → 幂等（同角色直接返回，不吊销）→ 末位活跃 ADMIN 防死锁（降级时锁行统计）。
     * 审计由 governance 的 {@code ModerationAuditTemplate} 写（USER_ROLE_CHANGE）——本方法只管
     * 数据归属，避免 identity / governance 双写审计行。
     */
    @Override
    @Transactional
    public AdminUserItem updateRole(Long operatorId, Long targetId, String role) {
        requireOperatorAdmin(operatorId, "调整用户角色");
        if (operatorId.equals(targetId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能修改自己的角色");
        }
        String normalized = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        if (!ASSIGNABLE_ROLES.contains(normalized)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "角色仅支持 USER / MODERATOR / ADMIN");
        }
        User target = Optional.ofNullable(userMapper.selectByIdForUpdate(targetId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "用户不存在"));
        if (!User.STATUS_ACTIVE.equals(target.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "非正常状态账号不可调整角色");
        }
        if (normalized.equals(target.getRole())) {
            // 幂等：重复授予同角色直接返回，不吊销令牌（避免无意义踢下线）
            return UserConverter.toAdminItem(target);
        }
        if (User.ROLE_ADMIN.equals(target.getRole()) && !User.ROLE_ADMIN.equals(normalized)) {
            // 降级最后一名活跃 ADMIN 会让治理后台失去全部可用入口：锁定读集合防并发竞态
            if (userMapper.selectActiveAdminIdsForUpdate().size() <= 1) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "系统至少需保留一名正常状态管理员");
            }
        }
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, targetId)
                .set(User::getRole, normalized));
        userTokenService.revokeAllByUserId(targetId);
        userSnapshotCache.evictAfterCommit(targetId);
        userSnapshotCache.evictUsernameIndexAfterCommit();
        User roleChanged = requireUser(targetId);
        publishProjection(roleChanged);
        return UserConverter.toAdminItem(roleChanged);
    }

    /**
     * 停用账号（仅 ADMIN）。与 BANNED 严格隔离的不变量：<b>DISABLED 不携带任何
     * {@code banned_until} / {@code muted_until}</b>（转停用时一并清空）；到期恢复任务
     * 只更新 {@code status='BANNED'} 的行，永不触碰 DISABLED（否则停用会被定时任务洗成 ACTIVE）。
     *
     * <p>守卫：操作者 ACTIVE ADMIN；禁止停用自己；目标为 ADMIN → 403（与 requirePunishable
     * 的「ADMIN 不可被处罚」同口径——要停用管理员须先降级角色）；已停用仅同步停用理由（幂等）。
     */
    @Override
    @Transactional
    public AdminUserItem disableUser(Long operatorId, Long targetId, String reason) {
        requireOperatorAdmin(operatorId, "停用账号");
        if (operatorId.equals(targetId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能停用自己");
        }
        String trimmedReason = requireReason(reason);
        User target = Optional.ofNullable(userMapper.selectByIdForUpdate(targetId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "用户不存在"));
        if (User.ROLE_ADMIN.equals(target.getRole())) {
            throw new BizException(ErrorCode.FORBIDDEN, "管理员账号不可停用，请先降级角色");
        }
        if (User.STATUS_DISABLED.equals(target.getStatus())) {
            // 幂等：首次停用已吊销全部令牌，这里只同步停用理由（停用期间登录被拒、无法再签发新令牌）。
            // 同时清掉可能残留的 V54 注销冻结标记：管理员停用与注销冻结共用 DISABLED，
            // 残留标记会让注销流程误判「已在冻结中」而跳过 ACTIVE 校验。
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getId, targetId)
                    .set(User::getDeletionFrozenAt, null)
                    .set(User::getPunishReason, trimmedReason));
            return UserConverter.toAdminItem(requireUser(targetId));
        }
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, targetId)
                .set(User::getStatus, User.STATUS_DISABLED)
                .set(User::getBannedUntil, null)
                .set(User::getMutedUntil, null)
                // 管理员停用不是注销冻结：必须清掉可能残留的 V54 冻结标记，
                // 否则该账号之后会被注销流程误判为「已在冻结中」而跳过 ACTIVE 校验
                .set(User::getDeletionFrozenAt, null)
                .set(User::getPunishReason, trimmedReason));
        // 即时踢下线：refresh 条件吊销 + 用户级 min_iat 使旧 access token 立即失效 + SSE 断连
        userTokenService.revokeAllByUserId(targetId);
        userSnapshotCache.evictAfterCommit(targetId);
        userSnapshotCache.evictUsernameIndexAfterCommit();
        User disabled = requireUser(targetId);
        publishProjection(disabled);
        return UserConverter.toAdminItem(disabled);
    }

    /**
     * 启用账号（仅 ADMIN）。状态机互斥：BANNED <b>严禁</b>经此路径恢复（409，堵住绕过
     * 解封审计的旁路——unban 也不恢复 DISABLED，两条路互不越界）；ACTIVE 幂等返回；
     * DISABLED → ACTIVE 清空全部处罚字段。不吊销令牌：停用瞬间已吊销，停用期间无法再签发。
     */
    @Override
    @Transactional
    public AdminUserItem enableUser(Long operatorId, Long targetId) {
        requireOperatorAdmin(operatorId, "启用账号");
        User target = Optional.ofNullable(userMapper.selectByIdForUpdate(targetId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "用户不存在"));
        if (User.STATUS_ACTIVE.equals(target.getStatus())) {
            // 幂等：已是正常状态直接返回
            return UserConverter.toAdminItem(target);
        }
        if (User.STATUS_BANNED.equals(target.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "封禁账号请使用解封接口，不可直接启用");
        }
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, targetId)
                .set(User::getStatus, User.STATUS_ACTIVE)
                .set(User::getBannedUntil, null)
                .set(User::getMutedUntil, null)
                // 重新启用即放弃注销冻结：清掉 V54 标记，避免残留标记让后续注销跳过 ACTIVE 校验
                .set(User::getDeletionFrozenAt, null)
                .set(User::getPunishReason, null));
        userSnapshotCache.evictAfterCommit(targetId);
        userSnapshotCache.evictUsernameIndexAfterCommit();
        User enabled = requireUser(targetId);
        publishProjection(enabled);
        return UserConverter.toAdminItem(enabled);
    }

    /**
     * 管理员人工调分（仅 ADMIN）。死守 {@code SUM(t_reputation_log.delta) == t_user.reputation}：
     * 行锁读旧值 → 按 0 下限截断计算 applied；applied == 0（如声望 0 再扣）<b>不写流水行</b>，
     * 响应明示 {@code appliedDelta=0}（治理审计 detail 由 governance 按响应写明）。
     * 流水带 {@code operator_id} / {@code reason}（V48 新列）——公开明细契约
     * {@code ReputationLogItem} 保持七字段，<b>严禁向普通用户泄漏操作人</b>。
     */
    @Override
    @Transactional
    public AdminReputationAdjustResponse adjustReputationByAdmin(Long operatorId, Long targetId,
                                                                 Integer delta, String reason) {
        requireOperatorAdmin(operatorId, "人工调分");
        if (operatorId.equals(targetId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能对自己调分");
        }
        if (delta == null || delta == 0) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "调分值不能为 0");
        }
        String trimmedReason = requireReason(reason);
        Integer old = userMapper.selectReputationForUpdate(targetId);
        if (old == null) {
            // 与孤儿内容清理（applyReputation 静默跳过）不同：管理端人工调分必须显式报错
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        int applied = Math.max(old + delta, 0) - old;
        if (applied != 0) {
            userMapper.adjustReputation(targetId, applied);
            ReputationLog entry = new ReputationLog();
            entry.setUserId(targetId);
            entry.setAction(ReputationAction.ADMIN_ADJUST.name());
            entry.setDelta(applied);
            entry.setTargetType(ReputationAction.ADMIN_ADJUST.defaultTargetType());
            entry.setTargetId(targetId);
            entry.setOperatorId(operatorId);
            entry.setReason(trimmedReason);
            reputationLogMapper.insert(entry);
            userSnapshotCache.evictAfterCommit(targetId);
            // 正向调整可能跨过 REPUTATION_500 门槛：提交后异步合并评估
            if (applied > 0) {
                eventPublisher.publishEvent(new BadgeEvaluationEvent(targetId));
            }
        }
        int current = old + applied;
        return new AdminReputationAdjustResponse(targetId, old, delta, applied, current,
                ReputationLevel.of(current));
    }

    /**
     * 禁言前置校验：封禁中（含已到期但尚未解除的窗口期）与停用账号一律拒绝。
     *
     * <p>「已到期但未解除」也拒绝是刻意的：最多 60 秒后定时任务会把它恢复成 ACTIVE，
     * 管理员届时重试即可。反过来放行则会在封禁字段与新禁言之间制造不一致状态。
     */
    private static void requireMuteable(User target) {
        if (User.STATUS_DISABLED.equals(target.getStatus()) || User.STATUS_BANNED.equals(target.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "封禁或停用账号不可设置禁言");
        }
    }

    @Override
    public AuthorSnapshot authorSnapshot(Long userId) {
        User user = requireUser(userId);
        long accountAgeDays = ChronoUnit.DAYS.between(user.getCreatedAt().toLocalDate(), LocalDate.now());
        if (accountAgeDays < 0) {
            // 时钟回拨等异常情况归 0，按「刚注册」对待
            accountAgeDays = 0;
        }
        int published = nvl(user.getPostCount()) + nvl(user.getQuestionCount()) + nvl(user.getAnswerCount());
        return new AuthorSnapshot(user.getRole(), accountAgeDays, published);
    }

    @Override
    public String roleOf(Long userId) {
        return requireUser(userId).getRole();
    }

    // ===== 激励成长轮次新增：声望账本 / 等级 / 徽章门面 =====

    /** 帖子被点赞的声望名义值（与 ReputationAction.POST_LIKED 对齐，追回计算用） */
    public static final int POST_LIKE_REPUTATION = 2;

    /** 帖子被收藏的声望名义值（与 ReputationAction.POST_FAVORITED 对齐，追回计算用） */
    public static final int POST_FAVORITE_REPUTATION = 3;

    /** 回答被赞同的声望名义值（与 ReputationAction.ANSWER_UPVOTED 对齐，追回计算用，第十七轮新增） */
    public static final int ANSWER_UPVOTE_REPUTATION = 2;

    @Override
    @Transactional
    public void adjustReputation(Long userId, ReputationAction action, String targetType, Long targetId) {
        applyReputation(userId, action, action.nominalDelta(), targetType, targetId);
    }

    @Override
    @Transactional
    public void revokePostInteractions(Long authorId, Long postId, int likeCount, int favoriteCount) {
        // 计算值：追回该帖仍携带的赞/藏声望；帖子不可访问后互动计数保持不变即可
        int computed = -(POST_LIKE_REPUTATION * likeCount + POST_FAVORITE_REPUTATION * favoriteCount);
        if (computed == 0) {
            return;
        }
        applyReputation(authorId, ReputationAction.POST_INTERACTIONS_REVOKED, computed, "POST", postId);
    }

    @Override
    @Transactional
    public void revokeAnswerInteractions(Long authorId, Long answerId, int upvoteCount) {
        // 计算值：追回该回答仍携带的赞同声望；反对不进账本，无反对可追（取舍 185）
        int computed = -(ANSWER_UPVOTE_REPUTATION * upvoteCount);
        if (computed == 0) {
            return;
        }
        applyReputation(authorId, ReputationAction.ANSWER_INTERACTIONS_REVOKED, computed, "ANSWER", answerId);
    }

    /**
     * 声望写入的唯一路径（账本即真相）：
     * <ul>
     *   <li>正向增加：直接原子累加 {@code UPDATE ... SET reputation = reputation + delta}，无需先 {@code FOR UPDATE}；</li>
     *   <li>负向扣减：保留 {@code FOR UPDATE} 读旧值后按 0 下限截断，确保 {@code SUM(delta) == reputation} 不变量；</li>
     *   <li>徽章评估转为事务提交后异步合并执行，避免持用户行锁查多表（PERF-01）。</li>
     * </ul>
     */
    private void applyReputation(Long userId, ReputationAction action, int nominalDelta,
                                 String targetType, Long targetId) {
        if (nominalDelta == 0) {
            return;
        }
        int applied;
        if (nominalDelta > 0) {
            if (userMapper.adjustReputation(userId, nominalDelta) == 0) {
                return;
            }
            applied = nominalDelta;
        } else {
            Integer old = userMapper.selectReputationForUpdate(userId);
            if (old == null) {
                // 用户已注销（治理清理孤儿内容的场景）：不抛错，直接返回
                return;
            }
            applied = Math.max(old + nominalDelta, 0) - old;
            if (applied == 0) {
                // 已扣到 0：名义值再大也只记实际变更（此处为 0，不写行）
                return;
            }
            userMapper.adjustReputation(userId, applied);
        }
        ReputationLog log = new ReputationLog();
        log.setUserId(userId);
        log.setAction(action.name());
        log.setDelta(applied);
        log.setTargetType(targetType != null ? targetType : action.defaultTargetType());
        log.setTargetId(targetId);
        reputationLogMapper.insert(log);
        userSnapshotCache.evictAfterCommit(userId);
        // 声望徽章（REPUTATION_500）：仅在正向增加且提交后异步合并评估
        if (applied > 0) {
            eventPublisher.publishEvent(new BadgeEvaluationEvent(userId));
        }
    }

    @Override
    public ReputationLevel levelOf(Long userId) {
        User user = requireUser(userId);
        return ReputationLevel.of(user.getReputation() == null ? 0 : user.getReputation());
    }

    @Override
    public void evaluateBadges(Long userId) {
        badgeService.evaluate(userId);
    }

    @Override
    public void awardBadge(Long userId, String badgeCode) {
        badgeService.award(userId, badgeCode);
    }

    @Override
    public PageResult<ReputationLogItem> pageReputationLogs(Long userId, int page, int pageSize) {
        return pageReputationLogs(userId, page, pageSize, null);
    }

    @Override
    public PageResult<ReputationLogItem> pageReputationLogs(Long userId, int page, int pageSize, Long viewerId) {
        requireUser(userId);
        if (viewerId != null && !viewerId.equals(userId)) {
            BlockDirection direction = blockService.checkDirection(viewerId, userId);
            if (direction != BlockDirection.NONE) {
                BlockMetrics.recordIntercepted("identity", "reputation", direction);
                throw new BizException(ErrorCode.FORBIDDEN, "对方已限制查看声望明细");
            }
        }
        Page<ReputationLog> result = reputationLogMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<ReputationLog>()
                        .eq(ReputationLog::getUserId, userId)
                        .orderByDesc(ReputationLog::getCreatedAt)
                        .orderByDesc(ReputationLog::getId));
        List<ReputationLogItem> items = result.getRecords().stream()
                .map(UserServiceImpl::toReputationItem)
                .toList();
        return new PageResult<>(items, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    private static ReputationLogItem toReputationItem(ReputationLog row) {
        return new ReputationLogItem(row.getId(), row.getAction(), ReputationAction.labelOf(row.getAction()),
                row.getDelta(), row.getTargetType(), row.getTargetId(), row.getCreatedAt());
    }

    private static int nvl(Integer value) {
        return value == null ? 0 : value;
    }

    /**
     * 处罚的角色层级校验（URL 权限之外的第二道防线）：
     * 不能处罚自己（10001）；操作者必须是 MODERATOR/ADMIN；ADMIN 不可被处罚；
     * MODERATOR 只能处罚 USER（处罚版主/管理员 → 10004）。
     */
    private User requirePunishable(Long operatorId, Long targetId) {
        if (operatorId != null && operatorId.equals(targetId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能处罚自己");
        }
        User operator = requireUser(operatorId);
        boolean isAdmin = User.ROLE_ADMIN.equals(operator.getRole());
        if (!isAdmin && !User.ROLE_MODERATOR.equals(operator.getRole())) {
            // 先校验操作者权限再查目标：无权限者不该探知目标是否存在
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行处罚");
        }
        User target = requireUser(targetId);
        if (User.ROLE_ADMIN.equals(target.getRole())) {
            throw new BizException(ErrorCode.FORBIDDEN, "不能处罚管理员");
        }
        if (!isAdmin && !User.ROLE_USER.equals(target.getRole())) {
            throw new BizException(ErrorCode.FORBIDDEN, "版主只能处罚普通用户");
        }
        return target;
    }

    /** 处罚原因：trim 后 1-255 */
    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_REASON_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "处罚原因须为 1-255 个字符");
        }
        return trimmed;
    }

    /**
     * 角色升降 / 停用启用 / 人工调分的操作者第二道防线：网关已按 JWT 放行 ADMIN，
     * 这里按库内最新状态复核（操作者自己的角色 / 状态可能在并发期间刚被改动，
     * 例如被另一管理员降级或停用后仍持旧 JWT 的窗口内）。
     */
    private User requireOperatorAdmin(Long operatorId, String actionLabel) {
        User operator = requireUser(operatorId);
        if (!User.ROLE_ADMIN.equals(operator.getRole())) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅管理员可" + actionLabel);
        }
        if (!User.STATUS_ACTIVE.equals(operator.getStatus())) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅正常状态管理员可" + actionLabel);
        }
        return operator;
    }

    /**
     * 取用户并惰性解除到期封禁：status=BANNED 且 banned_until 已过 → 恢复 ACTIVE 并清空处罚字段。
     * 永久封禁（banned_until=NULL）与 DISABLED 不在此处理，由调用方按状态拒绝。
     *
     * <p><b>必须检查 expireBanIfNeeded 的返回值</b>：返回 false 表示条件更新影响 0 行，
     * 即「我读到的是过期封禁，但落库时它已经不是了」——典型场景是管理员在这两步之间续期封禁
     * 或把账号改成 DISABLED。此时若仍在内存里伪造 ACTIVE，就等于在并发窗口内放行了新处罚。
     * 正确做法是重读一次，让调用方按最新状态拒绝。
     */
    private User requireUserWithLazyUnban(Long userId) {
        User user = requireUser(userId);
        LocalDateTime until = user.getBannedUntil();
        if (User.STATUS_BANNED.equals(user.getStatus()) && until != null && !until.isAfter(LocalDateTime.now())) {
            // 独立写事务：GET 读路径的首次查询仍走 READ 池，只有命中到期封禁才切到 WRITE 池。
            if (punishmentExpiryService.expireBanIfNeeded(userId)) {
                user.setStatus(User.STATUS_ACTIVE);
                user.setBannedUntil(null);
                user.setMutedUntil(null);
                user.setPunishReason(null);
            } else {
                user = requireUser(userId);
            }
        }
        return user;
    }

    /**
     * 后台用户搜索的转义口径：用户名 / 昵称里下划线很常见（r5gui_mod_xxx），
     * 不能像公开搜索那样把通配符<b>删掉</b>——删掉会把 r5gui_mod 变成 r5guimod，永远搜不到。
     * 这里按 MySQL 默认转义符 {@code \} 把 % _ \ 转成字面量（与 content.support.SqlLikeSupport
     * 的「剥离」口径刻意不同，原因见 backend/README 已知取舍）。
     * 包外可见仅便于单测断言转义规则（public static，无状态纯函数）。
     */
    /** 投影同步的统一出口：只发进程内事件，由 UserProjectionListener 在同一事务内落 Outbox */
    private void publishProjection(User user) {
        if (user != null && user.getId() != null) {
            eventPublisher.publishEvent(new UserProjectionChangedEvent(user));
        }
    }

    public static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    // ===== @提醒与通知偏好轮次新增 =====

    @Override
    public UserBrief findPublicBriefByUsername(String username) {
        return findPublicBriefByUsername(username, null);
    }

    @Override
    public UserBrief findPublicBriefByUsername(String username, Long viewerId) {
        String normalized = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        if (!USERNAME_PATTERN.matcher(normalized).matches()) {
            // 非法格式与「查无此人」返回同一个 20004，不泄漏格式校验细节
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        // findByUsername 经 @TableLogic 自动带 deleted=0；与公开主页一致，不过滤 status
        User user = findByUsername(normalized)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "用户不存在"));
        if (viewerId != null && !viewerId.equals(user.getId())) {
            BlockDirection direction = blockService.checkDirection(viewerId, user.getId());
            if (direction == BlockDirection.BLOCKED_BY_TARGET || direction == BlockDirection.MUTUAL) {
                BlockMetrics.recordIntercepted("identity", "by_username", direction);
                throw new BizException(ErrorCode.FORBIDDEN, "对方已限制查看主页");
            }
        }
        return UserConverter.toBrief(user);
    }

    @Override
    public Map<String, Long> findActiveUserIdsByUsernames(Collection<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return Map.of();
        }
        List<String> names = usernames.stream()
                .filter(Objects::nonNull)
                .map(name -> name.toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
        if (names.isEmpty()) {
            return Map.of();
        }
        // @TableLogic 自动补 deleted=0；状态条件必须显式写，非 ACTIVE 用户不提醒
        return userMapper.selectList(new LambdaQueryWrapper<User>()
                        .select(User::getId, User::getUsername)
                        .in(User::getUsername, names)
                        .eq(User::getStatus, User.STATUS_ACTIVE))
                .stream()
                .collect(Collectors.toMap(User::getUsername, User::getId));
    }

    private User requireUser(Long userId) {
        return Optional.ofNullable(userMapper.selectById(userId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "用户不存在"));
    }
}
