package com.stellarloft.content.event;

/**
 * 回答被赞同事件（首次赞同才发布；取消 / 重复 / 反对都不发）。
 *
 * <p>载荷只带 id 与文案素材，监听器不反查问题（避免 notification 反向依赖 qa 的读路径）。
 *
 * @param answerId      回答 ID
 * @param questionId    问题 ID（通知跳转与去重键）
 * @param questionTitle 问题标题快照
 * @param recipientId   接收者 = 回答作者
 * @param actorId       赞同者
 */
public record AnswerVotedEvent(Long answerId, Long questionId, String questionTitle,
                               Long recipientId, Long actorId) {
}