package com.stellarloft.identity.client;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.client.GitHubOAuthClient.GitHubUserProfile;
import com.stellarloft.identity.config.GitHubOAuthProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RestClientGitHubOAuthClientTest {

    private MockRestServiceServer server;
    private RestClientGitHubOAuthClient client;

    @BeforeEach
    void setUp() {
        GitHubOAuthProperties props = new GitHubOAuthProperties();
        props.setEnabled(true);
        props.setClientId("cid-test");
        props.setClientSecret("csec-test");
        props.setTokenUri("https://github.com/login/oauth/access_token");
        props.setApiBaseUri("https://api.github.com");

        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestClientGitHubOAuthClient(builder.build(), props);
    }

    @Test
    void exchangesCodeAndSkipsNoReplyEmailToSelectVerifiedEmail() {
        server.expect(requestTo("https://github.com/login/oauth/access_token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("code_verifier=pkce-verifier")))
                .andRespond(withSuccess("{\"access_token\":\"gho_test_token\",\"token_type\":\"bearer\"}",
                        MediaType.APPLICATION_JSON));

        server.expect(requestTo("https://api.github.com/user"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer gho_test_token"))
                .andRespond(withSuccess("""
                        {
                          "id": 987654,
                          "login": "Octo-Dev",
                          "name": "Octo Developer",
                          "avatar_url": "https://avatars.githubusercontent.com/u/987654?v=4",
                          "bio": "Building StellarLoft"
                        }
                        """, MediaType.APPLICATION_JSON));

        server.expect(requestTo("https://api.github.com/user/emails"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer gho_test_token"))
                .andRespond(withSuccess("""
                        [
                          {"email": "987654+octo@users.noreply.github.com", "primary": true, "verified": true},
                          {"email": "unverified@example.com", "primary": false, "verified": false},
                          {"email": "Dev@Example.com", "primary": false, "verified": true}
                        ]
                        """, MediaType.APPLICATION_JSON));

        GitHubUserProfile profile = client.fetchUserProfile(
                "code-123", "http://localhost:5173/oauth/github/callback", "pkce-verifier");

        assertThat(profile.providerUserId()).isEqualTo("987654");
        assertThat(profile.login()).isEqualTo("Octo-Dev");
        assertThat(profile.name()).isEqualTo("Octo Developer");
        assertThat(profile.verifiedEmail()).isEqualTo("dev@example.com");
        server.verify();
    }

    @Test
    void degradesGracefullyWhenUserEmailsEndpointIsForbidden() {
        server.expect(requestTo("https://github.com/login/oauth/access_token"))
                .andRespond(withSuccess("{\"access_token\":\"gho_tok\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.com/user"))
                .andRespond(withSuccess("{\"id\": 42, \"login\": \"private_user\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.com/user/emails"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        GitHubUserProfile profile = client.fetchUserProfile("code-1", "http://localhost:5173/cb", "v");

        assertThat(profile.providerUserId()).isEqualTo("42");
        assertThat(profile.verifiedEmail()).isNull();
        server.verify();
    }

    @Test
    void mapsBadVerificationCodeToOAuthAuthFailed() {
        server.expect(requestTo("https://github.com/login/oauth/access_token"))
                .andRespond(withSuccess("{\"error\":\"bad_verification_code\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchUserProfile("bad-code", "http://localhost:5173/cb", "v"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.OAUTH_AUTH_FAILED));
    }

    @Test
    void mapsUpstreamServerErrorToOAuthProviderError() {
        server.expect(requestTo("https://github.com/login/oauth/access_token"))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> client.fetchUserProfile("code-1", "http://localhost:5173/cb", "v"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.OAUTH_PROVIDER_ERROR));
    }
}
