package com.stellarloft.identity.api;

/** 登录编排的校验结果：TOTP / 恢复码 / 无效；不抛异常，由调用方翻译成 10007。 */
public record TwoFactorVerification(Outcome outcome, int remainingRecoveryCodes) {

    public enum Outcome { TOTP, RECOVERY_CODE, INVALID }
}