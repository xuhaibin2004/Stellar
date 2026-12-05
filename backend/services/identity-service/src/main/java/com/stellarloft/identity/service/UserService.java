package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.MailUserProfile;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.api.UserSearchItem;
import com.stellarloft.identity.api.UserSearchPage;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.UserFacade;
import com.stellarloft.identity.entity.User;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 用户模块的内部服务接口：在契约层 {@link UserFacade} 之上补充「返回 / 接收实体」的方法。
 *
 * <p>跨候选服务不得依赖本接口，只依赖 {@code UserFacade}；identity 内部
 * （auth / account / user）继续注入本接口。这样跨域拿到的永远是纯 DTO，实体不外泄。
 */
public interface UserService extends UserFacade {

    /** 新增用户（ID 由 MyBatis-Plus 雪花算法回填） */
    User createUser(User user);

    Optional<User> findById(Long id);

    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    Optional<User> findByPhone(String phone);

    /**
     * 注册唯一键冲突后的当前读。必须在写事务内调用：REPEATABLE READ 的普通
     * {@code selectCount} 仍读事务起始快照，看不到并发赢家。
     */
    boolean existsUsernameForUpdate(String username);

    boolean existsEmailForUpdate(String email);

    boolean existsPhoneForUpdate(String phone);

    /** 仅当当前未设置密码（password_hash 为空）时写入初始密码哈希；返回是否更新成功 */
    boolean setInitialPasswordHash(Long userId, String passwordHash);

    // ===== 身份与激励后台闭环轮次新增（governance AdminUserController 经 Feign 代理） =====

    /**
     * 角色升降（identity 侧第二道防线：操作者必须 ACTIVE ADMIN）。变更成功即吊销全部令牌
     * （JWT 内嵌旧 role）并驱逐双侧缓存；审计由 governance 写（USER_ROLE_CHANGE），本方法不落审计。
     */
    AdminUserItem updateRole(Long operatorId, Long targetId, String role);

    /**
     * 停用账号（DISABLED）：清空 banned_until / muted_until（DISABLED 不携带任何处罚到期时间）、
     * 记 punish_reason、吊销全部令牌；目标为 ADMIN → 403。
     */
    AdminUserItem disableUser(Long operatorId, Long targetId, String reason);

    /**
     * 启用账号：DISABLED → ACTIVE 并清空全部处罚字段；BANNED → 409/20005（严禁旁路解封）；
     * ACTIVE 幂等返回。
     */
    AdminUserItem enableUser(Long operatorId, Long targetId);

    /**
     * 管理员人工调分：显式 delta + reason，行锁按 0 下限截断（applied==0 不写流水行），
     * 流水带 operator_id / reason；返回前后声望与实际生效值。
     */
    AdminReputationAdjustResponse adjustReputationByAdmin(Long operatorId, Long targetId,
                                                          Integer delta, String reason);

    /**
     * 申诉系统：实时查询用户处罚态快照（{@code status} / {@code bannedUntil} / {@code mutedUntil} /
     * {@code punishReason}）。
     *
     * <p><b>不走读缓存</b>——处罚状态必须实时，不能信任任何展示用缓存；查询前先执行一次
     * 「到期懒性检查」（封禁 / 禁言到期即落库解除），再重读实体组装快照，确保调用方看到的
     * 永远是「已过期即已解除」的一致视图。
     *
     * @throws com.stellarloft.common.api.BizException 20004 用户不存在
     */
    UserPunishmentSnapshot punishmentStatus(Long userId);

    /**
     * 批量查角色（治理运营轮次新增）：治理批量审核 / 批量处置的 O(1) 预检专用，
     * 一次返回多个用户的角色（id -> role）。
     *
     * <p>fail-closed 语义：不存在的用户 / 已注销用户（逻辑删除）不在结果 Map 中，
     * 调用方按「缺失 = 作者已注销」处理；不校验 status，与 {@link #roleOf(Long)} 口径一致。
     */
    Map<Long, String> rolesOf(Collection<Long> userIds);

    /**
     * 邮件域用户目录（mail-service 专用）：一次性返回发信所需的 username / email / nickname。
     *
     * <p>只过滤逻辑删除，<b>不</b>过滤 status —— 封禁 / 禁言用户仍需接收账号安全邮件
     * （封禁期间无法登录看站内信）。已注销 / 不存在统一抛 20004，由调用方转为
     * {@code Optional.empty()} 并走 {@code SKIPPED(USER_NOT_FOUND)}。
     *
     * @throws com.stellarloft.common.api.BizException 20004 用户不存在或已注销
     */
    MailUserProfile mailProfile(Long userId);

    /**
     * 用户搜索（content-service 迁入）：identity 是用户数据的所有者，
     * 搜索不得由内容域跨库直查。
     *
     * @param patterns      LIKE 模式列表（逐词 AND、词内 username/nickname OR），由内容域归一化后传入
     * @param excludeUserIds 双向拉黑过滤（可为空）
     */
    UserSearchPage searchUsers(List<String> patterns, String q, String prefix, String sort,
                               int offset, int limit, List<Long> excludeUserIds);

    /** 搜索联想（用户名 / 昵称），返回条数由 {@code limit} 限制 */
    List<UserSearchItem> suggestUsers(String q, String prefix, String pattern, int limit,
                                      List<Long> excludeUserIds);

    /** 投影全量回填游标（运维接口用）：按 id 升序导出未注销用户 */
    List<UserProfileSyncedEvent> projectionPage(long afterId, int limit);

    static void requireVerifiedEmail(User user) {
        if (user == null || !StringUtils.hasText(user.getEmail()) || user.getEmailVerifiedAt() == null) {
            throw new BizException(ErrorCode.EMAIL_NOT_VERIFIED, "请先绑定并验证邮箱");
        }
    }
}
