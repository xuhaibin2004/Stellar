-- =============================================================
-- 运营统计查询索引（只增索引，不改表结构、不回填数据）
-- 覆盖：按日趋势的时间范围扫描、生效封禁过滤、待确认注销、导出窗口、
--       三类评论与四类投票 / 点赞 / 收藏的窗口聚合。
-- =============================================================

ALTER TABLE t_user
    ADD KEY idx_user_created_at (created_at) COMMENT '注册趋势',
    ADD KEY idx_user_status_banned_until (status, banned_until) COMMENT '生效封禁 / 过期封禁过滤';

ALTER TABLE t_answer
    ADD KEY idx_answer_status_created (status, created_at) COMMENT '回答趋势';

ALTER TABLE t_comment
    ADD KEY idx_comment_created (created_at) COMMENT '评论趋势';

ALTER TABLE t_answer_comment
    ADD KEY idx_answer_comment_created (created_at) COMMENT '回答评论趋势';

ALTER TABLE t_question_comment
    ADD KEY idx_question_comment_created (created_at) COMMENT '问题评论趋势';

ALTER TABLE t_answer_vote
    ADD KEY idx_answer_vote_created (created_at) COMMENT '投票窗口 / 趋势';

ALTER TABLE t_question_comment_vote
    ADD KEY idx_question_comment_vote_created (created_at) COMMENT '投票窗口 / 趋势';

ALTER TABLE t_comment_vote
    ADD KEY idx_comment_vote_created (created_at) COMMENT '投票窗口 / 趋势';

ALTER TABLE t_answer_comment_vote
    ADD KEY idx_answer_comment_vote_created (created_at) COMMENT '投票窗口 / 趋势';

ALTER TABLE t_post_like
    ADD KEY idx_post_like_created (created_at) COMMENT '点赞窗口';

ALTER TABLE t_post_favorite
    ADD KEY idx_post_favorite_created (created_at) COMMENT '收藏窗口';

ALTER TABLE t_email_outbox
    ADD KEY idx_email_outbox_created (created_at) COMMENT '近 7 天投递窗口',
    ADD KEY idx_email_outbox_status_sent (status, sent_at) COMMENT '发信趋势';

ALTER TABLE t_account_token
    ADD KEY idx_account_token_pending (purpose, used_at, expires_at) COMMENT '待确认注销';

ALTER TABLE t_account_export
    ADD KEY idx_account_export_created (created_at) COMMENT '导出窗口';
