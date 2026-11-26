package com.stellarloft.notification.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import com.stellarloft.notification.domain.service.DigestGroupKey;

/** 摘要分组快照（t_notification_digest_item）。 */
@Getter
@Setter
@TableName("t_notification_digest_item")
public class NotificationDigestItem {

    @TableId
    private Long id;

    private Long digestId;

    /** DigestGroupKey.name() */
    private String groupKey;

    private Integer itemCount;

    private Long actorId;

    private String sampleContent;

    private Long postId;

    private Long commentId;

    private Long questionId;

    private Long answerId;

    private Long answerCommentId;

    private Long questionCommentId;

    private LocalDateTime latestAt;

    private LocalDateTime createdAt;
}
