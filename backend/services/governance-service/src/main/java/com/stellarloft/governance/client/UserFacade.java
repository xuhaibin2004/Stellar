package com.stellarloft.governance.client;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.UserBrief;

import java.util.Collection;
import java.util.Map;

/**
 * 治理服务对身份服务的只读/处置契约。
 *
 * <p>迁移期本地声明，后续由 Feign 客户端实现；DTO 已上移 common-api。
 */
public interface UserFacade {

    /**
     * 批量取作者摘要：仅用于列表 / 详情展示，远端失败时降级为空 Map（fail-open）。
     *
     * <p>禁止用于权限判断：缓存可能只返回命中的条目，远端故障也可能表现为“用户不存在”。
     * 授权场景必须使用 {@link #requireActiveUser(Long)} 或 {@link #roleOf(Long)}。
     */
    Map<Long, UserBrief> findBriefs(Collection<Long> ids);

    /** 实时校验用户存在且 status=ACTIVE；失败上抛，不走读缓存 */
    UserBrief requireActiveUser(Long userId);

    PageResult<AdminUserItem> adminPage(String keyword, String status, int page, int pageSize);

    AdminUserItem ban(Long operatorId, Long targetId, Integer days, String reason);

    AdminUserItem unban(Long operatorId, Long targetId);

    AdminUserItem mute(Long operatorId, Long targetId, int days, String reason);

    AdminUserItem unmute(Long operatorId, Long targetId);

    /** 实时查询用户角色；用户不存在抛 20004，远端失败上抛，不走读缓存 */
    String roleOf(Long userId);

    /**
     * 批量查角色（治理运营轮次新增）：批量审核 / 批量处置预检专用。
     * fail-closed：用户不存在 / 已注销的 id 不在结果中；远端失败直接上抛，绝不降级空 Map；
     * 不走缓存（角色必须实时）。禁止用 fail-open 的 findBriefs 做权限判断。
     */
    Map<Long, String> rolesOf(Collection<Long> userIds);

    /**
     * 角色升降（仅 ADMIN）：合法取值与升降规则在 identity 侧校验，远端失败上抛。
     *
     * @return 变更后的用户条目
     */
    AdminUserItem updateRole(Long operatorId, Long targetId, String role);

    /**
     * 停用账号（仅 ADMIN）：DISABLED 保留数据仅禁止登录，远端失败上抛。
     *
     * @return 变更后的用户条目
     */
    AdminUserItem disableUser(Long operatorId, Long targetId, String reason);

    /**
     * 启用账号（仅 ADMIN）：DISABLED → ACTIVE（BANNED 不可走此路径，409 由 identity 侧返回），远端失败上抛。
     *
     * @return 变更后的用户条目
     */
    AdminUserItem enableUser(Long operatorId, Long targetId);

    /**
     * 管理员人工调分（仅 ADMIN）：名义值按声望 0 下限截断为实际值，远端失败上抛。
     *
     * @return 名义值 / 实际值 / 调整后声望与等级
     */
    AdminReputationAdjustResponse adjustReputationByAdmin(Long operatorId, Long targetId, int delta, String reason);

    /**
     * 申诉系统：无登录态封禁凭证核验（{@code USER_BAN} 申诉入口 {@code POST /api/appeals/ban} 用）。
     * 与 identity 的 {@code AuthService.login} 同口径安全要求（三维度限流 + 哑哈希防计时侧信道 + 统一
     * {@code BAD_CREDENTIALS}），验证通过且确为 BANNED 时返回快照；不签发任何 JWT。<b>直连，不走缓存。</b>
     *
     * @throws com.stellarloft.common.api.BizException 账号/密码错误 10002；限流 429/30002；
     *         账号未封禁或已到期自动解封 409/20005
     */
    BannedAccountSnapshot verifyBannedCredentials(BannedAccountVerifyRequest request);

    /**
     * 申诉系统：审批 {@code USER_BAN} / {@code USER_MUTE} 申诉时实时核对目标用户当下处罚态。
     * <b>直连，不走缓存</b>——处罚状态必须实时，不能信任任何展示用缓存。
     */
    UserPunishmentSnapshot punishmentStatus(Long userId);
}
