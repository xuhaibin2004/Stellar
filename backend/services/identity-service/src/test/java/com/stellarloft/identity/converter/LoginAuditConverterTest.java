package com.stellarloft.identity.converter;

import com.stellarloft.identity.domain.service.DeviceLabels;
import com.stellarloft.identity.domain.service.IpMask;
import com.stellarloft.identity.entity.LoginAudit;
import com.stellarloft.identity.service.LoginAuditRecorder;
import com.stellarloft.identity.vo.LoginHistoryItem;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code LoginAuditConverter.toHistoryItem} 展示层投影测试：IP 只出脱敏值、
 * 脱敏账号空串归 null、UA 截 120、结果/原因标签全覆盖且未知值原值透传不报错。
 */
class LoginAuditConverterTest {

    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 11, 29, 10, 30);

    @Test
    void buildsHistoryItemThroughRealMasks() {
        LoginAudit row = row(LoginAuditRecorder.SUCCESS, null);
        row.setAccountMasked("a***@example.com");
        row.setClientIp("203.0.113.7");
        row.setUserAgent("Mozilla/5.0 (Windows NT 10.0) AppleWebKit/537.36 Chrome/120.0 Safari/537.36");

        LoginHistoryItem item = LoginAuditConverter.toHistoryItem(row,
                DeviceLabels.of(row.getUserAgent()), IpMask.mask(row.getClientIp()));

        assertThat(item.id()).isEqualTo(row.getId());
        assertThat(item.result()).isEqualTo("SUCCESS");
        assertThat(item.resultLabel()).isEqualTo("登录成功");
        assertThat(item.reason()).isNull();
        assertThat(item.reasonLabel()).isNull();
        assertThat(item.accountMasked()).isEqualTo("a***@example.com");
        assertThat(item.deviceLabel()).isEqualTo("Chrome · Windows");
        assertThat(item.ipMasked()).isEqualTo("203.0.113.*");
        assertThat(item.userAgent()).isEqualTo(row.getUserAgent());
        assertThat(item.createdAt()).isEqualTo(CREATED_AT);
    }

    @Test
    void ipv6KeepsFirstFourGroupsAndUnknownIpYieldsNull() {
        LoginAudit ipv6 = row(LoginAuditRecorder.FAILED, "BAD_CREDENTIALS");
        ipv6.setClientIp("2001:db8:85a3:0:0:8a2e:370:7334");
        assertThat(IpMask.mask(ipv6.getClientIp())).isEqualTo("2001:db8:85a3:0:*");

        LoginAudit unknown = row(LoginAuditRecorder.RATE_LIMITED, "TOO_MANY_REQUESTS");
        unknown.setClientIp("unknown");
        LoginHistoryItem item = LoginAuditConverter.toHistoryItem(unknown,
                DeviceLabels.of(unknown.getUserAgent()), IpMask.mask(unknown.getClientIp()));
        assertThat(item.ipMasked()).isNull();
    }

    @Test
    void blankAccountMaskedAndNullUserAgentNormalizeSafely() {
        LoginAudit row = row(LoginAuditRecorder.FAILED, "REFRESH_TOKEN_REUSE");
        row.setAccountMasked("  ");
        row.setClientIp("203.0.113.7");
        row.setUserAgent(null);

        LoginHistoryItem item = LoginAuditConverter.toHistoryItem(row,
                DeviceLabels.of(row.getUserAgent()), IpMask.mask(row.getClientIp()));

        assertThat(item.accountMasked()).isNull();
        assertThat(item.deviceLabel()).isEqualTo("未知设备");
        assertThat(item.userAgent()).isNull();
        assertThat(item.reasonLabel()).isEqualTo("检测到令牌重放异常");
    }

    @Test
    void truncatesUserAgentTo120Chars() {
        LoginAudit row = row(LoginAuditRecorder.SUCCESS, null);
        row.setUserAgent("u".repeat(300));

        LoginHistoryItem item = LoginAuditConverter.toHistoryItem(row, "未知设备", "203.0.113.*");

        assertThat(item.userAgent()).hasSize(120);
    }

    @Test
    void labelsCoverKnownResultsAndReasonsAndPassUnknownThrough() {
        assertThat(LoginAuditConverter.toHistoryItem(row("FAILED", "BAD_CREDENTIALS"), null, null)
                .reasonLabel()).isEqualTo("账号或密码不正确");
        assertThat(LoginAuditConverter.toHistoryItem(row("FAILED", "TWO_FACTOR_INVALID"), null, null)
                .reasonLabel()).isEqualTo("两步验证码错误");
        assertThat(LoginAuditConverter.toHistoryItem(row("SUCCESS", "TWO_FACTOR_TOTP"), null, null)
                .reasonLabel()).isEqualTo("两步验证（动态口令）");
        assertThat(LoginAuditConverter.toHistoryItem(row("SUCCESS", "TWO_FACTOR_RECOVERY_CODE"), null, null)
                .reasonLabel()).isEqualTo("恢复码验证");
        assertThat(LoginAuditConverter.toHistoryItem(row("SUCCESS", "TWO_FACTOR_ENROLL_COMPLETED"), null, null)
                .reasonLabel()).isEqualTo("两步验证已启用");
        assertThat(LoginAuditConverter.toHistoryItem(row("CHALLENGE", "TWO_FACTOR_REQUIRED"), null, null)
                .reasonLabel()).isEqualTo("等待两步验证");
        assertThat(LoginAuditConverter.toHistoryItem(row("CHALLENGE", "TWO_FACTOR_ENROLL_REQUIRED"), null, null)
                .reasonLabel()).isEqualTo("需先启用两步验证");
        assertThat(LoginAuditConverter.toHistoryItem(row("CHALLENGE", "OAUTH_GITHUB_2FA"), null, null)
                .reasonLabel()).isEqualTo("第三方登录等待两步验证");
        assertThat(LoginAuditConverter.toHistoryItem(row("CHALLENGE", "OAUTH_GITHUB_2FA_ENROLL"), null, null)
                .reasonLabel()).isEqualTo("第三方登录需先启用两步验证");
        assertThat(LoginAuditConverter.toHistoryItem(row("SUCCESS", "OAUTH_GITHUB"), null, null)
                .reasonLabel()).isEqualTo("GitHub 登录");
        assertThat(LoginAuditConverter.toHistoryItem(row("RATE_LIMITED", "TOO_MANY_REQUESTS"), null, null)
                .reasonLabel()).isEqualTo("请求过于频繁");
        assertThat(LoginAuditConverter.toHistoryItem(row("FAILED", "OAUTH_STATE_INVALID"), null, null)
                .reasonLabel()).isEqualTo("第三方登录异常");
        assertThat(LoginAuditConverter.toHistoryItem(row("FAILED", "OAUTH_EMAIL_CONFLICT"), null, null)
                .reasonLabel()).isEqualTo("第三方登录异常");
        // 未知 result / reason 原值透传，绝不 500
        assertThat(LoginAuditConverter.toHistoryItem(row("FUTURE_KIND", "FUTURE_REASON_42"), null, null)
                .resultLabel()).isEqualTo("FUTURE_KIND");
        assertThat(LoginAuditConverter.toHistoryItem(row("FAILED", "FUTURE_REASON_42"), null, null)
                .reasonLabel()).isEqualTo("FUTURE_REASON_42");
        assertThat(LoginAuditConverter.toHistoryItem(row(null, null), null, null)
                .resultLabel()).isNull();
        assertThat(LoginAuditConverter.toHistoryItem(row("SUCCESS", " "), null, null)
                .reasonLabel()).isNull();
    }

    private static LoginAudit row(String result, String reason) {
        LoginAudit row = new LoginAudit();
        row.setId(9L);
        row.setUserId(7L);
        row.setResult(result);
        row.setReason(reason);
        row.setCreatedAt(CREATED_AT);
        return row;
    }
}
