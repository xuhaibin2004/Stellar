package com.stellarloft.notification.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.UserBrief;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserFeignFacadeTest {

    private final UserFeignApi api = mock(UserFeignApi.class);
    private final UserFeignFacade facade = new UserFeignFacade(api, new ObjectMapper());

    @Test
    void listLookupRemainsFailOpen() {
        when(api.findBriefs(List.of(2L))).thenThrow(new FeignException(-1, "down", request(), null, Map.of()) {});

        assertThat(facade.findBriefs(List.of(2L))).isEmpty();
    }

    @Test
    void listLookupTreatsNullDataAsMissingSummaries() {
        when(api.findBriefs(List.of(2L))).thenReturn(ApiResponse.ok(null));

        assertThat(facade.findBriefs(List.of(2L))).isEmpty();
    }

    @Test
    void creationLookupFailsClosedOnIdentityFailure() {
        when(api.findBriefs(List.of(2L))).thenThrow(new FeignException(-1, "down", request(), null, Map.of()) {});

        assertThatThrownBy(() -> facade.requireBriefs(List.of(2L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void creationLookupRejectsNullData() {
        when(api.findBriefs(List.of(2L))).thenReturn(ApiResponse.ok(null));

        assertThatThrownBy(() -> facade.requireBriefs(List.of(2L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void creationLookupReturnsBriefs() {
        UserBrief user = new UserBrief(2L, "bob", "Bob", null, "USER");
        when(api.findBriefs(List.of(2L))).thenReturn(ApiResponse.ok(Map.of(2L, user)));

        assertThat(facade.requireBriefs(List.of(2L))).containsEntry(2L, user);
    }

    private static Request request() {
        return Request.create(Request.HttpMethod.POST, "http://stellar-identity/internal/users/briefs",
                Map.of(), null, new RequestTemplate());
    }
}
