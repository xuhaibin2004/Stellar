package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import com.stellarloft.identity.api.ReputationAction;

/**
 * 声望明细账本（t_reputation_log）。
 *
 * <p>只增不改：每次声望<b>实际变更</b>（受 0 下限截断后）写一行，applied=0 不写行。
 * 硬不变量：任意用户 {@code SUM(delta) == t_user.reputation}——下标写「实际值」而不是名义值，
 * 是这条不变量成立的前提。target 为前端跳转用，可为空（无目标的动作）。
 */
@Getter
@Setter
@TableName("t_reputation_log")
public class ReputationLog {

    @TableId
    private Long id;

    /** 声望归属用户 ID */
    private Long userId;

    /** 动作，见 {@code common/reputation/ReputationAction} 枚举名 */
    private String action;

    /** 实际变更值（截断后；正负皆可） */
    private Integer delta;

    /** 目标类型：POST / QUESTION / ANSWER；无目标为 NULL */
    private String targetType;

    /** 目标内容 ID；无目标为 NULL */
    private Long targetId;

    /** 操作人用户 ID；自动声望事件为 NULL，仅 ADMIN_ADJUST 写入（V48 新增，公开明细严禁返回） */
    private Long operatorId;

    /** 管理员人工调分原因；自动声望事件为 NULL（V48 新增，公开明细严禁返回） */
    private String reason;

    private LocalDateTime createdAt;
}
