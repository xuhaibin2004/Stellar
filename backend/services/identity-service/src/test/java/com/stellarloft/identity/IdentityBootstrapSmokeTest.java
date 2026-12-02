package com.stellarloft.identity;

import com.stellarloft.common.lexicon.SensitiveWordSnapshotSupplier;
import com.stellarloft.common.lexicon.SensitiveWordSyncCoordinator;
import com.stellarloft.identity.client.FeignSensitiveWordSnapshotSupplier;
import com.stellarloft.identity.controller.InternalModerationTargetController;
import com.stellarloft.identity.controller.InternalUserController;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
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
                // 冒烟环境没有 governance 服务：保留一次必然失败的启动首拉（证明 Feign Supplier 已接线），
                // 但关掉退避重试与周期对账，避免测试日志刷屏与不确定时序
                "stellar.moderation.sensitive-lexicon.sync-enabled=false",
                "stellar.moderation.sensitive-lexicon.startup-retries=false",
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
        // 阶段四：动态词库的消费端接线。注册了 Supplier 就等于「激活」了 common-web 的同步引擎，
        // 因此这两条断言覆盖的正是「identity 会真的去拉词库」这个事实，而不只是「Bean 能 new 出来」。
        assertThat(context.getBean(SensitiveWordSnapshotSupplier.class))
                .isInstanceOf(FeignSensitiveWordSnapshotSupplier.class);
        assertThat(context.getBean(SensitiveWordSyncCoordinator.class).hasSupplier()).isTrue();
        // 身份域门卫必须真的生效：YAML 里 identity-enabled 缺省 true，配错成 false 会静默退出拦截
        assertThat(context.getBean(SensitiveContentGuard.class).isEnabled()).isTrue();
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
