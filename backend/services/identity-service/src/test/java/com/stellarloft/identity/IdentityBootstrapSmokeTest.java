package com.stellarloft.identity;

import com.stellarloft.identity.controller.InternalModerationTargetController;
import com.stellarloft.identity.controller.InternalUserController;
import com.stellarloft.identity.service.AccountSecurityAdminService;
import com.stellarloft.moderation.api.AuditRecorder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 身份服务全容器装配冒烟测试（验证 AuditRecorder / Feign / Controller 全量装配）。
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
                "stellar.upload.dir=target/test-uploads",
                "spring.datasource.url=jdbc:h2:mem:smoke_identity;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
@AutoConfigureMockMvc
class IdentityBootstrapSmokeTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void loadsFullApplicationContext() {
        assertThat(context.getBean(AuditRecorder.class)).isNotNull();
        assertThat(context.getBean(AccountSecurityAdminService.class)).isNotNull();
        assertThat(context.getBean(InternalUserController.class)).isNotNull();
        assertThat(context.getBean(InternalModerationTargetController.class)).isNotNull();
    }

    @Test
    void servesAvatarAnonymouslyButKeepsOtherUploadsProtected() throws Exception {
        Path avatar = Paths.get("target/test-uploads/avatars/smoke.png");
        Files.createDirectories(avatar.getParent());
        Files.write(avatar, new byte[]{1, 2, 3});
        try {
            mockMvc.perform(get("/uploads/avatars/smoke.png"))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/uploads/avatars/missing.png"))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/uploads/posts/2026/11/a.png"))
                    .andExpect(status().isUnauthorized());
        } finally {
            Files.deleteIfExists(avatar);
        }
    }
}
