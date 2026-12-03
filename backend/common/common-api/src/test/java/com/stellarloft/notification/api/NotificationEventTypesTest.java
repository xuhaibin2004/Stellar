package com.stellarloft.notification.api;

import com.stellarloft.governance.event.AppealResolvedEvent;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通知事件类型 → 事件类映射的契约约束。
 *
 * <p>映射表漏登记一行，消费端就会把载荷当「未知类型」静默丢弃（返回 false，Outbox 侧永久失败），
 * 所以新类型必须同时验证「常量长度 ≤ t_notification.type 列宽」与「能被反序列化到正确的 record」。
 */
class NotificationEventTypesTest {

    @Test
    void liftedTypesMapToTheLiftedEventRecord() {
        assertThat(NotificationEventTypes.eventClassOf(NotificationEventTypes.ACCOUNT_UNBANNED))
                .isEqualTo(AccountPunishmentLiftedEvent.class);
        assertThat(NotificationEventTypes.eventClassOf(NotificationEventTypes.ACCOUNT_UNMUTED))
                .isEqualTo(AccountPunishmentLiftedEvent.class);
    }

    @Test
    void liftedTypeNamesFitTheNotificationColumn() {
        // t_notification.type 为 VARCHAR(24)
        for (String type : new String[]{NotificationEventTypes.ACCOUNT_UNBANNED,
                NotificationEventTypes.ACCOUNT_UNMUTED}) {
            assertThat(type.length()).as(type).isLessThanOrEqualTo(24);
        }
    }

    @Test
    void eventCarriesEverythingTheConsumerNeeds() {
        LocalDateTime liftedAt = LocalDateTime.of(2026, 11, 26, 12, 0);
        AccountPunishmentLiftedEvent event = new AccountPunishmentLiftedEvent(7L, true, true, liftedAt);

        assertThat(event.recipientId()).isEqualTo(7L);
        assertThat(event.unban()).isTrue();
        assertThat(event.automatic()).isTrue();
        assertThat(event.liftedAt()).isEqualTo(liftedAt);
    }

    @Test
    void unknownTypeStillReturnsNull() {
        assertThat(NotificationEventTypes.eventClassOf("NOPE")).isNull();
        assertThat(NotificationEventTypes.eventClassOf(null)).isNull();
    }

    @Test
    void appealResolvedTypeMapsToItsEventRecordAndFitsTheColumn() {
        // 回归：USER_BAN 申诉安全邮件链路排查中发现的关联缺口——
        // 本常量此前只在实现代码里登记，契约测试从未断言过映射本身
        assertThat(NotificationEventTypes.eventClassOf(NotificationEventTypes.APPEAL_RESOLVED))
                .isEqualTo(AppealResolvedEvent.class);
        assertThat(NotificationEventTypes.APPEAL_RESOLVED.length()).isLessThanOrEqualTo(24);
    }
}
