package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.entity.LoginAudit;
import com.stellarloft.identity.map.LoginAuditMapper;
import com.stellarloft.identity.service.LoginAuditRecorder;
import com.stellarloft.identity.vo.LoginHistoryResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AccountLoginHistoryServiceImplTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final LoginAuditMapper mapper = mock(LoginAuditMapper.class);
    private AccountLoginHistoryServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AccountLoginHistoryServiceImpl(mapper, 7,
                Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
    }

    @Test
    void rejectsResultOutsideWhitelistWithoutTouchingMapper() {
        assertThatThrownBy(() -> service.list(7L, 1, 10, "HACK", null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED))
                .hasMessage("result 筛选值不合法");
        verifyNoInteractions(mapper);
    }

    @Test
    @SuppressWarnings("unchecked")
    void paginationParamsReachMapperAsPage() {
        when(mapper.selectPage(any(), any())).thenAnswer(inv -> new Page<LoginAudit>());

        service.list(7L, 2, 20, "FAILED", 30);

        ArgumentCaptor<Page<LoginAudit>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        verify(mapper).selectPage(pageCaptor.capture(), any());
        assertThat(pageCaptor.getValue().getCurrent()).isEqualTo(2L);
        assertThat(pageCaptor.getValue().getSize()).isEqualTo(20L);
    }

    @Test
    void mapsPageIntoResponseAndMasksPerRow() {
        Page<LoginAudit> pageResult = new Page<>(2, 20);
        pageResult.setTotal(11L);
        pageResult.setRecords(List.of(
                audit(100L, LoginAuditRecorder.SUCCESS, null, "a***@example.com",
                        "203.0.113.7",
                        "Mozilla/5.0 (Windows NT 10.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"),
                audit(101L, LoginAuditRecorder.BLOCKED, "ACCOUNT_DISABLED", "",
                        "unknown", null)));
        when(mapper.selectPage(any(), any())).thenAnswer(inv -> pageResult);

        LoginHistoryResponse response = service.list(7L, 2, 20, null, null);

        assertThat(response.total()).isEqualTo(11);
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.pageSize()).isEqualTo(20);
        assertThat(response.retentionDays()).isEqualTo(7);
        assertThat(response.list()).hasSize(2);
        assertThat(response.list().get(0).id()).isEqualTo(100L);
        assertThat(response.list().get(0).resultLabel()).isEqualTo("登录成功");
        assertThat(response.list().get(0).ipMasked()).isEqualTo("203.0.113.*");
        assertThat(response.list().get(0).deviceLabel()).isEqualTo("Chrome · Windows");
        assertThat(response.list().get(0).accountMasked()).isEqualTo("a***@example.com");
        // 空串脱敏账号归一为 null；unknown IP → null；UA 为 null 时 deviceLabel 走「未知设备」
        assertThat(response.list().get(1).accountMasked()).isNull();
        assertThat(response.list().get(1).ipMasked()).isNull();
        assertThat(response.list().get(1).resultLabel()).isEqualTo("登录被拦截");
        assertThat(response.list().get(1).reasonLabel()).isEqualTo("账号已封禁或禁用");
        assertThat(response.list().get(1).deviceLabel()).isEqualTo("未知设备");
    }

    @Test
    void emptyPageYieldsEmptyListButKeepsPaginationMetadata() {
        when(mapper.selectPage(any(), any())).thenAnswer(inv -> new Page<LoginAudit>());

        LoginHistoryResponse response = service.list(7L, 1, 10, "SUCCESS", null);

        assertThat(response.list()).isEmpty();
        assertThat(response.total()).isZero();
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.retentionDays()).isEqualTo(7);
    }

    private static LoginAudit audit(long id, String result, String reason, String accountMasked,
                                    String clientIp, String userAgent) {
        LoginAudit row = new LoginAudit();
        row.setId(id);
        row.setUserId(7L);
        row.setResult(result);
        row.setReason(reason);
        row.setAccountMasked(accountMasked);
        row.setClientIp(clientIp);
        row.setUserAgent(userAgent);
        row.setCreatedAt(NOW.minusMinutes(5));
        return row;
    }
}
