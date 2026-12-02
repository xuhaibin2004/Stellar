package com.stellarloft.governance.service;

import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;

/**
 * 用户处罚编排：状态机与角色校验在 user 模块（数据归属），
 * 这里只负责审计与通知事件，保证「处罚 + 日志」同一事务。
 */
public interface PunishmentService {

    /** 封禁：days=null 永久，1-3650 限期；同时清空禁言 */
    AdminUserItem ban(Long operatorId, Long targetId, Integer days, String reason);

    /** 解封（幂等） */
    AdminUserItem unban(Long operatorId, Long targetId);

    /** 禁言：days 1-365 */
    AdminUserItem mute(Long operatorId, Long targetId, int days, String reason);

    /** 解除禁言（幂等） */
    AdminUserItem unmute(Long operatorId, Long targetId);

    /** 角色升降（仅 ADMIN）：合法取值与升降规则在 user 模块，这里只负责审计 */
    AdminUserItem changeRole(Long operatorId, Long targetId, String role, String reason);

    /** 停用账号（仅 ADMIN）：DISABLED 保留数据仅禁止登录 */
    AdminUserItem disableUser(Long operatorId, Long targetId, String reason);

    /** 启用账号（仅 ADMIN）：DISABLED → ACTIVE，不影响 BANNED */
    AdminUserItem enableUser(Long operatorId, Long targetId);

    /** 人工调分（仅 ADMIN）：返回名义值与 0 下限截断后的实际值 */
    AdminReputationAdjustResponse adjustReputation(Long operatorId, Long targetId, int delta, String reason);
}