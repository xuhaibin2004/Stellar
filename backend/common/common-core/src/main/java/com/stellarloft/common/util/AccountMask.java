package com.stellarloft.common.util;

/**
 * 账号脱敏工具：把「用户名 / 邮箱 / 手机号」压成不可还原的展示形态。
 *
 * <p>用途是登录审计等「需要按账号排查、但绝不能落明文」的场景。三类账号分别处理：
 * <ul>
 *   <li>含 {@code @} → 交给 {@link MailMask}（保留首字符与域名，如 {@code a***@example.com}）</li>
 *   <li>11 位纯数字 → 保留前 3 后 4（如 {@code 138****5678}）</li>
 *   <li>其余按用户名 → 保留前 2 字符（如 {@code st***}）</li>
 * </ul>
 *
 * <p>纯 JDK，无框架依赖，位于 common-core。
 */
public final class AccountMask {

    /** 手机号：保留前 3 后 4，中间固定 4 个星号 */
    private static final int PHONE_PREFIX = 3;
    private static final int PHONE_SUFFIX = 4;
    /** 用户名：保留前 2 字符 */
    private static final int USERNAME_PREFIX = 2;

    /**
     * 脱敏账号。
     *
     * @return 永远不含原文的展示串；入参为空时返回空串
     */
    public static String mask(String account) {
        if (account == null || account.isBlank()) {
            return "";
        }
        String value = account.trim();
        if (value.indexOf('@') > 0) {
            return MailMask.maskEmail(value);
        }
        if (value.matches("\\d{11}")) {
            return value.substring(0, PHONE_PREFIX) + "****"
                    + value.substring(value.length() - PHONE_SUFFIX);
        }
        if (value.length() <= USERNAME_PREFIX) {
            // 太短的用户名整体隐藏：留 1-2 个字符等于把原值交出去
            return "***";
        }
        return value.substring(0, USERNAME_PREFIX) + "***";
    }

    private AccountMask() {
    }
}
