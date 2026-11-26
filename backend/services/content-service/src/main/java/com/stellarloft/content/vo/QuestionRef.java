package com.stellarloft.content.vo;

/**
 * 已发布问题摘要（id / 提问者 / 标题 / 是否锁定），供回答、通知与治理模块使用。
 * 不存在、已删除、非 PUBLISHED 一律按「问题不存在」处理。
 *
 * @param isLocked 锁定后禁止新回答（治理域轮次新增；走 requireAnswerableRef 时恒 false）
 */
public record QuestionRef(Long id, Long authorId, String title, boolean isLocked) {
}