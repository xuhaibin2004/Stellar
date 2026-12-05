package com.stellarloft.identity.api;

import com.stellarloft.common.api.PageResult;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import com.stellarloft.identity.dto.UpdateMeRequest;
import com.stellarloft.identity.vo.UserDetailResponse;
import com.stellarloft.identity.vo.UserProfileResponse;

/**
 * 用户能力的对外契约（identity 候选服务的 Facade）。
 *
 * <p>跨候选服务（content / governance / notification）只允许依赖本接口，不得注入
 * {@code UserService} 或任何 Mapper；返回 / 接收 {@code User} 实体的方法留在
 * {@code UserService}（identity 内部使用）。
 *
 * <p>方法签名与实现逐字一致，本接口只做「可见性收口」，不含任何逻辑。
 */
public interface UserFacade {

    boolean existsUsername(String username);

    boolean existsEmail(String email);

    boolean existsPhone(String phone);

    /** 本人完整资料（含 email / phone / status），不存在抛 20004 */
    UserDetailResponse getMyDetail(Long userId);

    /** 公开个人主页（不含敏感字段），不存在抛 20004 */
    UserProfileResponse getPublicProfile(Long userId);

    /**
     * 公开个人主页（带查看者）：额外计算 followed（当前查看者是否已关注该用户）。
     *
     * @param viewerId 当前登录用户 ID；游客传 null（followed 恒 false）
     */
    UserProfileResponse getPublicProfile(Long userId, Long viewerId);

    /**
     * 更新昵称与简介，并全量覆盖技术栈标签（先删后插，同一事务）。
     *
     * @throws com.stellarloft.common.api.BizException 用户不存在(20004)；标签超过 8 个(10001)
     * @return 更新后的本人完整资料
     */
    UserDetailResponse updateMyProfile(Long userId, UpdateMeRequest request);

    /** 仅更新头像地址 */
    void updateAvatarUrl(Long userId, String avatarUrl);

    /** 按展示顺序返回技术栈标签文本 */
    List<String> listTechTags(Long userId);

    // ===== 以下为内容域轮次新增（只增不改） =====

    /** 批量取作者摘要（列表组装用，禁止 N+1）；不存在的 id 直接忽略，按 id 索引返回 */
    Map<Long, UserBrief> findBriefs(Collection<Long> ids);

    /** 校验用户存在且 status=ACTIVE；不存在抛 20004，非 ACTIVE 抛 10005 */
    UserBrief requireActiveUser(Long userId);

    /** 调整发帖数（delta=+1/-1，结果不为负），供内容域发布/删除时调用 */
    void adjustPostCount(Long userId, int delta);

    // ===== 以下为互动域轮次新增（只增不改） =====

    /** 调整获赞数（delta=+1/-1，结果不为负），供互动域点赞/取消点赞时调用 */
    void adjustLikeReceivedCount(Long userId, int delta);

    // ===== 以下为问答 / 关注轮次新增（只增不改） =====

    /** 调整回答数（回答 +1 / 删除回答 -1，结果不为负），供问答域调用 */
    void adjustAnswerCount(Long userId, int delta);

    /**
     * 调整「被采纳回答数」（被采纳 +1 / 切换采纳或删除已采纳回答 -1，结果不为负）。
     *
     * <p>采纳榜只读本计数，identity 不再跨库直查 content 域的 {@code t_answer}。
     */
    void adjustAcceptedAnswerCount(Long userId, int delta);

    /** 调整提问数（提问 +1 / 删除问题 -1，结果不为负），供问答域调用 */
    void adjustQuestionCount(Long userId, int delta);

    /**
     * 当前用户关注的全部用户 ID（按关注时间倒序，最多 500 个）。
     * 供 content / qa 的关注流过滤使用；未关注任何人时返回空列表。
     */
    List<Long> listFolloweeIds(Long userId);

    /** viewer 是否关注 target；viewer 为 null 或等于 target 时恒 false（不关注自己） */
    boolean isFollowing(Long viewerId, Long targetId);

    /** 批量取用户卡片（含 bio，供粉丝 / 关注列表；禁止 N+1），不存在的 id 直接忽略 */
    Map<Long, UserCard> findCards(Collection<Long> ids);

