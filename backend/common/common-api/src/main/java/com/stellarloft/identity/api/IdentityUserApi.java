package com.stellarloft.identity.api;

import com.stellarloft.common.api.PageResult;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * identity 对外的最小用户能力契约。
 *
 * <p>只保留跨服务实际使用的方法；{@code getMyDetail / getPublicProfile / updateMyProfile /
 * updateAvatarUrl / listTechTags} 这些控制器入参出参相关的完整资料方法仍留在 identity
 * 内部的 {@code UserFacade}，不进入 common-api。
 *
 * <p>本接口零框架依赖，不引用任何 entity / mapper / controller 类型。
 */
public interface IdentityUserApi {

    boolean existsUsername(String username);

    boolean existsEmail(String email);

    boolean existsPhone(String phone);

    /** 批量取作者摘要（列表组装用，禁止 N+1）；不存在的 id 直接忽略，按 id 索引返回 */
    Map<Long, UserBrief> findBriefs(Collection<Long> ids);

    /** 校验用户存在且 status=ACTIVE；不存在抛 20004，非 ACTIVE 抛 10005 */
    UserBrief requireActiveUser(Long userId);

    /** 调整发帖数（delta=+1/-1，结果不为负） */
    void adjustPostCount(Long userId, int delta);

    /** 调整获赞数（delta=+1/-1，结果不为负） */
    void adjustLikeReceivedCount(Long userId, int delta);

    /** 调整回答数（delta=+1/-1，结果不为负） */
    void adjustAnswerCount(Long userId, int delta);

    /** 调整提问数（delta=+1/-1，结果不为负） */
    void adjustQuestionCount(Long userId, int delta);

    /** 当前用户关注的全部用户 ID（按关注时间倒序，最多 500 个） */
    List<Long> listFolloweeIds(Long userId);

    /** viewer 是否关注 target；viewer 为 null 或等于 target 时恒 false */
    boolean isFollowing(Long viewerId, Long targetId);

    /** 批量取用户卡片（含 bio，供粉丝 / 关注列表；禁止 N+1） */
    Map<Long, UserCard> findCards(Collection<Long> ids);

    /** 登录 / 刷新前校验：不存在 20004；封禁 / DISABLED 10005；到期惰性恢复 */
    void requireLoginAllowed(Long userId);

    /** 发内容前校验：非 ACTIVE 10005；禁言未到期 10006；到期惰性解除 */
    void assertCanCreateContent(Long userId);

    /** 举报目标校验：用户存在且未逻辑删除（角色不限） */
    UserRef reportRef(Long userId);

    /** 后台用户分页：不含 email / phone */
    PageResult<AdminUserItem> adminPage(String keyword, String status, int page, int pageSize);

    /** 封禁：days 为 null 表示永久 */
    AdminUserItem ban(Long operatorId, Long targetId, Integer days, String reason);

    /** 解封 */
    AdminUserItem unban(Long operatorId, Long targetId);

    /** 禁言：days 1-365 */
    AdminUserItem mute(Long operatorId, Long targetId, int days, String reason);

    /** 解除禁言 */
    AdminUserItem unmute(Long operatorId, Long targetId);

    /** 审核策略用的作者快照：角色、注册天数、已发布内容数 */
    AuthorSnapshot authorSnapshot(Long userId);

    /** 审核角色校验用的用户角色 */
    String roleOf(Long userId);

    /** 调整声望：action 决定名义值，0 下限截断后写回并记账 */
    void adjustReputation(Long userId, ReputationAction action, String targetType, Long targetId);

    /** 帖子删除时追回赞 / 藏声望 */
    void revokePostInteractions(Long authorId, Long postId, int likeCount, int favoriteCount);

    /** 回答删除时追回赞同声望 */
    void revokeAnswerInteractions(Long authorId, Long answerId, int upvoteCount);

    /** 当前声望等级；不存在抛 20004 */
    ReputationLevel levelOf(Long userId);

    /** 评估用户自身计数类徽章（幂等） */
    void evaluateBadges(Long userId);

    /** 授予指定徽章（幂等；未知 code 忽略并告警） */
    void awardBadge(Long userId, String badgeCode);

    /** 声望明细分页（时间倒序） */
    PageResult<ReputationLogItem> pageReputationLogs(Long userId, int page, int pageSize);

    /** 按用户名取公开摘要：大小写不敏感，只返回 UserBrief */
    UserBrief findPublicBriefByUsername(String username);

    /** 批量把用户名解析为存活且 ACTIVE 的用户 ID */
    Map<String, Long> findActiveUserIdsByUsernames(Collection<String> usernames);

    /** 更新密码哈希；用户不存在抛 20004 */
    void updatePasswordHash(Long userId, String passwordHash);

    /** 更新邮箱并同时写验证时间 */
    void updateEmail(Long userId, String email, LocalDateTime verifiedAt);

    /** 仅当当前未验证时写验证时间；返回是否真正更新 */
    boolean markEmailVerified(Long userId, LocalDateTime verifiedAt);

    /** 写入待启用 TOTP 种子 */
    void updateTotpSetup(Long userId, String encryptedSecret);

    /** 仅当当前未启用时写启用时间与最近时间步 */
    boolean markTotpEnabled(Long userId, LocalDateTime enabledAt, long lastUsedStep);

    /** 条件推进最近时间步 */
    boolean advanceTotpStep(Long userId, long step);

    /** 清空 TOTP 种子 / 启用时间 / 最近时间步 */
    void clearTotp(Long userId);

    /** 写入强制两步验证标记 */
    void updateTotpRequired(Long userId, int required);
}
