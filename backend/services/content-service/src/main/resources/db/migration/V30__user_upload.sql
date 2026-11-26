-- =============================================================
-- V30：用户上传文件归属
-- identity 头像与 content 帖子配图在保存成功后登记，账号注销时按 user_id 回收。
-- 历史未登记文件无法回溯，README 明确说明。
-- =============================================================

CREATE TABLE t_user_upload
(
    id         BIGINT       NOT NULL COMMENT '雪花 ID',
    user_id    BIGINT       NOT NULL COMMENT '上传用户 ID',
    service    VARCHAR(16)  NOT NULL COMMENT '所属服务：identity / content',
    path       VARCHAR(500) NOT NULL COMMENT '公开相对路径，如 /uploads/avatars/xxx.png',
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '登记时间',
    PRIMARY KEY (id),
    KEY idx_user_service (user_id, service) COMMENT '按用户回收'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户上传文件归属';
