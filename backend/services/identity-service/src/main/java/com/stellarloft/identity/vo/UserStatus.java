package com.stellarloft.identity.vo;

import com.stellarloft.identity.entity.User;

/**
 * 用户状态常量（契约层）。
 *
 * <p>取值与 {@code User.STATUS_*} 逐字一致；实体字段保留同名常量并委托到本类。
 */
public final class UserStatus {

    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";
    public static final String BANNED = "BANNED";

    private UserStatus() {
    }
}
