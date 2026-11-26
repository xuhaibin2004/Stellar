package com.stellarloft.common.util;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;

/**
 * 客户端 IP 解析工具。
 *
 * <p><b>信任模型</b>：XFF 可信的前提是「网关是唯一入口，且由网关的 XFF 清洗过滤器剥离客户端自带值、
 * 再写入真实对端地址」。直连业务服务（绕过网关）时 XFF 可以被任意伪造，此时本工具退化为
 * 「取一个形态合法的值」，不具备防伪造能力——这是部署约束，不是代码可以自行判断的。
 *
 * <p>解析顺序：<b>XFF 中第一个合法 IP 字面量</b>（最多 20 段）→ {@code X-Real-IP}
 * → {@code getRemoteAddr()}。网关清洗后 XFF 首段就是真实客户端；跳过非法段是为了容忍
 * 「unknown」或中间层追加的垃圾值。校验形态的意义是把「塞了一段垃圾/域名/超长串」的请求
 * 挡在限流键之外，避免用它污染计数桶或撑爆 Redis 键。
 */
public final class IpUtils {

    /** 未知来源的统一占位，调用方按普通值处理即可（不要当成 null） */
    public static final String UNKNOWN = "unknown";

    /** IPv4 字面量：0-255 四段 */
    private static final String IPV4 = "^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$";

    /** IPv6 字面量：只校验字符集与结构，不做全量语法推导（够用来挡垃圾；允许 IPv4-mapped 的点分后缀） */
    private static final String IPV6 = "^[0-9a-fA-F:.]{2,45}$";

    private static final String IPV6_HINT = ".*:.*";

    private IpUtils() {
    }

    /**
     * 取客户端真实 IP：XFF 首个合法字面量 → X-Real-IP → 直连地址 → {@link #UNKNOWN}。
     */
    public static String getClientIp(HttpServletRequest request) {
        String ip = getClientIpOrNull(request);
        return ip == null ? UNKNOWN : ip;
    }

    /**
     * 同上，但「拿不到任何可信值」时返回 {@code null}，供需要区分「未知」的调用方使用。
     */
    public static String getClientIpOrNull(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            // 网关保证首段是真实客户端；跳过非法段可容忍 unknown 或中间层追加的垃圾值
            String[] segments = forwarded.split(",");
            int checked = 0;
            for (String segment : segments) {
                if (++checked > 20) {
                    break;
                }
                String candidate = segment.trim();
                if (isIpLiteral(candidate)) {
                    return candidate;
                }
            }
        }
        String realIp = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp)) {
            String candidate = realIp.trim();
            if (isIpLiteral(candidate)) {
                return candidate;
            }
        }
        String remote = request.getRemoteAddr();
        return isIpLiteral(remote) ? remote.trim() : null;
    }

    /** 是否是合法 IP 字面量（IPv4 或 IPv6 形态）；null / 空白 / 域名 / 超长串都返回 false */
    public static boolean isIpLiteral(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String candidate = value.trim();
        if (candidate.length() > 45) {
            return false;
        }
        if (candidate.matches(IPV4)) {
            return true;
        }
        // IPv6 必须含冒号，且只允许十六进制与冒号
        return candidate.matches(IPV6_HINT) && candidate.matches(IPV6);
    }
}
