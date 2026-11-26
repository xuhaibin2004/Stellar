package com.stellarloft.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class InternalTokenFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void allowsInternalRequestWhenTokenMatches() throws Exception {
        InternalTokenFilter filter = new InternalTokenFilter("dev-internal-token", objectMapper);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/moderation/audit");
        request.addHeader(InternalTokenFilter.HEADER_NAME, "dev-internal-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean passed = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> passed.set(true));

        assertThat(passed).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void rejectsInternalRequestWhenTokenMissingOrWrong() throws Exception {
        InternalTokenFilter filter = new InternalTokenFilter("dev-internal-token", objectMapper);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/users/1");
        request.addHeader(InternalTokenFilter.HEADER_NAME, "wrong");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean passed = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> passed.set(true));

        assertThat(passed).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("10003");
    }

    @Test
    void failsClosedWhenExpectedTokenIsBlank() throws Exception {
        InternalTokenFilter filter = new InternalTokenFilter("", objectMapper);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal");
        request.addHeader(InternalTokenFilter.HEADER_NAME, "any");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean passed = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> passed.set(true));

        assertThat(passed).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    void bypassesNonInternalPaths() throws Exception {
        InternalTokenFilter filter = new InternalTokenFilter("", objectMapper);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/posts");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean passed = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> passed.set(true));

        assertThat(passed).isTrue();
    }
}
