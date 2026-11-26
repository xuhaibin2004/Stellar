package com.stellarloft.identity.domain.service;

import java.util.Locale;

/** 从 User-Agent 生成「Chrome · Windows」这类短标签；无法识别返回「未知设备」。 */
public final class DeviceLabels {

    private DeviceLabels() {
    }

    public static String of(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return "未知设备";
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        String browser = browserOf(ua);
        String os = osOf(ua);
        if (browser == null && os == null) {
            return "未知设备";
        }
        if (browser == null) {
            return os;
        }
        if (os == null) {
            return browser;
        }
        return browser + " · " + os;
    }

    private static String browserOf(String ua) {
        if (ua.contains("edg/")) return "Edge";
        if (ua.contains("chrome/") || ua.contains("crios/")) return "Chrome";
        if (ua.contains("firefox/") || ua.contains("fxios/")) return "Firefox";
        if (ua.contains("safari/") && !ua.contains("chrome/")) return "Safari";
        if (ua.contains("curl/")) return "curl";
        if (ua.contains("postmanruntime/")) return "Postman";
        if (ua.contains("okhttp/")) return "okhttp";
        if (ua.contains("python-requests/")) return "python-requests";
        return null;
    }

    private static String osOf(String ua) {
        if (ua.contains("windows")) return "Windows";
        if (ua.contains("android")) return "Android";
        if (ua.contains("iphone") || ua.contains("ipad")) return "iOS";
        if (ua.contains("mac os x") || ua.contains("macintosh")) return "macOS";
        if (ua.contains("linux")) return "Linux";
        return null;
    }
}
