package com.stellarloft.governance.service;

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
}