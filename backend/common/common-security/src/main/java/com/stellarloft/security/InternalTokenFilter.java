package com.stellarloft.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 服务间内部接口共享令牌校验过滤器（只拦截 {@code /internal/**}）：
 * 校验请求头 {@code X-Internal-Token} 是否与配置一致，缺省或不匹配一律 fail-closed 返回 401 / 10003。
 *
 * <p>使用 {@link MessageDigest#isEqual} 常量时间比对，避免按字节提前返回泄漏令牌前缀。
 */
public class InternalTokenFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-Internal-Token";
    private static final String INTERNAL_PREFIX = "/internal/";

    private final Supplier<String> expectedTokenSupplier;
    private final ObjectMapper objectMapper;

    public InternalTokenFilter(String expectedToken, ObjectMapper objectMapper) {
        this(() -> expectedToken, objectMapper);
    }

    public InternalTokenFilter(Supplier<String> expectedTokenSupplier, ObjectMapper objectMapper) {
        this.expectedTokenSupplier = Objects.requireNonNull(expectedTokenSupplier, "expectedTokenSupplier");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || (!uri.startsWith(INTERNAL_PREFIX) && !"/internal".equals(uri));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String expected = expectedTokenSupplier.get();
        String actual = request.getHeader(HEADER_NAME);
        if (!StringUtils.hasText(expected) || !StringUtils.hasText(actual) || !constantTimeEquals(expected, actual)) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.fail(ErrorCode.UNAUTHORIZED)));
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
