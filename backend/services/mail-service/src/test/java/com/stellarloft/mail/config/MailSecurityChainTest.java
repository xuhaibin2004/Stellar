package com.stellarloft.mail.config;

import com.stellarloft.mail.StellarMailApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 邮件服务过滤链的公开边界。
 *
 * <p>容器把异常转发到 {@code /error} 时走的是 ERROR 分发，STATELESS 下不保留 SecurityContext；
 * 若不放行会把「内部错误」二次改写成 401（掩盖真实错误码）。本用例守住 {@code /error} 与
 * {@code /favicon.ico} 的匿名可达，同时确认 {@code /internal/**} 仍然 fail-closed。
 */
@SpringBootTest(
        classes = StellarMailApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.profiles.active=dev",
                "spring.cloud.nacos.discovery.enabled=false",
                "stellar.redis.enabled=false",
                "spring.flyway.enabled=false",
                "spring.task.scheduling.enabled=false",
                "spring.datasource.url=jdbc:h2:mem:security_mail;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
@AutoConfigureMockMvc
class MailSecurityChainTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void errorPageAndFaviconArePublic() throws Exception {
        assertThat(status(get("/error"))).isNotIn(401, 403);
        assertThat(status(get("/favicon.ico"))).isNotIn(401, 403);
    }

    @Test
    void internalEndpointsStillRequireTheInternalToken() throws Exception {
        // permitAll 只针对 URL 规则，真正的把关在 InternalTokenFilter：无令牌必须 401
        assertThat(status(post("/internal/mails/registration-code"))).isEqualTo(401);
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse().getStatus();
    }
}
