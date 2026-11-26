package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;
import com.stellarloft.content.domain.service.ViewerKeys;

/**
 * 帖子按日浏览去重表（t_post_view_daily）。
 *
 * <p>唯一键 (post_id, viewer_key, view_date) 是去重的唯一依据：
 * 插入成功 = 当天首次浏览 → 计数；冲突 = 当天已看过 → 不计数。
 */
@Getter
@Setter
@TableName("t_post_view_daily")
public class PostViewDaily {

    @TableId
    private Long id;

    private Long postId;

    /** u:{userId} 或 g:{sha256(ip)}，见 ViewerKeys */
    private String viewerKey;

    /** 服务器时区（Asia/Shanghai）自然日 */
    private LocalDate viewDate;

    private LocalDateTime createdAt;
}