    // ===== 以下为治理域轮次新增（只增不改） =====

    /**
     * 登录 / 刷新前校验：不存在抛 20004；封禁（永久或未到期）与 DISABLED 抛 10005；
     * 封禁已到期则<b>惰性恢复</b> ACTIVE 后放行（另有每分钟的 UserPunishmentExpiryJob 兜底清扫）。
     * 禁言不影响登录。
     */
    void requireLoginAllowed(Long userId);

    /**
     * 发内容前校验（帖子 / 问题 / 回答 / 评论的创建与编辑）：
     * 非 ACTIVE 抛 10005；禁言未到期抛 10006；禁言已到期则惰性解除后放行
     * （同样有每分钟的兜底清扫）。
     *
     * <p>点赞 / 收藏 / 举报 / 采纳 / 关注不走本校验——禁言只限制内容创作。
     */
    void assertCanCreateContent(Long userId);

    /**
     * 举报目标校验：用户存在且未逻辑删除（角色不限，管理员也可被举报）。
     *
     * @throws com.stellarloft.common.api.BizException 不存在 20004
     */
    UserRef reportRef(Long userId);

    /**
     * 后台用户分页：keyword 匹配 username / nickname（通配符按字面量剥离），
     * status=ALL|ACTIVE|BANNED（默认 ALL），按注册时间倒序。不含 email / phone。
     */
    PageResult<AdminUserItem> adminPage(String keyword, String status, int page, int pageSize);

    /**
     * 封禁：days 为 null 表示永久（banned_until=NULL）；1-3650 表示限期。
     * 同时清空 muted_until（封禁覆盖禁言）。不能封禁自己；ADMIN 不可被封；MODERATOR 只能封 USER。
     *
     * @throws com.stellarloft.common.api.BizException 自处罚 10001；越权 10004；参数 10001；不存在 20004
     */
    AdminUserItem ban(Long operatorId, Long targetId, Integer days, String reason);

    /** 解封：status=ACTIVE、清 banned_until 与 punish_reason；对未封禁用户幂等（不改 DISABLED） */
    AdminUserItem unban(Long operatorId, Long targetId);

    /** 禁言：days 1-365，muted_until=now+days；重复设置以新到期时间覆盖。角色约束同 ban */
    AdminUserItem mute(Long operatorId, Long targetId, int days, String reason);

    /** 解除禁言：清 muted_until 与 punish_reason；对未禁言用户幂等 */
    AdminUserItem unmute(Long operatorId, Long targetId);

    // ===== 以下为审核运营轮次新增（只增不改） =====

    /**
     * 审核策略用的作者快照：角色、注册天数、已发布内容数（帖+问+答；PENDING/REJECTED 从未计入）。
     *
     * <p>返回类型是契约层的 {@link AuthorSnapshot}，content 侧只读使用，不产生实现依赖。
     *
     * @throws com.stellarloft.common.api.BizException 不存在 20004
     */
    AuthorSnapshot authorSnapshot(Long userId);

    /**
     * 审核角色校验用：取用户角色。
     *
     * @throws com.stellarloft.common.api.BizException 不存在 20004
     */
    String roleOf(Long userId);

    // ===== 以下为激励成长轮次新增（只增不改） =====

    /**
     * 调整声望：action 决定名义值；事务内 FOR UPDATE 读旧值，按 0 下限截断后写回并记账
     * （applied=0 不写行）。用户不存在（已注销）直接返回，不抛错——治理清理孤儿内容的场景。
     * 锁顺序约定：业务流先改业务行、最后改用户行。
     */
    void adjustReputation(Long userId, ReputationAction action, String targetType, Long targetId);

    /**
     * 帖子删除时追回赞/藏声望：计算值 {@code -(2 × likeCount + 3 × favoriteCount)}，
     * 受同一套截断与记账约束；计算值为 0 时不写行。
     */
    void revokePostInteractions(Long authorId, Long postId, int likeCount, int favoriteCount);

