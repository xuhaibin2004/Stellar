package com.stellarloft.governance.client;

import com.stellarloft.common.api.PageResult;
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
}
