package com.stellarloft.identity.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.config.GitHubOAuthConfiguration;
import com.stellarloft.identity.config.GitHubOAuthProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 基于 Spring 6 {@link RestClient} 的 GitHub OAuth 2.0 客户端实现。
 *
 * <p>保密纪律：绝不打印 {@code code}、{@code client_secret}、{@code access_token}、{@code code_verifier}
 * 或完整邮箱；access_token 仅在方法栈内短暂存活，不落库、不进缓存。
 */
@Slf4j
@Component
public class RestClientGitHubOAuthClient implements GitHubOAuthClient {

    private static final String GITHUB_ACCEPT = "application/vnd.github+json";
    private static final String GITHUB_API_VERSION = "2022-11-28";
    private static final String USER_AGENT = "StellarLoft-Identity";
    private static final int MAX_EMAIL_LEN = 128;

    /** GitHub 授权码本身的客户端错误码（返回 401/10009，而非 502） */
    private static final Set<String> AUTH_FAILED_ERRORS = Set.of(
            "bad_verification_code",
            "expired_token",
            "access_denied");

    private final RestClient restClient;
    private final GitHubOAuthProperties properties;

    public RestClientGitHubOAuthClient(
            @Qualifier(GitHubOAuthConfiguration.GITHUB_REST_CLIENT_BEAN) RestClient restClient,
            GitHubOAuthProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    @Override
    public GitHubUserProfile fetchUserProfile(String code, String redirectUri, String codeVerifier) {
        String accessToken = exchangeAccessToken(code, redirectUri, codeVerifier);
        GitHubUserResponse user = fetchUser(accessToken);
        String verifiedEmail = fetchVerifiedEmail(accessToken);
        return new GitHubUserProfile(
                String.valueOf(user.id()),
                user.login().trim(),
                user.name(),
                user.avatarUrl(),
                user.bio(),
                verifiedEmail);
    }

    private String exchangeAccessToken(String code, String redirectUri, String codeVerifier) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.getClientId());
        form.add("client_secret", properties.getClientSecret());
        form.add("code", code);
        form.add("redirect_uri", redirectUri);
        if (StringUtils.hasText(codeVerifier)) {
            form.add("code_verifier", codeVerifier);
        }

        GitHubTokenResponse response;
        try {
            response = restClient.post()
                    .uri(properties.getTokenUri())
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .header(HttpHeaders.USER_AGENT, USER_AGENT)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(GitHubTokenResponse.class);
        } catch (RestClientResponseException e) {
            log.warn("GitHub 换取令牌返回异常状态: status={}", e.getStatusCode().value());
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        } catch (RestClientException e) {
            log.warn("GitHub 换取令牌请求失败: err={}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        }

        if (response == null) {
            log.warn("GitHub 换取令牌响应为空");
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        }
        if (StringUtils.hasText(response.error())) {
            String errCode = response.error().trim().toLowerCase(Locale.ROOT);
            log.warn("GitHub 换取令牌被拒: error={}", errCode);
            if (AUTH_FAILED_ERRORS.contains(errCode)) {
                throw new BizException(ErrorCode.OAUTH_AUTH_FAILED, "GitHub 授权码无效或已过期，请重新登录");
            }
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        }
        if (!StringUtils.hasText(response.accessToken())) {
            log.warn("GitHub 换取令牌缺少 access_token");
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        }
        return response.accessToken();
    }

    private GitHubUserResponse fetchUser(String accessToken) {
        GitHubUserResponse user;
        try {
            user = restClient.get()
                    .uri(trimTrailingSlash(properties.getApiBaseUri()) + "/user")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .header(HttpHeaders.ACCEPT, GITHUB_ACCEPT)
                    .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                    .header(HttpHeaders.USER_AGENT, USER_AGENT)
                    .retrieve()
                    .body(GitHubUserResponse.class);
        } catch (RestClientResponseException e) {
            log.warn("GitHub /user 返回异常状态: status={}", e.getStatusCode().value());
            if (e.getStatusCode().value() == HttpStatus.UNAUTHORIZED.value()) {
                throw new BizException(ErrorCode.OAUTH_AUTH_FAILED);
            }
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        } catch (RestClientException e) {
            log.warn("GitHub /user 请求失败: err={}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        }

        if (user == null || user.id() == null || !StringUtils.hasText(user.login())) {
            log.warn("GitHub /user 响应缺少必填标识字段");
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        }
        return user;
    }

    /**
     * 拉取 GitHub 邮箱列表并筛选可用的已验证邮箱：
     * <ul>
     *   <li>仅接受 {@code verified == true} 且非 {@code *.noreply.github.com} 的可投递邮箱；</li>
     *   <li>优先 {@code primary == true}，其次首个可用已验证邮箱；</li>
     *   <li>若应用未授予邮箱权限（403 / 404）优雅降级返回 null；5xx / 超时则向上报错避免绕过邮箱冲突校验。</li>
     * </ul>
     */
    private String fetchVerifiedEmail(String accessToken) {
        List<GitHubEmailResponse> emails;
        try {
            emails = restClient.get()
                    .uri(trimTrailingSlash(properties.getApiBaseUri()) + "/user/emails")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .header(HttpHeaders.ACCEPT, GITHUB_ACCEPT)
                    .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                    .header(HttpHeaders.USER_AGENT, USER_AGENT)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
        } catch (HttpClientErrorException e) {
            int status = e.getStatusCode().value();
            if (status == HttpStatus.FORBIDDEN.value() || status == HttpStatus.NOT_FOUND.value()) {
                log.info("GitHub /user/emails 未授权或不可读（status={}），跳过邮箱同步", status);
                return null;
            }
            log.warn("GitHub /user/emails 返回客户端异常: status={}", status);
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        } catch (RestClientResponseException e) {
            log.warn("GitHub /user/emails 返回服务端异常: status={}", e.getStatusCode().value());
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        } catch (RestClientException e) {
            log.warn("GitHub /user/emails 请求失败: err={}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR);
        }

        if (emails == null || emails.isEmpty()) {
            return null;
        }
        String fallback = null;
        for (GitHubEmailResponse item : emails) {
            if (item == null || !item.verified() || !StringUtils.hasText(item.email())) {
                continue;
            }
            String normalized = item.email().trim().toLowerCase(Locale.ROOT);
            if (normalized.length() > MAX_EMAIL_LEN || isGitHubNoReply(normalized)) {
                continue;
            }
            if (item.primary()) {
                return normalized;
            }
            if (fallback == null) {
                fallback = normalized;
            }
        }
        return fallback;
    }

    private static boolean isGitHubNoReply(String email) {
        return email.endsWith("@users.noreply.github.com") || email.endsWith(".noreply.github.com");
    }

    private static String trimTrailingSlash(String baseUri) {
        if (baseUri == null) {
            return "";
        }
        return baseUri.endsWith("/") ? baseUri.substring(0, baseUri.length() - 1) : baseUri;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GitHubTokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType,
            String scope,
            String error,
            @JsonProperty("error_description") String errorDescription) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GitHubUserResponse(
            Long id,
            String login,
            String name,
            @JsonProperty("avatar_url") String avatarUrl,
            String bio,
            String email) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GitHubEmailResponse(
            String email,
            boolean primary,
            boolean verified) {
    }
}
