package com.stellarloft.identity.domain.service;

/** 设备列表的 IP 脱敏：IPv4 保留前三段；IPv6 保留前四组；null / 空 / unknown 返回 null。 */
public final class IpMask {

    private IpMask() {
    }

    public static String mask(String ip) {
        if (ip == null || ip.isBlank() || "unknown".equalsIgnoreCase(ip)) {
            return null;
        }
        String value = ip.trim();
        if (value.contains(":")) {
            // 跳过压缩写法里的空组；不足 4 组时整体打码，避免拼出 ":::"
            String[] parts = value.split(":", -1);
            StringBuilder masked = new StringBuilder();
            int kept = 0;
            for (String part : parts) {
                if (part.isEmpty()) {
                    continue;
                }
                if (kept == 4) {
                    break;
                }
                if (kept > 0) {
                    masked.append(':');
                }
                masked.append(part);
                kept++;
            }
            return kept >= 4 ? masked + ":*" : "*";
        }
        String[] parts = value.split("\\.");
        if (parts.length == 4) {
            return parts[0] + "." + parts[1] + "." + parts[2] + ".*";
        }
        return "*";
    }
}