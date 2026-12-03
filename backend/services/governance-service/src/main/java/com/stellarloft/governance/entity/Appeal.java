package com.stellarloft.governance.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 用户申诉工单（t_appeal）。
 *
 * <p><b>没有 {@code @TableLogic}</b>：申诉是治理凭证，只流转状态不删除，也不提供删除接口
 * （与 {@link Report} 同口径）。用户注销时仅把在途工单收敛为 WITHDRAWN，历史终态行保留。
 *
 * <p>{@code targetTitle} / {@code originLogId} / {@code originOperatorId} / {@code originReason}
 * 是提交时的快照：原内容被删、处罚过期或日志被归档后仍可回溯当时的判定依据。
 *
 * <p>{@code pendingGuard} 是并发防重卫兵：在途（PENDING / PROCESSING）写 {@code 1L}，
 * 终态置 {@code null}；配合唯一键 {@code uk_appeal_active_guard} 在 MySQL 与 H2 上都把
 * 「同一用户对同一目标仅一条在途申诉」做到 100% 原子（两者都把含 NULL 的唯一键视为不冲突）。
 */
@Getter
@Setter
@TableName("t_appeal")
public class Appeal {

    @TableId
    private Long id;

    /** 申诉人用户 ID */
    private Long applicantId;

    /** USER_BAN / USER_MUTE / CONTENT_HIDE / CONTENT_REJECT / CONTENT_DELETE */
    private String appealType;

    /** USER / POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT */
    private String targetType;

    /** 账号类 = applicantId；内容类 = 内容 ID */
    private Long targetId;

    /** 跳转父内容 ID（评论→帖子，回答/问题评论→问题，其余 null） */
    private Long contextId;

    /** 提交时目标摘要快照（标题 / 前 80 字 / 昵称），≤200 */
    private String targetTitle;

    /** 关联的最近一条原治理审计日志 ID（t_moderation_log.id） */
    private Long originLogId;

    /** 原处置 / 处罚操作人 ID（回避校验用） */
    private Long originOperatorId;

    /** 提交时原处罚 / 驳回原因快照，≤255 */
    private String originReason;

    /** 用户申诉理由（10–1000 字） */
    private String reason;

    /** 可选举证链接 / 站内路径 JSON 数组字符串（最多 5 条，严禁外链） */
    private String evidenceUrls;

    /** PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN */
    private String status;

    /** 在途哨兵：在途 = 1，终态 = null（配合 uk_appeal_active_guard） */
    private Long pendingGuard;

    /** 审理人用户 ID */
    private Long handledBy;

    /** 审理完成时间 */
    private LocalDateTime handledAt;

    /** 审理结论说明（驳回必填 1–255，通过可选） */
    private String handleNote;

    /** 联动恢复结果：NONE / RESTORED / ALREADY_RESTORED / MANUAL_REQUIRED / FAILED */
    private String restorationStatus;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
