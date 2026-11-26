package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 用户刷新令牌实体（t_user_token）。
 * 只存 SHA-256 哈希，不存明文；user_agent / ip 为后续“登录设备管理”预留。
 */
@Getter
@Setter
@TableName("t_user_token")
public class UserToken {

    @TableId
    private Long id;

    private Long userId;

    /** SHA-256(refresh token) 十六进制 */
    private String tokenHash;

    private String userAgent;

    private String ip;

    /** 客户端生成的设备标识（X-Device-Id，最长 64） */
    private String deviceId;

    /** 会话家族 ID：同一登录设备在 refresh 轮换后保持不变，用于吊销该设备的 access token */
    private String sessionId;

    /** 最近一次使用（签发 / 刷新 / 登出）时间 */
    private LocalDateTime lastUsedAt;

    private LocalDateTime expiresAt;

    /** 吊销时间（登出或轮换时写入） */
    private LocalDateTime revokedAt;

    /** 吊销原因：ROTATED / LOGOUT / SESSION_REVOKED / ALL；历史行为 null */
    private String revokedReason;

    private LocalDateTime createdAt;
}
