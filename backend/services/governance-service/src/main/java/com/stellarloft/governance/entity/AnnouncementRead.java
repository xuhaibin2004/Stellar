package com.stellarloft.governance.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 公告用户已读与弹窗确认记录实体（t_announcement_read）。
 *
 * <p>用户维度小表：唯一键 uk_ann_user 保证读 / 确认幂等（重复插入靠 DuplicateKeyException 吞掉）。
 * 无 {@code @TableLogic}——账号注销时物理删除（{@code purgeUserData}），不存在软删语义。
 */
@Getter
@Setter
@TableName("t_announcement_read")
public class AnnouncementRead {

    @TableId
    private Long id;

    /** 公告 ID（t_announcement.id） */
    private Long announcementId;

    /** 用户 ID */
    private Long userId;

    /** 首次阅读时间 */
    private LocalDateTime readAt;

    /** 强制弹窗确认时间（未弹窗确认时为 NULL） */
    private LocalDateTime acknowledgedAt;
}
