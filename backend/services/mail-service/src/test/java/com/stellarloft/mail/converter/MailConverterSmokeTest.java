package com.stellarloft.mail.converter;

import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.entity.EmailPreference;
import com.stellarloft.mail.vo.EmailPreferenceResponse;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MailConverterSmokeTest {

    @Test
    void preferenceWithoutRowUsesOptInDefaults() {
        EmailPreferenceResponse vo = EmailPreferenceConverter.toVo(null, "a@example.com", true, null);

        assertThat(vo.enabled()).isFalse();
        assertThat(vo.commentEnabled()).isTrue();
        assertThat(vo.mentionEnabled()).isTrue();
        assertThat(vo.qaEnabled()).isTrue();
        assertThat(vo.followEnabled()).isTrue();
        assertThat(vo.digestEnabled()).isTrue();
        assertThat(vo.quietEnabled()).isFalse();
    }

    @Test
    void preferenceMapperRoundTripsEntityToDtoAndBack() {
        EmailPreference row = new EmailPreference();
        row.setEnabled(1);
        row.setCommentEnabled(0);
        row.setMentionEnabled(1);
        row.setQaEnabled(1);
        row.setFollowEnabled(1);
        row.setDigestEnabled(0);
        row.setQuietEnabled(1);

        EmailPreferenceResponse vo = EmailPreferenceConverter.toVo(row, "a@example.com", true, null);

        assertThat(vo.enabled()).isTrue();
        assertThat(vo.commentEnabled()).isFalse();
        assertThat(vo.digestEnabled()).isFalse();
        assertThat(vo.quietEnabled()).isTrue();
    }

    @Test
    void outboxMessageCarriesRfc8058Headers() {
        EmailOutbox row = new EmailOutbox();
        row.setToEmail("a@example.com");
        row.setSubject("测试");
        row.setBodyText("正文");
        row.setUnsubscribeUrl("https://example.com/u/token");
        row.setOneClickUrl("https://example.com/api/u/token");

        var message = EmailOutboxConverter.toMessage(row, "noreply@example.com");

        assertThat(message.headers())
                .containsEntry("List-Unsubscribe",
                        "<https://example.com/u/token>, <https://example.com/api/u/token>")
                .containsEntry("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
    }
}
