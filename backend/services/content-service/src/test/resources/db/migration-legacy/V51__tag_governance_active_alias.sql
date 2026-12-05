-- =============================================================
-- V51：标签治理（停用开关 + 描述 + 更新时间 + 别名表）
-- 背景：t_tag 只能由发帖 / 提问自由输入自动创建，后台只有分页 / 改名 / 合并 / 删除空标签；
--       没有状态列、没有别名表。合并会物理删除源标签，源标签名之后又能被用户重新自动创建，
--       碎片化会反复出现。
-- 只增不改；历史标签默认启用；别名命名空间与 t_tag.name 互斥（由应用层保证，见设计文档 5.3）。
-- 使用独立 ALTER TABLE 语句，兼容 MySQL 8.0 与 H2 MODE=MySQL。
-- 注意：idx_tag_active_hot 不写索引级 COMMENT——H2 2.3.x 的 ALTER TABLE ... ADD KEY 不支持
--       索引级注释（42000），与 V50 的既有取舍一致；列级 COMMENT 全部保留。
-- =============================================================

-- 1) 停用开关：与 t_board.is_active / t_badge.is_active 同口径（1 启用 / 0 停用）
ALTER TABLE t_tag
    ADD COLUMN is_active TINYINT NOT NULL DEFAULT 1
        COMMENT '1 启用 / 0 停用：前台不推荐、新内容不可选，既有内容与旧链接仍可访问' AFTER question_count;

-- 2) 标签简介（管理员维护，可空）
ALTER TABLE t_tag
    ADD COLUMN description VARCHAR(200) NULL COMMENT '标签简介（管理员维护，可空）' AFTER is_active;

-- 3) 更新时间（新建 / 改名 / 启停 / 合并迁移后自动刷新）
ALTER TABLE t_tag
    ADD COLUMN updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
        COMMENT '更新时间' AFTER created_at;

-- 4) 热门标签 / 联想只取启用标签
ALTER TABLE t_tag
    ADD KEY idx_tag_active_hot (is_active, post_count, question_count);

-- 5) 别名表：输入别名时归一到规范标签；别名只能指向 t_tag（不形成链，见设计文档 5.3 I2）
CREATE TABLE t_tag_alias
(
    id                 BIGINT      NOT NULL COMMENT '雪花 ID',
    alias              VARCHAR(20) NOT NULL COMMENT '别名；utf8mb4_0900_ai_ci 下唯一键不区分大小写，与 t_tag.name 同口径',
    tag_id             BIGINT      NOT NULL COMMENT '指向的规范标签 ID',
    source             VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL（管理员添加）/ MERGE（合并时由源标签名自动生成）',
    merged_from_tag_id BIGINT      NULL COMMENT 'source=MERGE 时记录被合并掉的源标签 ID（旧链接溯源用）',
    created_by         BIGINT      NULL COMMENT '操作管理员 ID',
    created_at         DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_alias (alias),
    KEY idx_tag_alias_tag (tag_id),
    KEY idx_tag_alias_merged_from (merged_from_tag_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='标签别名（输入别名时归一到规范标签）';
