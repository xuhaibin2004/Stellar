package com.stellarloft.notification.api;

import java.util.List;

/**
 * 申诉类型字面量（契约层）。
 *
 * <p>为什么在 common-api 再放一份：notification-service 需要判断「这条申诉是不是封禁申诉」
 * （封禁申诉走 I2 事务性邮件通道，其余走 I3 通知邮件），但它<b>不能依赖</b> governance 模块
 * 的 {@code AppealType}——那是服务模块内的领域常量。与 {@code MailCategoryRef} 同一先例：
 * 纯常量、零 import（{@code ApiPurityTest} 安全）。
 *
 * <p>取值必须与 governance 侧 {@code com.stellarloft.governance.domain.service.AppealType} 逐字一致。
 */
public final class AppealTypeRef {

    public static final String USER_BAN = "USER_BAN";

    public static final String USER_MUTE = "USER_MUTE";

    public static final String CONTENT_HIDE = "CONTENT_HIDE";

    public static final String CONTENT_REJECT = "CONTENT_REJECT";

    public static final String CONTENT_DELETE = "CONTENT_DELETE";

    public static final List<String> ALL = List.of(USER_BAN, USER_MUTE, CONTENT_HIDE, CONTENT_REJECT,
            CONTENT_DELETE);

    private AppealTypeRef() {
    }

    public static boolean isValid(String value) {
        // List.of(...) 是不可变集合，contains(null) 会抛 NPE，必须先行判空
        return value != null && ALL.contains(value);
    }

    /** 是否封禁申诉（决定邮件通道：I2 事务性 vs I3 通知邮件） */
    public static boolean isBanAppeal(String value) {
        return USER_BAN.equals(value);
    }

    /** 中文展示名（通知文案用；与 governance 侧 labelOf 保持一致） */
    public static String labelOf(String value) {
        if (value == null) {
            return "未知";
        }
        return switch (value) {
            case USER_BAN -> "账号封禁";
            case USER_MUTE -> "账号禁言";
            case CONTENT_HIDE -> "内容隐藏";
            case CONTENT_REJECT -> "内容驳回";
            case CONTENT_DELETE -> "内容删除";
            default -> "未知";
        };
    }
}
