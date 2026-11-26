package com.stellarloft.identity.event;

/**
 * 用户全部会话被吊销：封禁、强制下线、改密、注销、强制 2FA 等。
 *
 * <p>由 {@code UserTokenServiceImpl.revokeAllByUserId} 在事务内发布，
 * notification 侧在提交后异步关闭该用户的 SSE 连接。
 */
public record UserSessionsRevokedEvent(Long userId, String reason) {
}
