package com.stellarloft.governance.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import com.stellarloft.moderation.api.ModerationAction;

/**
 * 治理操作日志（t_moderation_log）。
 *
 * <p>只增不改：无更新与删除接口，仅 ADMIN 可查。与业务动作同一事务写入，
 * 写日志失败则动作回滚（严格审计优先）。
 */
@Getter
@Setter
@TableName("t_moderation_log")
public class ModerationLog {

    @TableId
    private Long id;

    private Long operatorId;

    /** 见 {@link com.stellarloft.moderation.api.ModerationAction} */
    private String action;

    /** POST / COMMENT / QUESTION / ANSWER / USER / REPORT */
    private String targetType;

    private Long targetId;

    /** 原因 / 备注 / 结果摘要，≤500 */
    private String detail;

    /** PENDING / SUCCESS / FAILED / UNKNOWN */
    private String status;

    /** 失败/未知原因，≤255 */
    private String error;

    private LocalDateTime createdAt;
}
