package com.stellarloft.content.event;

/**
 * 评论创建事件（同一事务内发布，监听器在事务提交后异步处理）。
 *
 * <p>载荷只带 id 与已确定的文案素材，监听器不去反查帖子或评论（避免 content 反向依赖）； 
 * 触发者昵称由监听器经 user 模块的 Service 补齐。
 *
 * @param postId      帖子 ID（跳转用）
 * @param postTitle   帖子标题快照
 * @param recipientId 接收者：顶级评论 → 帖子作者；回复 → 被回复评论的作者
 * @param actorId     评论者
 * @param commentId   新评论 ID（跳转定位用）
 * @param reply       true 表示这是一条回复（决定通知类型与文案）
 */
public record CommentCreatedEvent(Long postId, String postTitle, Long recipientId,
                                  Long actorId, Long commentId, boolean reply) {
}