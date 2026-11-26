package com.stellarloft.mail.domain.service;

import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;

import static org.assertj.core.api.Assertions.assertThat;

class MailBounceClassifierTest {

    @Test
    void findsNestedCause() {
        SendFailedException bounce = invalid();
        assertThat(MailBounceClassifier.isPermanent(new RuntimeException(new IllegalStateException(bounce)))).isTrue();
    }

    @Test
    void findsCauseInsideFailedMessageValue() {
        MailSendException error = new MailSendException("send failed");
        error.getFailedMessages().put("a@b.com", new IllegalStateException(invalid()));

        assertThat(MailBounceClassifier.isPermanent(error)).isTrue();
    }

    @Test
    void validSentAddressPreventsPermanentClassification() {
        MailSendException error = new MailSendException("partial failure");
        SendFailedException partial = new SendFailedException("partial", null,
                new InternetAddress[]{new InternetAddress()}, null, new InternetAddress[]{new InternetAddress()});
        error.getFailedMessages().put("bad@b.com", partial);

        assertThat(MailBounceClassifier.isPermanent(error)).isFalse();
    }

    @Test
    void cyclesAndExcessiveDepthAreSafe() {
        RuntimeException first = new RuntimeException("first");
        RuntimeException second = new RuntimeException("second", first);
        first.initCause(second);
        assertThat(MailBounceClassifier.isPermanent(first)).isFalse();

        Throwable deep = invalid();
        for (int i = 0; i < 12; i++) {
            deep = new RuntimeException("wrapper", deep);
        }
        assertThat(MailBounceClassifier.isPermanent(deep)).isFalse();
        assertThat(MailBounceClassifier.isPermanent(null)).isFalse();
    }

    private static SendFailedException invalid() {
        return new SendFailedException("rejected", null, null, null,
                new InternetAddress[]{new InternetAddress()});
    }
}
