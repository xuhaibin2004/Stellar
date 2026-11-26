package com.stellarloft.identity.api;

/**
 * 用户的最小治理摘要（举报目标校验用）。
 *
 * <p>只暴露 id / 昵称 / 角色 / 状态：举报快照要写昵称，版主要按角色判断能否处置，
 * 但绝不带出 email / phone / passwordHash 等隐私字段。
 */
public record UserRef(Long id, String nickname, String role, String status) {
}