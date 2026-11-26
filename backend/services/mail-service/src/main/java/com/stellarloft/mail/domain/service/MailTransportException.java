package com.stellarloft.mail.domain.service;

/**
 * 传输失败。acceptance 区分远端明确未接受与结果可能未知。
 */
public class MailTransportException extends RuntimeException {

    public enum Acceptance {
        NOT_ACCEPTED,
        UNKNOWN
    }

    private final Acceptance acceptance;

    public MailTransportException(String message, Throwable cause) {
        this(message, cause, Acceptance.UNKNOWN);
    }

    public MailTransportException(String message, Throwable cause, Acceptance acceptance) {
        super(message, cause);
        this.acceptance = acceptance;
    }

    public Acceptance acceptance() {
        return acceptance;
    }

    public static MailTransportException notAccepted(String message, Throwable cause) {
        return new MailTransportException(message, cause, Acceptance.NOT_ACCEPTED);
    }
}
