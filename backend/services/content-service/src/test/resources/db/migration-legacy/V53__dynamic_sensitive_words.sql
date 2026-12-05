-- =============================================================
-- V53：动态敏感词词库（词条主表 + 单行版本号元数据）
-- 背景：敏感词此前仅靠启动环境变量 STELLAR_SENSITIVE_WORDS 静态加载，
--       没有持久化词表、没有后台治理入口、也没有跨服务热更新的版本锚点。
-- 本迁移只建表，不预置任何词条：上线后若无人录入，拦截行为与今天完全一致。
--
-- 两条设计取舍（详见 dynamic_sensitive_word_lexicon_design.md 第 5 节）：
--   1) word（展示原文）+ normalized_word（NFKC + 去零宽 + 小写）双列，
--      唯一键建在 normalized_word 上：仅改大小写或全半角、插零宽字符的变体
--      在入库时就被唯一键挡住，而不是等匹配时才发现重复。
--   2) 不建 deleted 列：临时下线用 is_active = 0 停用保留；删除接口是物理删除
--      （释放唯一键，同名词之后可重新录入），完整操作轨迹永久留在 t_moderation_log。
--
-- 注意：不写索引级 COMMENT——H2 2.3.x 的 CREATE TABLE ... KEY 不支持索引级注释
--       （42001），与 V51 / V52 的既有取舍一致；列级与表级 COMMENT 全部保留。
-- 兼容：MySQL 8.0 与 H2 MODE=MySQL 双兼容（不用 MySQL 专有生成列）。
-- =============================================================

CREATE TABLE t_sensitive_word
(
    id              BIGINT       NOT NULL COMMENT '雪花 ID',
    word            VARCHAR(64)  NOT NULL COMMENT '管理员录入词条（去首尾空白）',
    normalized_word VARCHAR(64)  NOT NULL COMMENT '归一化词条（NFKC + 去零宽 + 小写；唯一键防变体重复）',
    category        VARCHAR(24)  NOT NULL DEFAULT 'OTHER' COMMENT '分类：ABUSE / PORNOGRAPHY / ILLEGAL / ADVERTISEMENT / SPAM / OTHER',
    match_mode      VARCHAR(16)  NOT NULL DEFAULT 'CONTAINS' COMMENT '匹配模式：CONTAINS（子串）/ WHOLE_WORD（ASCII 整词边界）',
    is_active       TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1 启用 / 0 停用（停用后不参与拦截，保留记录）',
    source          VARCHAR(16)  NOT NULL DEFAULT 'MANUAL' COMMENT '来源：MANUAL（单个录入）/ IMPORT（批量导入）',
    remark          VARCHAR(200) NULL COMMENT '管理员备注（误杀说明/来源工单等）',
    created_by      BIGINT       NOT NULL COMMENT '创建管理员 ID',
    updated_by      BIGINT       NOT NULL COMMENT '最近修改管理员 ID',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_sensitive_word_norm (normalized_word),
    KEY idx_sensitive_word_active_id (is_active, id),
    KEY idx_sensitive_word_cat_active (category, is_active, id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='动态敏感词词库';

CREATE TABLE t_sensitive_word_meta
(
    id         TINYINT  NOT NULL COMMENT '固定主键 1（串行化写事务版本递增，防止并发提交版本号倒挂）',
    version    BIGINT   NOT NULL DEFAULT 1 COMMENT '单调递增词库版本号（任一增删改/启停/导入提交前 +1）',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近变更时间',
    PRIMARY KEY (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='动态敏感词词库全局版本元数据';

INSERT INTO t_sensitive_word_meta (id, version)
VALUES (1, 1);
