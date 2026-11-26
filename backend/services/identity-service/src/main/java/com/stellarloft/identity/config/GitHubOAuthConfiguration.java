package com.stellarloft.identity.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * GitHub OAuth 配置装配：注册属性绑定与带显式超时控制的专用 {@link RestClient}。
 */
@Configuration
@EnableConfigurationProperties(GitHubOAuthProperties.class)
public class GitHubOAuthConfiguration {

    public static final String GITHUB_REST_CLIENT_BEAN = "githubOAuthRestClient";

    @Bean(name = GITHUB_REST_CLIENT_BEAN)
    public RestClient githubOAuthRestClient(GitHubOAuthProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.getConnectTimeout());
        requestFactory.setReadTimeout(properties.getReadTimeout());
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }
}
