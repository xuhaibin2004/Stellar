package com.stellarloft.security;

/**
 * 认证成功后的当前用户主体（直接来自 JWT claims，避免每请求查库）。
 * 业务上需要完整用户信息时，通过用户模块 Service 按 userId 查询。
 */
public record AuthPrincipal(Long userId, String role) {
}
