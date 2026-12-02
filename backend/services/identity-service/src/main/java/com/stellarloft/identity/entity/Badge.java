package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 徽章定义（t_badge）。固定小 ID（1–8）由迁移种子提供，便于前端与种子维护。
 *
 * <p>V48 起支持后台 CRUD：{@code is_system=1} 的系统内置徽章（8 枚种子）不可删、
 * 不可改 code、不可停用（防自动发奖规则失效）；{@code is_active=0} 的停用徽章禁止新授予。
 * 逻辑删除（{@code deleted=1}）下 uk_code 仍全局唯一——code 一经创建永久占坑。
 */
@Getter
@Setter
@TableName("t_badge")
public class Badge {

    @TableId
    private Long id;

    /** 程序判定用唯一编码 */
    private String code;

    /** 展示名 */
    private String name;

    /** 获得条件说明 */
    private String description;

    /** 图标字符（emoji） */
    private String icon;

    /** 升序展示 */
    private Integer sortOrder;

    /** 系统内置规则徽章（不可删 / 不可改 code / 不可停用）：1 是 / 0 否（V48 新增） */
    private Integer isSystem;

    /** 是否启用：1 启用 / 0 停用（停用后不可新授予）（V48 新增） */
    private Integer isActive;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 逻辑删除：0 否 / 1 是（V48 新增；@TableLogic 使 MP 查询自动过滤） */
    @TableLogic
    private Integer deleted;
}