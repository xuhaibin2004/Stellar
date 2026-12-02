package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 标签实体（t_tag）。
 *
 * <p>发帖时自由输入自动创建（可被 {@code stellar.content.tag.auto-create=false} 关闭）；
 * name 在 utf8mb4_0900_ai_ci 排序规则下大小写不敏感唯一；孤立标签（post_count=0）保留，不做清理。
 *
 * <p>标签治理轮次（V51）新增：停用开关 {@code is_active}、简介 {@code description}、更新时间
 * {@code updated_at}。停用口径与 {@code t_board.is_active} 一致：<b>前台不推荐、新内容不能选，
 * 既有内容和旧链接照常可访问</b>（停用 ≠ 删除）。
 *
 * <p>标签关注轮次（V52）新增：关注人数 {@code follower_count}（冗余计数，见字段注释）。
 */
@Getter
@Setter
@TableName("t_tag")
public class Tag {

    private static final int ACTIVE = 1;
    private static final int INACTIVE = 0;

    @TableId
    private Long id;

    /** 标签名 */
    private String name;

    /** 关联已发布帖子数（发布 +1 / 删除 -1） */
    private Integer postCount;

    /** 关联已发布问题数（提问 +1 / 删除问题 -1） */
    private Integer questionCount;

    /**
     * 关注人数（关注 +1 / 取关 -1；合并与账号清理时用 COUNT 重算防漂移；标签关注轮次 V52 新增）。
     *
     * <p>冗余计数，读路径直接取列，不做实时 COUNT（关注列表与标签详情都在热路径上）。
     */
    private Integer followerCount;

    /** 1 启用 / 0 停用：前台不推荐、新内容不可选，既有内容仍可访问（标签治理轮次新增） */
    private Integer isActive;

    /** 标签简介（管理员维护，可空；标签治理轮次新增） */
    private String description;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 是否启用；历史数据与未初始化实体按启用处理（列默认值为 1） */
    public boolean active() {
        return isActive == null || isActive == ACTIVE;
    }

    /** 启停：幂等，重复设置同一状态不报错 */
    public void activate(boolean active) {
        this.isActive = active ? ACTIVE : INACTIVE;
    }

    /**
     * 新内容选标签时必须启用。
     *
     * @throws BizException {@link ErrorCode#STATE_NOT_ALLOWED}（409/20005）
     */
    public void requireActive() {
        if (!active()) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "标签「" + name + "」已停用，请更换");
        }
    }
}
