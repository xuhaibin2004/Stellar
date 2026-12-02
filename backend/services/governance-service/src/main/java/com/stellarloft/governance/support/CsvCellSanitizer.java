package com.stellarloft.governance.support;

/**
 * CSV 公式注入消毒（纯函数）。
 *
 * <p>Excel / WPS 会把以 {@code = + - @} 开头（或以 {@code \t \r} 前缀）的单元格当公式执行或
 * 控制解析——即使外面套了双引号（{@code "=1+1"} 仍会被执行）。日志的 detail / error 来自
 * 用户可控内容（举报理由、封禁原因等），导出前必须先补单引号前缀，再做 RFC-4180 转义。
 */
public final class CsvCellSanitizer {

    private CsvCellSanitizer() {
    }

    /**
     * 消毒单个单元格：先判公式触发字符，命中则值前拼 {@code '}；随后按 RFC-4180 处理——
     * 含逗号 / 双引号 / 换行 / 回车时整格加双引号，内部双引号翻倍。
     *
     * <p>触发判定有两层：① 原始首字符本身（{@code \t} / {@code \r} 前缀也是触发字符，
     * 不能被「去空白」步骤吃掉）；② 去前导空白后的首字符（{@code "  =1+1"} 与 {@code "=1+1"} 同样危险）。
     */
    public static String escape(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String value = raw;
        if (isFormulaTrigger(value.charAt(0))) {
            value = "'" + value;
        } else {
            int i = 0;
            while (i < value.length() && Character.isWhitespace(value.charAt(i))) {
                i++;
            }
            if (i > 0 && i < value.length() && isFormulaTrigger(value.charAt(i))) {
                value = "'" + value;
            }
        }
        return rfc4180(value);
    }

    private static boolean isFormulaTrigger(char c) {
        return c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r';
    }

    private static String rfc4180(String value) {
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0
                && value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }
}
