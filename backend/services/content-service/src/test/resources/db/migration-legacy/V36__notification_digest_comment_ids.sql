ALTER TABLE t_notification_digest_item
    ADD COLUMN answer_comment_id BIGINT NULL COMMENT '最新样本通知的回答评论 ID' AFTER answer_id,
    ADD COLUMN question_comment_id BIGINT NULL COMMENT '最新样本通知的问题评论 ID' AFTER answer_comment_id;
