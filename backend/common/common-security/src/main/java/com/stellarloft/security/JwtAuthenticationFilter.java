package com.stellarloft.security;

import com.stellarloft.security.revocation.TokenRevocationStore;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Date;
import java.util.List;

/**
 * JWT 认证过滤器：从 Authorization: Bearer &lt;token&gt; 解析并恢复登录态。
 * 无效/过期/已吊销的 token 不在此处直接报错，而是按“未认证”继续过滤链，
 * 由 SecurityConfig 的 AuthenticationEntryPoint 统一返回 401 JSON。
 *
 * <p>吊销检查在签名校验之后、写入 SecurityContext 之前：签名有效但已登出（jti 黑名单）
 * 或签发时间早于该用户最近一次全量吊销（min_iat）的 token 一律视为未认证。
 */
@Slf4j
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider jwtTokenProvider;
    private final TokenRevocationStore revocationStore;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            try {
                Claims claims = jwtTokenProvider.parseAccessToken(token);
                Long userId = Long.valueOf(claims.getSubject());
                if (isRevoked(claims, userId)) {
                    log.debug("JWT 已吊销，按未认证处理: userId={}", userId);
                } else {
                    AuthPrincipal principal = new AuthPrincipal(userId, claims.get("role", String.class));
                    UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                            principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + principal.role())));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                }
            } catch (JwtException | IllegalArgumentException e) {
                log.debug("JWT 校验失败，按未认证处理: {}", e.getMessage());
            }
        }
        filterChain.doFilter(request, response);
    }

    /** 单令牌黑名单（登出）+ 会话黑名单（单设备下线）+ 用户级最小签发时间（改密 / 强制下线 / 注销） */
    private boolean isRevoked(Claims claims, Long userId) {
        String jti = claims.getId();
        if (jti != null && revocationStore.isBlacklisted(jti)) {
            return true;
        }
        String sessionId = claims.get("sid", String.class);
        if (sessionId != null && revocationStore.isSessionRevoked(sessionId)) {
            return true;
        }
        Date issuedAt = claims.getIssuedAt();
        // 老 token 没有 jti / iat 时无法判定，按未吊销放行（仍受 exp 约束）
        return issuedAt != null && revocationStore.isIssuedBeforeRevocation(userId, issuedAt.toInstant());
    }
}
