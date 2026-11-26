package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 徽章定义（t_badge）。固定小 ID（1–8）由迁移种子提供，便于前端与种子维护。
 *
 * <p>定义是静态数据，本轮无后台管理；新增徽章需要新迁移 + 新判定代码。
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
}