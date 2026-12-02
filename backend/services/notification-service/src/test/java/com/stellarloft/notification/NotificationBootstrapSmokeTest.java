package com.stellarloft.notification;

import com.stellarloft.common.lexicon.SensitiveWordSnapshotSupplier;
import com.stellarloft.common.lexicon.SensitiveWordSyncCoordinator;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.notification.client.FeignSensitiveWordSnapshotSupplier;
import com.stellarloft.notification.client.NotificationMailClient;
import com.stellarloft.notification.controller.InternalModerationTargetController;
import com.stellarloft.notification.service.MessageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通知与私信服务全容器装配冒烟测试（验证 BlockFacade / NotificationMailClient 及全量组件装配）。
 */
@SpringBootTest(
        classes = StellarNotificationApplication.class,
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
                "spring.datasource.url=jdbc:h2:mem:smoke_notification;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
class NotificationBootstrapSmokeTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void loadsFullApplicationContext() {
        assertThat(context.getBean(BlockFacade.class)).isNotNull();
        assertThat(context.getBean(NotificationMailClient.class)).isNotNull();
        assertThat(context.getBean(MessageService.class)).isNotNull();
        assertThat(context.getBean(InternalModerationTargetController.class)).isNotNull();
        // 阶段四：动态词库的消费端接线。注册了 Supplier 就等于「激活」了 common-web 的同步引擎，
        // 因此这两条断言覆盖的正是「notification 会真的去拉词库」这个事实，而不只是「Bean 能 new 出来」。
        assertThat(context.getBean(SensitiveWordSnapshotSupplier.class))
                .isInstanceOf(FeignSensitiveWordSnapshotSupplier.class);
        assertThat(context.getBean(SensitiveWordSyncCoordinator.class).hasSupplier()).isTrue();
    }
}
