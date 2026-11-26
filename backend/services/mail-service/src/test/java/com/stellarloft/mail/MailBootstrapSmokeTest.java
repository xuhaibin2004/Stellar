package com.stellarloft.mail;

import com.stellarloft.mail.controller.InternalMailController;
import com.stellarloft.mail.service.AccountMailService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 邮件服务全容器装配冒烟测试（无外部 MySQL / Redis / Nacos 依赖）。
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
                "spring.datasource.url=jdbc:h2:mem:smoke_mail;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
class MailBootstrapSmokeTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void loadsFullApplicationContext() {
        assertThat(context.getBean(InternalMailController.class)).isNotNull();
        assertThat(context.getBean(AccountMailService.class)).isNotNull();
    }
}
