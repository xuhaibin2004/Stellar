package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 标签别名实体（t_tag_alias，标签治理轮次新增）。
 *
 * <p>别名只能指向<b>规范标签</b>（{@code tag_id} 引用 {@code t_tag.id}），不形成链；
 * 合并时源标签名会自动变成目标标签的别名（{@link #SOURCE_MERGE}），源标签原有别名整体改指向目标。
 * 别名与标签名的命名空间互斥由应用层保证（同一事务内同时查两张表），库里只有
 * {@code uk_tag_alias} 这一道兜底。
 */
@Getter
@Setter
@TableName("t_tag_alias")
public class TagAlias {

    /** 管理员手工添加 */
    public static final String SOURCE_MANUAL = "MANUAL";

    /** 合并时由被合并掉的源标签名自动生成 */
    public static final String SOURCE_MERGE = "MERGE";

    @TableId
    private Long id;

    /** 别名；utf8mb4_0900_ai_ci 下唯一键不区分大小写，与 t_tag.name 同口径 */
    private String alias;

    /** 指向的规范标签 ID */
    private Long tagId;

    /** MANUAL / MERGE */
    private String source;

    /** source=MERGE 时记录被合并掉的源标签 ID（旧链接溯源用） */
    private Long mergedFromTagId;

    /** 操作管理员 ID；系统自动生成时为 NULL */
    private Long createdBy;

    private LocalDateTime createdAt;
}
