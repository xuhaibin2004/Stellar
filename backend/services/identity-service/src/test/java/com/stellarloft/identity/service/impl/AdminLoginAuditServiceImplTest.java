package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.entity.LoginAudit;
import com.stellarloft.identity.map.LoginAuditMapper;
import com.stellarloft.identity.service.LoginAuditRecorder;
import com.stellarloft.identity.vo.AdminLoginAuditItem;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 后台登录审计检索的校验链（互斥 / 白名单 / 时间窗上限）与脱敏装配。
 * SQL 语义由 {@link AdminLoginAuditSqlTest} 在 H2 真实 SQL 层验证，这里只验编排与纪律。
 */
class AdminLoginAuditServiceImplTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private LoginAuditMapper loginAuditMapper;
    private AdminLoginAuditServiceImpl service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), LoginAudit.class);
        loginAuditMapper = mock(LoginAuditMapper.class);
        service = new AdminLoginAuditServiceImpl(loginAuditMapper, 30,
                Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
    }

    @Test
    void userIdAndUnmatchedOnlyAreMutuallyExclusive() {
        assertThatThrownBy(() -> page(42L, true, null, null, null, null, null, null))
                .isInstanceOf(BizException.class)
                .hasMessage("userId 与 unmatchedOnly 不能同时传入")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(loginAuditMapper, never()).selectPage(any(), any());
    }

    @Test
    void resultOutsideWhitelistIsRejected() {
        assertThatThrownBy(() -> page(null, false, "OK", null, null, null, null, null))
                .isInstanceOf(BizException.class)
                .hasMessage("result 筛选值不合法");
        verify(loginAuditMapper, never()).selectPage(any(), any());
    }

    @Test
    void whitelistedResultsAreAccepted() {
        stubPageWith(List.of());
        for (String result : List.of(LoginAuditRecorder.SUCCESS, LoginAuditRecorder.FAILED,
                LoginAuditRecorder.BLOCKED, LoginAuditRecorder.CHALLENGE, LoginAuditRecorder.RATE_LIMITED)) {
            PageResult<AdminLoginAuditItem> response = page(null, false, result, null, null, null, null, null);
            assertThat(response.total()).isZero();
        }
    }

    @Test
    void malformedClientIpIsRejected() {
        assertThatThrownBy(() -> page(null, false, null, null, "203.0.113.7; DROP TABLE t_login_audit", null, null, null))
                .isInstanceOf(BizException.class)
                .hasMessage("clientIp 格式不合法");
        assertThatThrownBy(() -> page(null, false, null, null, "not-an-ip", null, null, null))
                .isInstanceOf(BizException.class)
                .hasMessage("clientIp 格式不合法");
        verify(loginAuditMapper, never()).selectPage(any(), any());
    }

    @Test
    void wildcardsInAccountMaskedAreRejected() {
        assertThatThrownBy(() -> page(null, false, null, null, null, "138%", null, null))
                .isInstanceOf(BizException.class)
                .hasMessage("accountMasked 不支持通配符，仅支持精确或右前缀匹配");
        assertThatThrownBy(() -> page(null, false, null, null, null, "a_b@x.com", null, null))
                .isInstanceOf(BizException.class)
                .hasMessage("accountMasked 不支持通配符，仅支持精确或右前缀匹配");
        verify(loginAuditMapper, never()).selectPage(any(), any());
    }

    @Test
    void fromAfterToIsRejected() {
        assertThatThrownBy(() -> page(null, false, null, null, null, null, NOW, NOW.minusDays(1)))
                .isInstanceOf(BizException.class)
                .hasMessage("from 不能晚于 to");
        verify(loginAuditMapper, never()).selectPage(any(), any());
    }

    @Test
    void windowBeyondRetentionIsRejected() {
        assertThatThrownBy(() -> page(null, false, null, null, null, null, NOW.minusDays(31), NOW))
                .isInstanceOf(BizException.class)
                .hasMessage("查询区间超出审计保留窗口（最多 30 天）");
        verify(loginAuditMapper, never()).selectPage(any(), any());
    }

    @Test
    void windowExactlyAtRetentionBoundaryIsAllowed() {
        stubPageWith(List.of());

        PageResult<AdminLoginAuditItem> response = page(null, false, null, null, null, null, NOW.minusDays(30), NOW);

        assertThat(response.total()).isZero();
        verify(loginAuditMapper).selectPage(any(), any());
    }

    @Test
    void responseAssemblesMaskedFieldsWithoutPlaintextIp() {
        LoginAudit row = new LoginAudit();
        row.setId(900L);
        row.setUserId(null);
        row.setAccountMasked("a***@example.com");
        row.setResult(LoginAuditRecorder.RATE_LIMITED);
        row.setReason("TOO_MANY_REQUESTS");
        row.setClientIp("203.0.113.9");
        row.setUserAgent("Mozilla/5.0 ".repeat(15));
        row.setCreatedAt(NOW.minusHours(1));
        stubPageWith(List.of(row));

        PageResult<AdminLoginAuditItem> response = page(null, true, null, null, null, null, null, null);

        assertThat(response.total()).isEqualTo(1);
        AdminLoginAuditItem item = response.list().get(0);
        assertThat(item.id()).isEqualTo(900L);
        assertThat(item.userId()).isNull();
        assertThat(item.result()).isEqualTo(LoginAuditRecorder.RATE_LIMITED);
        assertThat(item.resultLabel()).isEqualTo("请求过于频繁");
        assertThat(item.reasonLabel()).isEqualTo("请求过于频繁");
        // 明文 client_ip 绝不进响应，只回脱敏值
        assertThat(item.ipMasked()).isEqualTo("203.0.113.*");
        assertThat(item.deviceLabel()).isNotBlank();
        assertThat(item.userAgent().length()).isLessThanOrEqualTo(120);
        assertThat(item.accountMasked()).isEqualTo("a***@example.com");
    }

    private PageResult<AdminLoginAuditItem> page(Long userId, boolean unmatchedOnly, String result, String reason,
            String clientIp, String accountMasked, LocalDateTime from, LocalDateTime to) {
        return service.page(userId, unmatchedOnly, result, reason, clientIp, accountMasked, from, to, 1, 10);
    }

    private void stubPageWith(List<LoginAudit> records) {
        doAnswer(invocation -> {
            Page<LoginAudit> page = invocation.getArgument(0);
            page.setRecords(records);
            page.setTotal(records.size());
            return page;
        }).when(loginAuditMapper).selectPage(any(Page.class), any());
    }
}
