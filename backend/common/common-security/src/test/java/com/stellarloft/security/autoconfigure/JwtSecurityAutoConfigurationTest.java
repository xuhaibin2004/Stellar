package com.stellarloft.security.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.security.JwtAuthenticationFilter;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.JwtTokenProvider;
import com.stellarloft.security.RestAccessDeniedHandler;
import com.stellarloft.security.RestAuthenticationEntryPoint;
import com.stellarloft.security.revocation.InMemoryTokenRevocationStore;
import com.stellarloft.security.revocation.RedisTokenRevocationStore;
import com.stellarloft.security.revocation.TokenRevocationStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class JwtSecurityAutoConfigurationTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JwtSecurityAutoConfiguration.class))
            .withBean(ObjectMapper.class)
            .withPropertyValues("stellar.jwt.secret=" + SECRET);

    @Test
    void registersAllJwtSecurityBeans() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(JwtProperties.class);
            assertThat(context).hasSingleBean(JwtTokenProvider.class);
            assertThat(context).hasSingleBean(JwtAuthenticationFilter.class);
            assertThat(context).hasSingleBean(RestAuthenticationEntryPoint.class);
            assertThat(context).hasSingleBean(RestAccessDeniedHandler.class);
            assertThat(context).hasSingleBean(TokenRevocationStore.class);
        });
    }

    @Test
    void fallsBackToInMemoryRevocationStoreByDefault() {
        runner.run(context -> assertThat(context.getBean(TokenRevocationStore.class))
                .isInstanceOf(InMemoryTokenRevocationStore.class));
    }

    @Test
    void usesRedisRevocationStoreWhenRedisEnabled() {
        runner.withPropertyValues("stellar.redis.enabled=true")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> assertThat(context.getBean(TokenRevocationStore.class))
                        .isInstanceOf(RedisTokenRevocationStore.class));
    }

    @Test
    void bindsJwtProperties() {
        runner.run(context -> assertThat(context.getBean(JwtProperties.class).getSecret()).isEqualTo(SECRET));
    }

    @Test
    void backsOffWhenServiceProvidesItsOwnProvider() {
        runner.withUserConfiguration(CustomProviderConfiguration.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(JwtTokenProvider.class);
                    assertThat(context.getBean(JwtTokenProvider.class))
                            .isSameAs(context.getBean("customJwtTokenProvider"));
                });
    }

    @Test
    void autoConfigurationIsListedInImportsFile() {
        assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).getCandidates())
                .contains(JwtSecurityAutoConfiguration.class.getName());
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomProviderConfiguration {

        @Bean
        JwtTokenProvider customJwtTokenProvider(JwtProperties properties) {
            return new JwtTokenProvider(properties);
        }
    }
}
