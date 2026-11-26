package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 问题按日浏览去重（t_question_view_daily）。
 *
 * <p>与 t_post_view_daily 同构但独立建表（语义清晰优先；清理任务统一在后续轮次考虑）。
 * 唯一键冲突即「当天已看过」。
 */
@Getter
@Setter
@TableName("t_question_view_daily")
public class QuestionViewDaily {

    @TableId
    private Long id;

    private Long questionId;

    /** 查看者标识：u:{userId} 或 g:{sha256(ip) 十六进制小写} */
    private String viewerKey;

    /** 服务器时区（Asia/Shanghai）自然日 */
    private LocalDate viewDate;

    private LocalDateTime createdAt;
}