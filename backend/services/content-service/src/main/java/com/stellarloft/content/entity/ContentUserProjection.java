package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 内容域用户只读投影（{@code t_content_user_projection}）。
 *
 * <p>由 identity 的用户变更事件经内部接口写入；content 侧所有「作者是否可见」判断
 * 都查本表，不再跨库 JOIN {@code t_user}。
 */
@Data
@TableName("t_content_user_projection")
public class ContentUserProjection {

    /** 用户 ID：跨域业务主键，由事件携带，不是本域雪花 */
    @TableId(type = IdType.INPUT)
    private Long userId;

    private String username;
    private String nickname;
    private String avatarUrl;
    private String role;
    private String status;
    private Integer deleted;
    private Long version;
    private LocalDateTime updatedAt;
}
