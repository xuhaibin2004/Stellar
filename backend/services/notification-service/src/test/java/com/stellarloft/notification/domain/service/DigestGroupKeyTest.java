package com.stellarloft.notification.domain.service;

import com.stellarloft.notification.entity.Notification;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DigestGroupKeyTest {

    @Test
    void punishmentGroupCoversBothDirectionsOfTheLifecycle() {
        assertThat(DigestGroupKey.of(Notification.TYPE_ACCOUNT_PUNISHED)).isEqualTo(DigestGroupKey.PUNISHMENT);
        assertThat(DigestGroupKey.of(Notification.TYPE_ACCOUNT_UNBANNED)).isEqualTo(DigestGroupKey.PUNISHMENT);
        assertThat(DigestGroupKey.of(Notification.TYPE_ACCOUNT_UNMUTED)).isEqualTo(DigestGroupKey.PUNISHMENT);
    }

    @Test
    void punishmentLabelMentionsBothPunishmentAndLifting() {
        // 摘要分组只出现一次「处罚」会让人以为解封通知不见了
        assertThat(DigestGroupKey.PUNISHMENT.label()).contains("处罚").contains("解封");
    }

    @Test
    void unknownTypesFallBackToOther() {
        assertThat(DigestGroupKey.of("NOPE")).isEqualTo(DigestGroupKey.OTHER);
        assertThat(DigestGroupKey.of(null)).isEqualTo(DigestGroupKey.OTHER);
        assertThat(DigestGroupKey.parse("NOPE")).isEqualTo(DigestGroupKey.OTHER);
        assertThat(DigestGroupKey.parse("PUNISHMENT")).isEqualTo(DigestGroupKey.PUNISHMENT);
    }
}
