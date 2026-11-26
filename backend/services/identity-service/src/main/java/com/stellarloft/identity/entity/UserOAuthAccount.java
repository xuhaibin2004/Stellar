package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 用户第三方 OAuth 绑定实体（t_user_oauth_account）。
 *
 * <p>物理删除（无 deleted 列）：解绑或注销时直接删除记录，立即释放唯一键；
 * 不持久化第三方 access_token，仅保存展示快照字段。
 */
@Getter
@Setter
@TableName("t_user_oauth_account")
public class UserOAuthAccount {

    /** 雪花 ID */
    @TableId
    private Long id;

    /** 所属本系统用户 ID */
    private Long userId;

    /** 第三方平台标识（大写，如 GITHUB） */
    private String provider;

    /** 第三方平台不可变用户 ID（如 GitHub numeric id） */
    private String providerUserId;

    /** 第三方平台用户名 / login（展示快照） */
    private String providerUsername;

    /** 第三方平台已验证邮箱快照（可空） */
    private String providerEmail;

    /** 第三方平台头像 URL 快照（可空） */
    private String providerAvatarUrl;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
