package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.converter.LoginAuditConverter;
import com.stellarloft.identity.domain.service.DeviceLabels;
import com.stellarloft.identity.domain.service.IpMask;
import com.stellarloft.identity.entity.LoginAudit;
import com.stellarloft.identity.map.LoginAuditMapper;
import com.stellarloft.identity.service.AdminLoginAuditService;
import com.stellarloft.identity.service.LoginAuditRecorder;
import com.stellarloft.identity.vo.AdminLoginAuditItem;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 后台登录审计检索（读取端，仅 ADMIN）：排查账号被盗、同 IP / 同脱敏账号集中试错，
 * 以及 {@code user_id IS NULL} 的不存在账号探测与限流拦截流水（用户自助查询永远看不到）。
 *
 * <p>隐私纪律（与 {@link AccountLoginHistoryServiceImpl} 同口径）：响应与日志绝不出现明文
 * {@code client_ip}——{@code clientIp} 参数仅用于精确反查过滤；{@code accountMasked} 仅支持
 * 精确 / 右前缀匹配（禁止通配符，命中 V26 的 idx_account_time，杜绝前导 % 全表扫）。
 */
@Slf4j
@Service
public class AdminLoginAuditServiceImpl implements AdminLoginAuditService {

    private static final Set<String> ALLOWED_RESULTS = Set.of(
            LoginAuditRecorder.SUCCESS, LoginAuditRecorder.FAILED, LoginAuditRecorder.BLOCKED,
            LoginAuditRecorder.CHALLENGE, LoginAuditRecorder.RATE_LIMITED);

    /** clientIp 仅允许 IPv4 / IPv6 字符（数字、十六进制、点、冒号），过滤串绝不进 LIKE 或日志 */
    private static final Pattern CLIENT_IP_PATTERN = Pattern.compile("[0-9A-Fa-f.:]{1,45}");

    /** 未显式传时间窗时的默认回溯天数 */
    private static final int DEFAULT_WINDOW_DAYS = 7;

    private final LoginAuditMapper loginAuditMapper;
    private final Clock clock;
    private final int retentionDays;

    @Autowired
    public AdminLoginAuditServiceImpl(LoginAuditMapper loginAuditMapper,
            @Value("${stellar.audit.login-retention-days:30}") int retentionDays) {
        this(loginAuditMapper, retentionDays, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    AdminLoginAuditServiceImpl(LoginAuditMapper loginAuditMapper, int retentionDays, Clock clock) {
        this.loginAuditMapper = loginAuditMapper;
        this.retentionDays = retentionDays;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<AdminLoginAuditItem> page(Long userId, boolean unmatchedOnly, String result, String reason,
            String clientIp, String accountMasked, LocalDateTime from, LocalDateTime to, int page, int pageSize) {
        if (userId != null && unmatchedOnly) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "userId 与 unmatchedOnly 不能同时传入");
        }
        if (StringUtils.hasText(result) && !ALLOWED_RESULTS.contains(result)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "result 筛选值不合法");
        }
        String effectiveIp = StringUtils.hasText(clientIp) ? clientIp.trim() : null;
        if (effectiveIp != null && !CLIENT_IP_PATTERN.matcher(effectiveIp).matches()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "clientIp 格式不合法");
        }
        String effectiveMasked = StringUtils.hasText(accountMasked) ? accountMasked.trim() : null;
        if (effectiveMasked != null
                && (effectiveMasked.contains("%") || effectiveMasked.contains("_") || effectiveMasked.contains("\\"))) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "accountMasked 不支持通配符，仅支持精确或右前缀匹配");
        }

        LocalDateTime effectiveTo = to != null ? to : LocalDateTime.now(clock);
        LocalDateTime effectiveFrom = from != null ? from : effectiveTo.minusDays(DEFAULT_WINDOW_DAYS);
        if (from != null && to != null && from.isAfter(to)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "from 不能晚于 to");
        }
        // 区间跨度不得超过审计保留窗口（更早的记录已被 IdentityDataCleanupJob 定时清理，查了也是空）
        if (effectiveFrom.plusDays(retentionDays).isBefore(effectiveTo)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "查询区间超出审计保留窗口（最多 " + retentionDays + " 天）");
        }

        LambdaQueryWrapper<LoginAudit> wrapper = new LambdaQueryWrapper<LoginAudit>()
                .eq(userId != null, LoginAudit::getUserId, userId)
                .isNull(unmatchedOnly, LoginAudit::getUserId)
                .eq(StringUtils.hasText(result), LoginAudit::getResult, result)
                .eq(StringUtils.hasText(reason), LoginAudit::getReason, reason == null ? null : reason.trim())
                .eq(effectiveIp != null, LoginAudit::getClientIp, effectiveIp)
                .likeRight(effectiveMasked != null, LoginAudit::getAccountMasked, effectiveMasked)
                .ge(LoginAudit::getCreatedAt, effectiveFrom)
                .le(LoginAudit::getCreatedAt, effectiveTo)
                .orderByDesc(LoginAudit::getCreatedAt)
                .orderByDesc(LoginAudit::getId);
        Page<LoginAudit> pageResult = loginAuditMapper.selectPage(new Page<>(page, pageSize), wrapper);

        List<AdminLoginAuditItem> items = pageResult.getRecords().stream()
                .map(row -> LoginAuditConverter.toAdminItem(row,
                        DeviceLabels.of(row.getUserAgent()), IpMask.mask(row.getClientIp())))
                .toList();
        // 只打分页与总数，绝不打 IP、UA、脱敏账号或筛选值原文
        log.info("后台登录审计查询: page={}, pageSize={}, total={}", page, pageSize, pageResult.getTotal());
        return new PageResult<>(items, (int) pageResult.getTotal(),
                (int) pageResult.getCurrent(), (int) pageResult.getSize());
    }
}
