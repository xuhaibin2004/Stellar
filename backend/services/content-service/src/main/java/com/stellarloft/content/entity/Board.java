package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 板块实体（t_board）。
 *
 * <p>种子数据固定小 ID（1-5）；管理入口由审核运营轮次新增（创建 / 编辑 / 停用，仅 ADMIN）。
 * post_count / question_count 由板块网关的原子计数方法维护，不在此处计算。
 *
 * <p>实体不使用 {@code @Data}（同 User 的取舍）。启停状态机与「可发布性」判断收敛在本类，
 * 避免同一规则散落在多个 Executor 里。
 */
@Getter
@Setter
@TableName("t_board")
public class Board {

    private static final int ACTIVE = 1;
    private static final int INACTIVE = 0;

    @TableId
    private Long id;

    /** URL 标识，如 backend；创建后不可变（URL 稳定性） */
    private String slug;

    /** 展示名 */
    private String name;

    /** 板块简介 */
    private String description;

    /** 升序展示 */
    private Integer sortOrder;

    /** 1 启用 / 0 停用：停用后前台不可见、新内容不可选，既有内容仍可访问（审核运营轮次新增） */
    private Integer isActive;

    /** 已发布帖子数（发布 +1 / 删除 -1） */
    private Integer postCount;

    /** 已发布问题数（提问 +1 / 删除问题 -1）；与 post_count 分开维护 */
    private Integer questionCount;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /**
     * 新建板块：启用状态、计数归零。
     *
     * <p>入参须已由 {@code BoardPolicy} 校验/规范化；本方法只负责装配初始状态。
     */
    public static Board create(String slug, String name, String description, int sortOrder) {
        Board board = new Board();
        board.slug = slug;
        board.name = name;
        board.description = description;
        board.sortOrder = sortOrder;
        board.isActive = ACTIVE;
        board.postCount = 0;
        board.questionCount = 0;
        return board;
    }

    public boolean active() {
        return isActive != null && isActive == ACTIVE;
    }

    /**
     * 停用板块：前台不可见、新内容不可选。
     *
     * <p>既有内容仍可访问（详情页走 {@code findById}，不过滤启停），这是刻意的口径差异。
     *
     * @throws BizException {@link ErrorCode#STATE_NOT_ALLOWED}
     */
    public void requireActive() {
        if (!active()) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "板块已停用");
        }
    }

    /** 编辑资料：不接收 slug（创建后不可改） */
    public void updateProfile(String name, String description, int sortOrder) {
        this.name = name;
        this.description = description;
        this.sortOrder = sortOrder;
    }

    /** 启停：幂等，重复设置同一状态不报错 */
    public void activate(boolean active) {
        this.isActive = active ? ACTIVE : INACTIVE;
    }
}
