package com.stellarloft.mail.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.api.MailUserProfile;
import com.stellarloft.mail.map.MailUserView;
import feign.FeignException;
import feign.Request;
import feign.Response;
import feign.RetryableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link IdentityMailUserClient} 的故障语义回归。
 *
 * <p>最重要的一条：<b>网络 / 5xx / 空响应不能被当成「用户不存在」</b>，
 * 否则安全邮件会被静默标成 SKIPPED。404 才是业务上的查无此人。
 */
class IdentityMailUserClientTest {

    private final IdentityMailUserFeignApi feignApi = mock(IdentityMailUserFeignApi.class);
    private final IdentityMailUserClient client = new IdentityMailUserClient(feignApi);

    @Test
    void mapsProfileToView() {
        when(feignApi.mailProfile(7L)).thenReturn(
                ApiResponse.ok(new MailUserProfile(7L, "alice", "Alice@Example.com", "小艾", false)));

        Optional<MailUserView> view = client.findById(7L);

        assertThat(view).isPresent();
        assertThat(view.get().getUsername()).isEqualTo("alice");
        assertThat(view.get().getEmail()).isEqualTo("Alice@Example.com");
        assertThat(view.get().displayNickname()).isEqualTo("小艾");
    }

    @Test
    void missingUserBecomesEmptyOptional() {
        when(feignApi.mailProfile(7L)).thenThrow(notFound());

        assertThat(client.findById(7L)).isEmpty();
    }

    @Test
    @DisplayName("200 + deleted=true 也按查无此人处理：绝不能给已注销账号发信")
    void deletedProfileBecomesEmptyOptional() {
        when(feignApi.mailProfile(7L)).thenReturn(
                ApiResponse.ok(new MailUserProfile(7L, "alice", "alice@example.com", "小艾", true)));

        assertThat(client.findById(7L)).isEmpty();
    }

    @Test
    @DisplayName("RetryableException（连接超时 / 读超时）必须走可重试异常，不能静默丢信")
    void retryableExceptionIsRetryable() {
        when(feignApi.mailProfile(7L)).thenThrow(new RetryableException(
                503, "Read timed out", Request.HttpMethod.GET, (Long) null, request()));

        assertThatThrownBy(() -> client.findById(7L))
                .isInstanceOf(MailUserDirectoryUnavailableException.class)
                .hasMessageContaining("userId=7");
    }

    @Test
    void serverErrorIsRetryableAndNeverSilentlySkipped() {
        when(feignApi.mailProfile(7L)).thenThrow(new FeignException.InternalServerError(
                "500", request(), null, null));

        assertThatThrownBy(() -> client.findById(7L))
                .isInstanceOf(MailUserDirectoryUnavailableException.class)
                .hasMessageContaining("userId=7");
    }

    @Test
    void emptyPayloadIsRetryable() {
        when(feignApi.mailProfile(7L)).thenReturn(ApiResponse.ok(null));

        assertThatThrownBy(() -> client.findById(7L))
                .isInstanceOf(MailUserDirectoryUnavailableException.class);
    }

    @Test
    void nullUserIdShortCircuitsWithoutRpc() {
        assertThat(client.findById(null)).isEmpty();
        assertThat(client.findById(0L)).isEmpty();
    }

    private static FeignException.NotFound notFound() {
        return new FeignException.NotFound("404", request(), null, null);
    }

    private static Request request() {
        return Request.create(Request.HttpMethod.GET, "http://stellar-identity/internal/users/7/mail-profile",
                Map.of(), null, StandardCharsets.UTF_8, null);
    }
}
