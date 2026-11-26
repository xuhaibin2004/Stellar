package com.stellarloft.common.util;

/**
 * 共享邮箱脱敏工具（保留首字符与域名，用于退订页、账号安全提示与抑制管理页）。
 *
 * <p>位于 {@code common-core}，供身份服务（账号换绑 / 找回 / 注销）与邮件服务
 * （抑制列表 / 退订 / 邮件模板）共同单源复用。
 */
public final class MailMask {

    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return "";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            // 不是合法邮箱形态：整体隐藏，不要把原值回显
            return "***";
        }
        String local = email.substring(0, at);
        String masked = local.length() <= 1 ? "*" : local.charAt(0) + "***";
        return masked + email.substring(at);
    }

    private MailMask() {
    }
}
