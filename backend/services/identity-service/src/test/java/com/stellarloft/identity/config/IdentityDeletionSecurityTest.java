package com.stellarloft.identity.config;

import com.stellarloft.identity.StellarIdentityApplication;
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
 * 注销公开规则的安全链边界。
 *
 * <p>{@code /api/v2/account/deletion/**} 两条 {@code permitAll()} 是历史遗留的死规则（没有对应控制器），
 * 已删除；删除后它们落到 {@code anyRequest().authenticated()}，未登录访问必须是 401，
 * 不能再出现「匿名可达的注销入口」。
 *
 * <p>同时守住 V1 的正常公开流程：{@code /api/account/deletion/confirm} 仍必须匿名可用（邮件链接直接打开）。
 */
@SpringBootTest(
        classes = StellarIdentityApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.profiles.active=dev",
                "spring.cloud.nacos.discovery.enabled=false",
                "stellar.redis.enabled=false",
                "spring.flyway.enabled=false",
                "spring.task.scheduling.enabled=false",
                "stellar.moderation.sensitive-lexicon.sync-enabled=false",
                "stellar.moderation.sensitive-lexicon.startup-retries=false",
                "stellar.upload.dir=target/test-uploads-security",
                "spring.datasource.url=jdbc:h2:mem:security_deletion;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
@AutoConfigureMockMvc
class IdentityDeletionSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void deadV2DeletionRulesAreNoLongerPublic() throws Exception {
        assertThat(status(post("/api/v2/account/deletion/confirm"))).isEqualTo(401);
        assertThat(status(get("/api/v2/account/deletion/operations/1"))).isEqualTo(401);
    }

    @Test
    void v1DeletionConfirmStaysPublicForEmailLinks() throws Exception {
        // 放行后由控制器做参数校验：只要不是 401/403 就说明匿名可达
        assertThat(status(post("/api/account/deletion/confirm"))).isNotIn(401, 403);
        assertThat(status(get("/api/account/deletion/confirm"))).isNotIn(401, 403);
    }

    @Test
    void errorPageIsPublic() throws Exception {
        assertThat(status(get("/error"))).isNotIn(401, 403);
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse().getStatus();
    }
}
