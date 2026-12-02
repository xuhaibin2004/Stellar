package com.stellarloft.identity.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.vo.AdminLoginAuditItem;

import java.time.LocalDateTime;

/**
 * 后台登录审计检索（仅 ADMIN）：用于排查账号被盗、同 IP / 同脱敏账号的集中试错，
 * 以及 {@code user_id IS NULL} 的不存在账号探测与 IP 限流拦截流水。
 *
 * <p>隐私纪律：响应与日志绝不出现明文 {@code client_ip}（{@code clientIp} 参数仅用于精确反查过滤，
 * 命中 V26 的 idx_ip_time）；{@code accountMasked} 仅支持精确或右前缀匹配（禁止通配符，
 * 命中 idx_account_time）。时间窗默认近 7 天，跨度不得超过审计保留窗口
 * {@code stellar.audit.login-retention-days}（更早的记录已被定时清理）。
 */
public interface AdminLoginAuditService {

    /**
     * 分页检索全站登录审计。
     *
     * @param userId        可选：筛选指定用户的登录轨迹
     * @param unmatchedOnly 为 true 时筛选 {@code user_id IS NULL}（撞库探测 / 未知账号），与 userId 互斥
     * @param result        可选：白名单 SUCCESS / FAILED / BLOCKED / CHALLENGE / RATE_LIMITED
     * @param reason        可选：细分原因精确匹配（如 BAD_CREDENTIALS、REFRESH_TOKEN_REUSE）
     * @param clientIp      可选：完整 IP 精确反查（只作过滤条件，绝不回显）
     * @param accountMasked 可选：脱敏账号精确 / 右前缀匹配（禁止 % 与 _ 通配符）
     * @param from          可选：起始时间（ISO-8601）；未传默认 to - 7 天
     * @param to            可选：截止时间（ISO-8601）；未传默认当前时间
     */
    PageResult<AdminLoginAuditItem> page(Long userId, boolean unmatchedOnly, String result, String reason,
            String clientIp, String accountMasked, LocalDateTime from, LocalDateTime to, int page, int pageSize);
}
