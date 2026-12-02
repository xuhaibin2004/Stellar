package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.support.BlockRateLimiter;
import com.stellarloft.identity.vo.BlockedUserItem;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 拉黑 / 解除拉黑的用户维度频控：超限在调用 Service 之前拦截。
 */
class BlockControllerTest {

    private BlockService blockService;
    private BlockRateLimiter blockRateLimiter;
    private BlockController controller;
    private final AuthPrincipal principal = new AuthPrincipal(7L, "USER");

    @BeforeEach
    void setUp() {
        blockService = mock(BlockService.class);
        blockRateLimiter = mock(BlockRateLimiter.class);
        controller = new BlockController(blockService, blockRateLimiter);
    }

    @Test
    void blockAcquiresRateLimitBeforeCallingService() {
        when(blockRateLimiter.tryAcquire(anyString(), eq(30), eq(Duration.ofMinutes(1)))).thenReturn(true);

        controller.block(9L, principal);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(blockRateLimiter).tryAcquire(key.capture(), eq(30), eq(Duration.ofMinutes(1)));
        assertThat(key.getValue()).contains("7");
        verify(blockService).block(7L, 9L);
    }

    @Test
    void blockRejectsWhenRateLimitedWithoutCallingService() {
        when(blockRateLimiter.tryAcquire(anyString(), eq(30), eq(Duration.ofMinutes(1)))).thenReturn(false);

        assertThatThrownBy(() -> controller.block(9L, principal))
                .isInstanceOf(BizException.class)
                .hasMessage("屏蔽操作过于频繁，请稍后再试")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS));

        verifyNoInteractions(blockService);
    }

    @Test
    void unblockRejectsWhenRateLimitedWithoutCallingService() {
        when(blockRateLimiter.tryAcquire(anyString(), eq(30), eq(Duration.ofMinutes(1)))).thenReturn(false);

        assertThatThrownBy(() -> controller.unblock(9L, principal))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS));

        verify(blockService, never()).unblock(7L, 9L);
    }

    @Test
    void blockedUsersDelegatesPageAndReturnsServiceResultWithoutRateLimit() {
        BlockedUserItem item = new BlockedUserItem(
                9L, "nick9", "/avatar9.png", "bio9", LocalDateTime.of(2026, 11, 27, 10, 0));
        PageResult<BlockedUserItem> expected = new PageResult<>(List.of(item), 1, 2, 20);
        when(blockService.pageBlocked(7L, 2, 20)).thenReturn(expected);

        ApiResponse<PageResult<BlockedUserItem>> response = controller.blockedUsers(principal, 2, 20);

        assertThat(response.data()).isSameAs(expected);
        verify(blockService).pageBlocked(7L, 2, 20);
        verifyNoInteractions(blockRateLimiter);
    }
}
