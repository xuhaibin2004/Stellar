package com.stellarloft.identity.event;

import com.stellarloft.identity.entity.User;

/**
 * 用户可见性字段已变更（创建 / 昵称 / 头像 / 角色 / 封禁 / 解封 / 停用 / 启用）。
 *
 * <p>由 {@code UserProjectionListener} 同步转成 Outbox 事件；同步监听器运行在发布方事务内，
 * 因此投影事件与用户行同提交、同回滚。
 */
public record UserProjectionChangedEvent(User user) {
}
