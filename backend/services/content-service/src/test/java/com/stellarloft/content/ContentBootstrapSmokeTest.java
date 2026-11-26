package com.stellarloft.content;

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
    }
}
