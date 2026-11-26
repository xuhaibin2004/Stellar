package com.stellarloft.notification;

import com.stellarloft.identity.api.BlockFacade;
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
    }
}
