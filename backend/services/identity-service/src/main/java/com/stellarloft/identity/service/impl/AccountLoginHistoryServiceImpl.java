package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.converter.LoginAuditConverter;
import com.stellarloft.identity.domain.service.DeviceLabels;
import com.stellarloft.identity.domain.service.IpMask;
import com.stellarloft.identity.entity.LoginAudit;
import com.stellarloft.identity.map.LoginAuditMapper;
import com.stellarloft.identity.service.AccountLoginHistoryService;
import com.stellarloft.identity.service.LoginAuditRecorder;
import com.stellarloft.identity.vo.LoginHistoryItem;
import com.stellarloft.identity.vo.LoginHistoryResponse;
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

/**
 * 登录历史自主查询（读取端）：只查当前用户自己的 {@code t_login_audit} 行。
 *
 * <p>隐私纪律（与 {@code AccountSessionServiceImpl} 同口径）：不提供 account_masked 筛选
 * （脱敏账号存在跨账号碰撞，且限流 / 不存在账号的记录 user_id 本就为 NULL，按账号反查会越权）；
 * {@code client_ip} 绝不进响应与日志，统一经 {@code IpMask.mask} 脱敏后返回。
 */
@Slf4j
@Service
public class AccountLoginHistoryServiceImpl implements AccountLoginHistoryService {

    private static final Set<String> ALLOWED_RESULTS = Set.of(
            LoginAuditRecorder.SUCCESS, LoginAuditRecorder.FAILED, LoginAuditRecorder.BLOCKED,
            LoginAuditRecorder.CHALLENGE, LoginAuditRecorder.RATE_LIMITED);

    private final LoginAuditMapper loginAuditMapper;
    private final Clock clock;
    private final int retentionDays;

    @Autowired
    public AccountLoginHistoryServiceImpl(LoginAuditMapper loginAuditMapper,
            @Value("${stellar.audit.login-retention-days:30}") int retentionDays) {
        this(loginAuditMapper, retentionDays, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    AccountLoginHistoryServiceImpl(LoginAuditMapper loginAuditMapper, int retentionDays, Clock clock) {
        this.loginAuditMapper = loginAuditMapper;
        this.retentionDays = retentionDays;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public LoginHistoryResponse list(Long userId, int page, int pageSize, String result, Integer days) {
        if (StringUtils.hasText(result) && !ALLOWED_RESULTS.contains(result)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "result 筛选值不合法");
        }
        Integer effectiveDays = days == null ? null : Math.min(days, retentionDays);
        LocalDateTime cutoff = effectiveDays == null ? null : LocalDateTime.now(clock).minusDays(effectiveDays);

        LambdaQueryWrapper<LoginAudit> wrapper = new LambdaQueryWrapper<LoginAudit>()
                .eq(LoginAudit::getUserId, userId)
                .eq(StringUtils.hasText(result), LoginAudit::getResult, result)
                .ge(cutoff != null, LoginAudit::getCreatedAt, cutoff)
                .orderByDesc(LoginAudit::getCreatedAt)
                .orderByDesc(LoginAudit::getId);
        Page<LoginAudit> pageResult = loginAuditMapper.selectPage(new Page<>(page, pageSize), wrapper);

        List<LoginHistoryItem> items = pageResult.getRecords().stream()
                .map(row -> LoginAuditConverter.toHistoryItem(row,
                        DeviceLabels.of(row.getUserAgent()), IpMask.mask(row.getClientIp())))
                .toList();
        // 只打 userId / 分页参数 / 总数，绝不打 IP、UA 或账号
        log.info("登录历史查询: userId={}, page={}, pageSize={}, total={}",
                userId, page, pageSize, pageResult.getTotal());
        return new LoginHistoryResponse(items, (int) pageResult.getTotal(),
                (int) pageResult.getCurrent(), (int) pageResult.getSize(), retentionDays);
    }
}
