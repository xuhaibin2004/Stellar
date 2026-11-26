package com.stellarloft.notification.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 私信域敏感词拒收门卫。
 * 委托 {@link SensitiveWordMatcher} 执行匹配，命中抛出 400 / 10001 且不泄漏命中词。
 */
@Component
@RequiredArgsConstructor
public class SensitiveContentGuard {

    /** 命中时的统一文案（不泄漏命中了哪个词） */
    public static final String REJECT_MESSAGE = "内容包含敏感词，请修改后重试";

    private final SensitiveWordMatcher matcher;

    /**
     * 校验私信正文，命中即拒绝发送。
     *
     * @throws BizException 400/10001，文案固定为 {@link #REJECT_MESSAGE}
     */
    public void assertClean(String... texts) {
        if (matcher.contains(texts)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, REJECT_MESSAGE);
        }
    }
}