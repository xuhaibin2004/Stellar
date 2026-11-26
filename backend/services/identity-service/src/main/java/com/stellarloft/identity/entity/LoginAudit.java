package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 登录审计实体（t_login_audit）。
 *
 * <p>保密纪律：<b>只存脱敏账号</b>（{@code a***@example.com} / {@code 138****5678} / {@code st***}），
 * 绝不存明文账号、密码、令牌或验证码；{@code clientIp} 存完整值仅用于取证，
 * 不返回给前端、不打印进日志。
 */
@Getter
@Setter
@TableName("t_login_audit")
public class LoginAudit {

    @TableId
    private Long id;

    /** 命中的用户 ID；账号不存在时为 null（不因「查不到用户」而丢审计） */
    private Long userId;

    /** 脱敏账号（最多 64 字符） */
    private String accountMasked;

    /** SUCCESS / FAILED / BLOCKED / CHALLENGE / RATE_LIMITED */
    private String result;

    /** 细分原因（错误码名或业务原因），可为空 */
    private String reason;

    /** 客户端 IP（最长 45，兼容 IPv6） */
    private String clientIp;

    /** 截断后的 User-Agent（最多 255） */
    private String userAgent;

    private LocalDateTime createdAt;
}
