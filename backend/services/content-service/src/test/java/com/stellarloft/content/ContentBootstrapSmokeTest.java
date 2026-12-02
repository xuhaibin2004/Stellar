package com.stellarloft.content;

import com.stellarloft.common.lexicon.SensitiveWordSnapshotSupplier;
import com.stellarloft.common.lexicon.SensitiveWordSyncCoordinator;
import com.stellarloft.content.client.FeignSensitiveWordSnapshotSupplier;
import com.stellarloft.content.controller.InternalModerationTargetController;
import com.stellarloft.content.service.TaxonomyAdminService;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 内容服务全容器装配冒烟测试（验证 AuditRecorder、6 类处置处理器及全量 Controller 装配）。
 */
@SpringBootTest(
        classes = StellarLoftApplication.class,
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
                "spring.datasource.url=jdbc:h2:mem:smoke_content;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
class ContentBootstrapSmokeTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void loadsFullApplicationContext() {
        assertThat(context.getBean(AuditRecorder.class)).isNotNull();
        assertThat(context.getBean(TaxonomyAdminService.class)).isNotNull();
        assertThat(context.getBean(InternalModerationTargetController.class)).isNotNull();
        assertThat(context.getBeansOfType(ModerationTargetHandler.class)).hasSize(6);
        // 阶段四：动态词库的消费端接线。注册了 Supplier 就等于「激活」了 common-web 的同步引擎，
        // 因此这两条断言覆盖的正是「content 会真的去拉词库」这个事实，而不只是「Bean 能 new 出来」。
        assertThat(context.getBean(SensitiveWordSnapshotSupplier.class))
                .isInstanceOf(FeignSensitiveWordSnapshotSupplier.class);
        assertThat(context.getBean(SensitiveWordSyncCoordinator.class).hasSupplier()).isTrue();
    }
}
