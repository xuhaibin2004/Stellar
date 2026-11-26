package com.stellarloft.identity.api;

/**
 * 用户角色常量（契约层）。
 *
 * <p>取值与 {@code User.ROLE_*} 逐字一致；实体字段保留同名常量并委托到本类，
 * 避免 275 处既有引用（含前端契约测试）被迫改写。
 *
 * <p>跨候选服务判断「版主只能处置普通用户的内容」时必须用本类，不得 import 实体。
 */
public final class UserRole {

    public static final String USER = "USER";
    public static final String MODERATOR = "MODERATOR";
    public static final String ADMIN = "ADMIN";

    private UserRole() {
    }
}
