package com.stellarloft.identity.api;

/** 注销时级联删除他人回答导致其作者回答数变化。 */
public record AnswerCountDelta(
        Long userId,
        int delta
) {
}