    /**
     * 回答删除时追回赞同声望：计算值 {@code -(2 × upvoteCount)}（反对不进声望账本，无反对可追），
     * 受同一套截断与记账约束；计算值为 0 时不写行（第十七轮新增）。
     */
    void revokeAnswerInteractions(Long authorId, Long answerId, int upvoteCount);

    /** 当前声望等级（只读 reputation 一个字段，由 {@link ReputationLevel#of} 计算，不落库）。不存在抛 20004 */
    ReputationLevel levelOf(Long userId);

    /** 徽章门面：评估全部「用户自身计数类」徽章（幂等），委托 user/badge 的 BadgeService */
    void evaluateBadges(Long userId);

    /** 徽章门面：授予指定徽章（幂等；未知 code 忽略并告警），委托 user/badge 的 BadgeService */
    void awardBadge(Long userId, String badgeCode);

    /** 声望明细分页（时间倒序）；用户不存在抛 20004，无记录返回空页 */
    PageResult<ReputationLogItem> pageReputationLogs(Long userId, int page, int pageSize);

    /**
     * 声望明细分页（带查看者）：存在性校验优先，非本人查看时双向拉黑即 403。
     *
     * @param viewerId 当前登录用户 ID；游客传 null
     */
    PageResult<ReputationLogItem> pageReputationLogs(Long userId, int page, int pageSize, Long viewerId);

    // ===== 以下为 @提醒与通知偏好轮次新增（只增不改） =====

    /**
     * 按用户名取公开摘要（@ 链接跳转用）：大小写不敏感，trim 后不匹配
     * {@code ^[a-zA-Z0-9_]{3,20}$} 或不存在 / 已删除 → 20004。
     * 只返回 {@link UserBrief}（id / username / nickname / avatarUrl / role），
     * 不含 email / phone / status；不额外过滤 status（与公开主页一致）。
     */
    UserBrief findPublicBriefByUsername(String username);

    /**
     * 按用户名取公开摘要（带查看者）：被对方拉黑 / 互黑时抛 403；
     * 查看者自己拉黑对方时仍正常返回，便于跳转至脱敏壳页解除拉黑。
     *
     * @param viewerId 当前登录用户 ID；游客传 null
     */
    UserBrief findPublicBriefByUsername(String username, Long viewerId);

    /**
     * 批量把用户名解析为「存活且 ACTIVE」的用户 ID（@提醒用）。
     * 入参先转小写并去重；不存在的用户名不出现在结果里；已删除 / BANNED / DISABLED 一律忽略。
     * 返回 key 为数据库里的小写用户名，value 为用户 ID；空集合直接返回 {@code Map.of()}。
     */
    Map<String, Long> findActiveUserIdsByUsernames(Collection<String> usernames);

    // ===== 以下为账号安全轮次新增（只增不改） =====

    /** 更新密码哈希；用户不存在抛 20004 */
    void updatePasswordHash(Long userId, String passwordHash);

    /** 更新邮箱并同时写验证时间；唯一键冲突由调用方翻译成 20002 */
    void updateEmail(Long userId, String email, LocalDateTime verifiedAt);

    /** 仅当当前未验证时写验证时间；返回是否真正更新 */
    boolean markEmailVerified(Long userId, LocalDateTime verifiedAt);

    // ===== 以下为两步验证轮次新增（只增不改） =====

    /** 写入待启用种子，并清空 enabledAt / lastUsedStep；用户不存在抛 20004 */
    void updateTotpSetup(Long userId, String encryptedSecret);

    /** 仅当当前未启用时写启用时间与最近时间步；返回是否真正更新 */
    boolean markTotpEnabled(Long userId, LocalDateTime enabledAt, long lastUsedStep);

    /** 条件推进最近时间步：只有 NULL 或更小的 step 能更新；返回是否抢到 */
    boolean advanceTotpStep(Long userId, long step);

    /** 清空种子 / 启用时间 / 最近时间步；用户不存在抛 20004 */
    void clearTotp(Long userId);

    // ===== 以下为管理员账号安全轮次新增（只增不改） =====

    /** 写入强制两步验证标记（1 = 登录必须先完成注册；0 = 撤销）；用户不存在抛 20004 */
    void updateTotpRequired(Long userId, int required);
}
