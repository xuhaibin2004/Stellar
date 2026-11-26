-- =============================================================
-- V1：用户域初始化（t_user / t_user_tech_tag / t_user_token）
-- 约定：表名 t_ 前缀 + 单数蛇形；主键 BIGINT（雪花 ID，由应用生成）；
--       逻辑删除 deleted；所有表含 created_at / updated_at（t_user_tech_tag 除外，按需求仅 created_at）
-- =============================================================

-- 用户表
CREATE TABLE t_user
(
    id                  BIGINT       NOT NULL COMMENT '雪花 ID',
    username            VARCHAR(32)  NOT NULL COMMENT '用户名，3-20 位字母/数字/下划线，统一小写存储',
    email               VARCHAR(128) NULL COMMENT '邮箱，统一小写存储，可空',
    phone               VARCHAR(20)  NULL COMMENT '手机号，可空',
    password_hash       VARCHAR(100) NOT NULL COMMENT 'BCrypt(strength 10) 哈希，永不出库',
    nickname            VARCHAR(32)  NOT NULL COMMENT '展示昵称，注册时默认取用户名',
    avatar_url          VARCHAR(255) NULL COMMENT '头像相对路径，如 /uploads/avatars/xxx.png',
    bio                 VARCHAR(255) NULL COMMENT '个人简介',
    role                VARCHAR(16)  NOT NULL DEFAULT 'USER' COMMENT '角色：USER / MODERATOR / ADMIN',
    status              VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE / DISABLED / BANNED',
    post_count          INT          NOT NULL DEFAULT 0 COMMENT '发帖数（内容域轮次维护）',
    answer_count        INT          NOT NULL DEFAULT 0 COMMENT '回答数（内容域轮次维护）',
    like_received_count INT          NOT NULL DEFAULT 0 COMMENT '获赞数（内容域轮次维护）',
    created_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted             TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    -- 可空列上的唯一键：MySQL 允许多个 NULL 共存，正好匹配“email/phone 至少其一”的语义；
    -- “至少其一”由应用层校验保证，不在数据库层强制（MySQL 缺少无副作用的 CHECK 约束跨列方案，
    -- 且该规则未来可能放宽为“支持无邮箱注册流程”，放应用层更可演进）
    UNIQUE KEY uk_username (username),
    UNIQUE KEY uk_email (email),
    UNIQUE KEY uk_phone (phone)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户';

-- 用户技术栈标签（每人最多 8 个，自由文本；标签字典表留到内容域轮次）
CREATE TABLE t_user_tech_tag
(
    id         BIGINT      NOT NULL COMMENT '雪花 ID',
    user_id    BIGINT      NOT NULL COMMENT '所属用户 ID',
    tag_name   VARCHAR(32) NOT NULL COMMENT '标签文本，存储前由应用层去空白、去重',
    sort_order INT         NOT NULL DEFAULT 0 COMMENT '展示顺序，从 0 开始',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_user_id (user_id),
    UNIQUE KEY uk_user_tag (user_id, tag_name)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户技术栈标签';

-- 用户刷新令牌（opaque 随机串，仅存 SHA-256 哈希，不存明文；支撑登出与后续“登录设备管理”）
CREATE TABLE t_user_token
(
    id         BIGINT       NOT NULL COMMENT '雪花 ID',
    user_id    BIGINT       NOT NULL COMMENT '所属用户 ID',
    token_hash CHAR(64)     NOT NULL COMMENT 'SHA-256(refresh token) 十六进制，不存明文',
    user_agent VARCHAR(255) NULL COMMENT '签发时的 User-Agent（登录设备管理预留）',
    ip         VARCHAR(45)  NULL COMMENT '签发时的客户端 IP（预留，兼容 IPv6）',
    expires_at DATETIME     NOT NULL COMMENT '过期时间',
    revoked_at DATETIME     NULL COMMENT '吊销时间（登出或轮换时写入）',
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_user_id (user_id),
    UNIQUE KEY uk_token_hash (token_hash)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户刷新令牌';
