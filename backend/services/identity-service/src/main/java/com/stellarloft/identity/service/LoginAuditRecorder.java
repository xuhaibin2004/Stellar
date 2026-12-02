package com.stellarloft.identity.service;

import com.stellarloft.common.util.AccountMask;
import com.stellarloft.identity.converter.LoginAuditConverter;
import com.stellarloft.identity.map.LoginAuditMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 登录审计记录器。
 *
 * <p>三条纪律：
 * <ol>
 *   <li><b>只落脱敏账号</b>：明文账号、密码、令牌、验证码一律不进表；</li>
 *   <li><b>fail-open</b>：审计写失败（表未建、库抖动）只记一条 WARN，绝不让登录失败——
 *       审计是取证能力，不该成为可用性的单点；</li>
 *   <li><b>日志不带账号/IP</b>：WARN 只写结果与原因，避免日志变成第二个明文出口。</li>
 * </ol>
 */
@Slf4j
@Component
public class LoginAuditRecorder {

    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";
    public static final String BLOCKED = "BLOCKED";
    public static final String CHALLENGE = "CHALLENGE";
    public static final String RATE_LIMITED = "RATE_LIMITED";

    private final LoginAuditMapper loginAuditMapper;
    private final Clock clock;

    @Autowired
    public LoginAuditRecorder(LoginAuditMapper loginAuditMapper) {
        this(loginAuditMapper, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    LoginAuditRecorder(LoginAuditMapper loginAuditMapper, Clock clock) {
        this.loginAuditMapper = loginAuditMapper;
        this.clock = clock;
    }

    /**
     * 记录一条登录审计。
     *
     * @param userId   命中的用户 ID，可为 null（账号不存在 / 被限流）
     * @param account  原始账号，内部会脱敏后再落库
     * @param result   {@link #SUCCESS} / {@link #FAILED} / {@link #BLOCKED} / {@link #CHALLENGE} / {@link #RATE_LIMITED}
     * @param reason   细分原因（错误码名或业务原因），可为 null
     * @param clientIp 客户端 IP，可为 null（写入 unknown）
     * @param userAgent 原始 UA，内部会截断
     */
    public void record(Long userId, String account, String result, String reason,
                       String clientIp, String userAgent) {
        try {
            loginAuditMapper.insert(LoginAuditConverter.toEntity(
                    userId,
                    AccountMask.mask(account),
                    result,
                    reason,
                    clientIp == null || clientIp.isBlank() ? "unknown" : clientIp,
                    userAgent,
                    LocalDateTime.now(clock)));
        } catch (RuntimeException e) {
            // 不打印账号 / IP / 堆栈消息里的 SQL 参数，只留结果与异常类型
            log.warn("登录审计写入失败（不影响登录）: result={}, reason={}, err={}",
                    result, reason, e.getClass().getSimpleName());
        }
    }
}
