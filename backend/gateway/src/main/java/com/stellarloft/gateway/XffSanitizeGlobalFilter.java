package com.stellarloft.gateway;

import org.springframework.cloud.gateway.config.GatewayProperties;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 网关转发头清洗：<b>先剥离</b>客户端自带的所有转发类请求头，<b>再写入</b>由可信代理链解析出的真实客户端地址。
 *
 * <p>为什么必须由网关做：业务服务读 {@code X-Forwarded-For} 首段（见 common-web 的 {@code IpUtils}），
 * 只要客户端能自带该头，就能靠每次换一个假 IP 绕过登录限流。网关只信任
 * {@code spring.cloud.gateway.server.webflux.trusted-proxies} 命中的 TCP 对端：
 * 对端可信时从右向左跳过可信代理跳，取第一个非可信 IP；对端不可信时完全忽略客户端 XFF。
 *
 * <p>Spring Cloud Gateway 4.3.5 在 {@code trusted-proxies} 未配置时会注册
 * {@code RemoveXForwardedHeadersFilter}，在 {@code NettyRoutingFilter} 转发前删除全部
 * {@code x-forwarded-*}。因此本过滤器必须在配置层保留 {@code trusted-proxies}，并且
 * {@code application.yml} 关闭内置 X-Forwarded 自动写头，避免重复追加或覆盖。
 *
 * <p>顺序必须是 {@link Ordered#HIGHEST_PRECEDENCE}：晚于任何可能读取这些头的过滤器，
 * 就等于让伪造值先被使用一次。
 */
@Component
public class XffSanitizeGlobalFilter implements GlobalFilter, Ordered {

    private static final String UNKNOWN = "unknown";
    private static final String X_FORWARDED_FOR = "X-Forwarded-For";
    private static final String X_FORWARDED_HOST = "X-Forwarded-Host";
    private static final String X_FORWARDED_PROTO = "X-Forwarded-Proto";
    private static final String X_FORWARDED_PORT = "X-Forwarded-Port";
    private static final String X_REAL_IP = "X-Real-IP";

    private static final int MAX_FORWARDED_HOPS = 20;
    /** 单段 token 的长度上限（含引号 / 方括号 / 空白）；超出必然不是合法 IP，直接跳过不分配字符串 */
    private static final int MAX_IP_TOKEN_LENGTH = 64;
    /**
     * 单次请求最多检查的 XFF 段数硬上限。
     *
     * <p>没有这个上限时，恶意客户端塞入几十万个逗号段就能让网关做几十万次
     * {@code split} / {@code normalizeIp}（其中 IPv6 分支还会走 {@code InetAddress.getByName}），
     * 属于廉价的 CPU 放大攻击。正常代理链远小于 10 跳，256 段足够。
     */
    private static final int MAX_SCANNED_SEGMENTS = 256;
    private static final int MAX_IP_LENGTH = 45;
    private static final int MAX_HOST_LENGTH = 253;

    private static final Pattern IPV4 = Pattern.compile(
            "^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");
    private static final Pattern IPV6_CHARS = Pattern.compile("^[0-9a-fA-F:.]+$");

    /** 除 X-Forwarded-* 之外还需要剥离的转发类请求头（统一小写比较） */
    private static final Set<String> STRIPPED_HEADERS = Set.of(
            "forwarded",
            "x-real-ip",
            "proxy-client-ip",
            "wl-proxy-client-ip",
            "client-ip",
            "true-client-ip",
            "cf-connecting-ip",
            "x-client-ip",
            "x-originating-ip",
            "x-remote-ip",
            "x-remote-addr"
    );

    private final Pattern trustedProxies;
    private final List<String> allowedHosts;

    public XffSanitizeGlobalFilter(GatewayProperties gatewayProperties,
                                   GatewayForwardedProperties forwardedProperties) {
        String regex = gatewayProperties == null ? null : gatewayProperties.getTrustedProxies();
        if (!StringUtils.hasText(regex)) {
            throw new IllegalStateException(
                    "spring.cloud.gateway.server.webflux.trusted-proxies must be configured");
        }
        String trimmed = regex.trim();
        if (".*".equals(trimmed) || "^.*$".equals(trimmed)) {
            throw new IllegalStateException(
                    "spring.cloud.gateway.server.webflux.trusted-proxies must not trust every peer");
        }
        this.trustedProxies = Pattern.compile(trimmed);
        List<String> hosts = forwardedProperties == null ? null : forwardedProperties.getAllowedHosts();
        this.allowedHosts = hosts == null ? List.of() : List.copyOf(hosts);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String peerIp = resolvePeerIp(request.getRemoteAddress());
        boolean trustedPeer = isTrusted(peerIp);
        String clientIp = trustedPeer ? resolveClientIp(request, peerIp) : peerIp;
        ParsedHost hostHeader = parseHost(request.getHeaders().getFirst(HttpHeaders.HOST));
        ParsedHost forwardedHost = resolveForwardedHost(request, trustedPeer, hostHeader);
        String proto = resolveProto(request, trustedPeer);
        String port = resolvePort(request, trustedPeer, proto, forwardedHost);

        ServerHttpRequest mutated = request.mutate()
                .headers(headers -> {
                    removeForwardingHeaders(headers);
                    headers.set(X_FORWARDED_FOR, clientIp);
                    if (!UNKNOWN.equals(clientIp)) {
                        headers.set(X_REAL_IP, clientIp);
                    }
                    if (forwardedHost != null) {
                        headers.set(X_FORWARDED_HOST, forwardedHost.display());
                    }
                    if (proto != null) {
                        headers.set(X_FORWARDED_PROTO, proto);
                    }
                    if (port != null) {
                        headers.set(X_FORWARDED_PORT, port);
                    }
                })
                .build();
        return chain.filter(exchange.mutate().request(mutated).build());
    }

    /**
     * 仅当 TCP 对端命中可信代理正则时才解析入站 XFF，并从右向左取第一个非可信跳。
     * 对端不可信时完全忽略客户端提供的 XFF，避免伪造首段影响限流键。
     *
     * <p>解析方向与资源边界：XFF 是「客户端, 代理1, 代理2 …」的追加顺序，越靠右越接近本网关、
     * 也越可信，因此<b>从最后一个 header 的最后一个逗号段开始反向扫描</b>，而不是先
     * {@code split(",")} 收集全量再回看：
     * <ul>
     *   <li>遇到第一个非可信有效跳立即短路返回（正常请求只需解析 1–2 段）；</li>
     *   <li>最多解析 {@value #MAX_FORWARDED_HOPS} 个有效跳，超出窗口后不再解析，直接返回窗口内最左的有效跳
     *       （与「全可信时取最左跳」的语义一致）；</li>
     *   <li>最多检查 {@value #MAX_SCANNED_SEGMENTS} 段（含非法段），防止超长 header 触发
     *       无界的字符串切分与正则/InetAddress 解析。</li>
     * </ul>
     * 任一上限触发时返回的都是「已确认可信」的跳或 TCP 对端，绝不会把未校验的伪造值写进转发头。
     */
    private String resolveClientIp(ServerHttpRequest request, String peerIp) {
        List<String> headerValues = request.getHeaders().get(X_FORWARDED_FOR);
        if (headerValues == null || headerValues.isEmpty()) {
            return peerIp;
        }
        int parsedHops = 0;
        int scannedSegments = 0;
        // 窗口内最左（最早）的有效跳：当 20 跳全为可信代理时作为兜底返回
        String windowEdge = null;
        for (int h = headerValues.size() - 1; h >= 0; h--) {
            String headerValue = headerValues.get(h);
            if (!StringUtils.hasText(headerValue)) {
                continue;
            }
            int end = headerValue.length();
            while (end > 0) {
                int comma = headerValue.lastIndexOf(',', end - 1);
                int start = comma + 1;
                int length = end - start;
                end = comma;
                if (length == 0) {
                    continue;
                }
                if (++scannedSegments > MAX_SCANNED_SEGMENTS) {
                    // 段数超限：只可能是恶意构造，返回已确认可信的跳（windowEdge 可能为 null）
                    return windowEdge == null ? peerIp : windowEdge;
                }
                if (length > MAX_IP_TOKEN_LENGTH) {
                    // 超长段必然不是合法 IP，跳过且不为它分配子串
                    continue;
                }
                String ip = normalizeIp(headerValue.substring(start, start + length));
                if (ip == null) {
                    continue;
                }
                if (parsedHops >= MAX_FORWARDED_HOPS) {
                    // 已看满 20 个有效跳，windowEdge 就是窗口最左跳
                    return windowEdge;
                }
                parsedHops++;
                if (!isTrusted(ip)) {
                    // 从右往左第一个非可信跳即真实客户端，立即短路
                    return ip;
                }
                windowEdge = ip;
            }
        }
        return windowEdge == null ? peerIp : windowEdge;
    }

    private ParsedHost resolveForwardedHost(ServerHttpRequest request,
                                            boolean trustedPeer,
                                            ParsedHost hostHeader) {
        if (trustedPeer) {
            ParsedHost upstream = parseHost(request.getHeaders().getFirst(X_FORWARDED_HOST));
            if (upstream != null && isAllowedHost(upstream.host())) {
                return upstream;
            }
        }
        return hostHeader != null && isAllowedHost(hostHeader.host()) ? hostHeader : null;
    }

    private String resolveProto(ServerHttpRequest request, boolean trustedPeer) {
        if (trustedPeer) {
            String forwarded = firstToken(request.getHeaders().getFirst(X_FORWARDED_PROTO));
            if ("http".equalsIgnoreCase(forwarded) || "https".equalsIgnoreCase(forwarded)) {
                return forwarded.toLowerCase(Locale.ROOT);
            }
        }
        String scheme = request.getURI().getScheme();
        if (scheme == null) {
            return null;
        }
        return switch (scheme.toLowerCase(Locale.ROOT)) {
            case "http", "ws" -> "http";
            case "https", "wss" -> "https";
            default -> null;
        };
    }

    private String resolvePort(ServerHttpRequest request,
                               boolean trustedPeer,
                               String proto,
                               ParsedHost forwardedHost) {
        if (trustedPeer) {
            Integer forwarded = parsePort(firstToken(request.getHeaders().getFirst(X_FORWARDED_PORT)));
            if (forwarded != null) {
                return forwarded.toString();
            }
        }
        if (forwardedHost != null && forwardedHost.port() != null) {
            return forwardedHost.port().toString();
        }
        if ("https".equals(proto)) {
            return "443";
        }
        if ("http".equals(proto)) {
            return "80";
        }
        return null;
    }

    private boolean isTrusted(String ip) {
        return ip != null && !UNKNOWN.equals(ip) && trustedProxies.matcher(ip).matches();
    }

    private boolean isAllowedHost(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        for (String allowed : allowedHosts) {
            if (!StringUtils.hasText(allowed)) {
                continue;
            }
            String pattern = canonicalHost(allowed);
            if (pattern.startsWith("*.")) {
                String suffix = pattern.substring(1);
                if (host.length() > suffix.length() && host.endsWith(suffix)) {
                    return true;
                }
            } else if (host.equals(pattern)) {
                return true;
            }
        }
        return false;
    }

    private static void removeForwardingHeaders(HttpHeaders headers) {
        List<String> toRemove = headers.keySet().stream()
                .filter(name -> {
                    String lower = name.toLowerCase(Locale.ROOT);
                    return lower.startsWith("x-forwarded-") || STRIPPED_HEADERS.contains(lower);
                })
                .toList();
        toRemove.forEach(headers::remove);
    }

    /** 取不到对端地址时写 unknown，让下游走 getRemoteAddr() 兜底而不是拿到 null */
    private static String resolvePeerIp(InetSocketAddress remote) {
        if (remote == null) {
            return UNKNOWN;
        }
        if (remote.getAddress() != null) {
            String ip = normalizeIp(remote.getAddress().getHostAddress());
            if (ip != null) {
                return ip;
            }
        }
        String ip = normalizeIp(remote.getHostString());
        return ip == null ? UNKNOWN : ip;
    }

    /**
     * 规范化 IP：去引号/方括号/zone，IPv4-mapped IPv6 统一转为 IPv4；
     * 非法字面量返回 null。IPv6 必须包含冒号，避免把域名交给 InetAddress 做 DNS。
     */
    private static String normalizeIp(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String candidate = value.trim();
        if (candidate.length() >= 2 && candidate.startsWith("\"") && candidate.endsWith("\"")) {
            candidate = candidate.substring(1, candidate.length() - 1).trim();
        }
        if (candidate.startsWith("[")) {
            int end = candidate.indexOf(']');
            if (end < 0 || end != candidate.length() - 1) {
                return null;
            }
            candidate = candidate.substring(1, end);
        }
        int zone = candidate.indexOf('%');
        if (zone > 0) {
            candidate = candidate.substring(0, zone);
        }
        if (candidate.length() < 2 || candidate.length() > MAX_IP_LENGTH) {
            return null;
        }
        if (IPV4.matcher(candidate).matches()) {
            return candidate;
        }
        if (!candidate.contains(":") || !IPV6_CHARS.matcher(candidate).matches()) {
            return null;
        }
        try {
            return InetAddress.getByName(candidate).getHostAddress();
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /**
     * 解析 host[:port]；拒绝 userinfo、path、query、fragment 与非法端口。
     * 多个 X-Forwarded-Host 值时只取第一个，避免下游看到歧义值。
     */
    private static ParsedHost parseHost(String rawHost) {
        if (!StringUtils.hasText(rawHost)) {
            return null;
        }
        String value = rawHost.trim();
        int comma = value.indexOf(',');
        if (comma >= 0) {
            value = value.substring(0, comma).trim();
        }
        if (value.isEmpty() || value.length() > 255) {
            return null;
        }
        try {
            URI uri = new URI("http://" + value);
            if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                return null;
            }
            String path = uri.getRawPath();
            if (path != null && !path.isEmpty()) {
                return null;
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return null;
            }
            int port = uri.getPort();
            if (port == 0 || port > 65535) {
                return null;
            }
            String canonical = canonicalHost(host);
            if (canonical.isEmpty() || canonical.length() > MAX_HOST_LENGTH) {
                return null;
            }
            String display = host.startsWith("[") ? "[" + canonical + "]" : canonical;
            if (port > 0) {
                display = display + ":" + port;
            }
            return new ParsedHost(canonical, display, port > 0 ? port : null);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static String canonicalHost(String host) {
        String candidate = host.trim();
        if (candidate.startsWith("[") && candidate.endsWith("]")) {
            candidate = candidate.substring(1, candidate.length() - 1);
        }
        candidate = candidate.toLowerCase(Locale.ROOT);
        if (candidate.endsWith(".")) {
            candidate = candidate.substring(0, candidate.length() - 1);
        }
        return candidate;
    }

    private static String firstToken(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        int comma = value.indexOf(',');
        String token = comma >= 0 ? value.substring(0, comma) : value;
        token = token.trim();
        return token.isEmpty() ? null : token;
    }

    private static Integer parsePort(String value) {
        if (!StringUtils.hasText(value) || value.length() > 5 || !value.matches("\\d{1,5}")) {
            return null;
        }
        int port = Integer.parseInt(value);
        return port >= 1 && port <= 65535 ? port : null;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    private record ParsedHost(String host, String display, Integer port) {
    }
}
