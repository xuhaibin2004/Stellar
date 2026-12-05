package com.stellarloft.identity.event;

/**
 * 用户已注销（行已匿名化并逻辑删除）。
 *
 * <p>用显式快照而不是回查实体：账号行逻辑删除后 {@code selectById} 永远为空。
 */
public record UserProjectionDeletedEvent(Long userId, String username, String nickname) {
}
