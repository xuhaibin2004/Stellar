package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 回答投票（t_answer_vote）。镜像 t_post_like：物理删除、无逻辑删除列；value 1/-1。
 *
 * <p>唯一键 (answer_id, user_id) 保证一人一票；切换投票是同行的 value UPDATE，
 * 取消是物理删除，便于再次投票。投票记录没有审计价值，不加 deleted 列。
 */
@Getter
@Setter
@TableName("t_answer_vote")
public class AnswerVote {

    @TableId
    private Long id;

    private Long answerId;

    private Long userId;

    /** 投票值：1 赞同 / -1 反对（value 在 MySQL 8 是非保留关键字，显式映射更稳妥） */
    @TableField("value")
    private Integer value;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}