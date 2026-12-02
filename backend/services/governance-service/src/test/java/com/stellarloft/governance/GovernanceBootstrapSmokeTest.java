package com.stellarloft.governance;

import com.stellarloft.common.lexicon.SensitiveWordSyncCoordinator;
import com.stellarloft.governance.controller.AdminSensitiveWordController;
import com.stellarloft.governance.controller.InternalModerationController;
import com.stellarloft.governance.controller.InternalSensitiveWordController;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.service.ModerationService;
import com.stellarloft.governance.service.SensitiveWordService;
import com.stellarloft.moderation.api.ReportTargetType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 治理服务全容器装配冒烟测试（验证 8 类 ModerationTargetHandler 与全部 Feign/Controller 正常装配）。
 *
 * <p>词库相关 Bean 一并断言：H2 里<b>没有</b> {@code t_sensitive_word} 表、Redis 关闭、
 * 调度关闭，容器仍必须起得来。协调器的启动首拉会因缺表失败，但那正是它设计好的 fail-open 路径
 * （限频 WARN + 保留静态基线），绝不允许把启动打崩。
 */
@SpringBootTest(
        classes = StellarGovernanceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.profiles.active=dev",
                "spring.cloud.nacos.discovery.enabled=false",
                "stellar.redis.enabled=false",
                "spring.flyway.enabled=false",
                "spring.task.scheduling.enabled=false",
                "spring.datasource.url=jdbc:h2:mem:smoke_governance;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
class GovernanceBootstrapSmokeTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void loadsFullApplicationContextWithAllEightModerationHandlers() {
        ModerationTargetRegistry registry = context.getBean(ModerationTargetRegistry.class);
        for (String type : ReportTargetType.ALL) {
            assertThat(registry.of(type)).isNotNull();
        }
        assertThat(context.getBean(InternalModerationController.class)).isNotNull();
        assertThat(context.getBean(ModerationService.class)).isNotNull();
    }

    @Test
    void loadsLexiconGovernanceBeansEvenWithoutTablesAndRedis() {
        // 后台词库、内部快照、本机 Supplier 与协调器必须全部装配成功
        assertThat(context.getBean(SensitiveWordService.class)).isNotNull();
        assertThat(context.getBean(AdminSensitiveWordController.class)).isNotNull();
        assertThat(context.getBean(InternalSensitiveWordController.class)).isNotNull();
        assertThat(context.getBean(SensitiveWordSyncCoordinator.class)).isNotNull();
    }
}
