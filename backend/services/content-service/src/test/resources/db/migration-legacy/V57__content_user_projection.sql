-- =============================================================
-- V57：content 域用户投影表
--
-- 背景：内容列表 / 详情 / 搜索 / 推荐原先直接 JOIN identity 域的 t_user
-- 做「作者是否被封禁或停用」过滤；物理拆库后 content 库没有 t_user。
-- 改为本域只读投影，由 identity 的用户变更事件经 Outbox 同步（最终一致）。
--
-- 写入方只有内部接口 POST /internal/user-projections/sync（InboxGuard 幂等 +
-- version 单调保护），业务代码只读。
-- =============================================================

CREATE TABLE t_content_user_projection
(
    user_id    BIGINT      NOT NULL COMMENT '用户 ID（跨域业务主键，非本域雪花）',
    username   VARCHAR(64) NULL COMMENT '用户名（展示 / 搜索命中）',
    nickname   VARCHAR(64) NULL COMMENT '昵称',
    avatar_url VARCHAR(500) NULL COMMENT '头像地址',
    role       VARCHAR(16) NULL COMMENT '角色：USER / MODERATOR / ADMIN',
    status     VARCHAR(16) NOT NULL COMMENT '状态：ACTIVE / DISABLED / BANNED',
    deleted    TINYINT     NOT NULL DEFAULT 0 COMMENT '用户是否已注销：0 否 / 1 是',
    version    BIGINT      NOT NULL DEFAULT 0 COMMENT '事件版本（单调递增，防乱序覆盖）',
    updated_at DATETIME    NOT NULL COMMENT '投影最后更新时间',
    PRIMARY KEY (user_id),
    KEY idx_cup_status_deleted (status, deleted, user_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='内容域用户只读投影（identity 事件同步）';
