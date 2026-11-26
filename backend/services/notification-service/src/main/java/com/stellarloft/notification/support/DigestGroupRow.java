package com.stellarloft.notification.support;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 按原始通知类型聚合的一行（SQL 的 item_count / latest_at 来自窗口函数）。 */
@Getter
@Setter
public class DigestGroupRow {
    private String type;
    private Integer itemCount;
    private Long actorId;
    private String content;
    private Long postId;
    private Long commentId;
    private Long questionId;
    private Long answerId;
    private Long answerCommentId;
    private Long questionCommentId;
    private LocalDateTime latestAt;
}