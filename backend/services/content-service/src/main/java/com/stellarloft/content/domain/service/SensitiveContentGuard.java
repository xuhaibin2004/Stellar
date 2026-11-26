package com.stellarloft.content.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 内容候选域（帖子 / 问答 / 评论）敏感词拒收门卫。
 * 委托 {@link SensitiveWordMatcher} 执行匹配，命中抛出 400 / 10001 且不泄漏命中词。
 */
@Component
@RequiredArgsConstructor
public class SensitiveContentGuard {

    /** 命中时的统一文案（不泄漏命中了哪个词） */
    public static final String REJECT_MESSAGE = "内容包含敏感词，请修改后重试";

    private final SensitiveWordMatcher matcher;

    /**
     * 校验若干文本字段（标题 / 正文 / 评论等），任一命中即拒绝提交。
     *
     * @throws BizException 400/10001，文案固定为 {@link #REJECT_MESSAGE}
     */
    public void assertClean(String... texts) {
        if (matcher.contains(texts)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, REJECT_MESSAGE);
        }
    }
}