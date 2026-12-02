package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.security.AuthPrincipal;
import com.stellarloft.identity.vo.BlockResultResponse;
import com.stellarloft.identity.vo.BlockedUserItem;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.support.BlockRateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.identity.config.SecurityConfig;

import java.time.Duration;

/**
 * 屏蔽接口（挂在 /api/users 下，与关注同前缀）。
 *
 * <p>拉黑 / 解除拉黑需登录（SecurityConfig 未放行，走 anyRequest().authenticated()）；
 * 已屏蔽列表挂在 /me 段下，SecurityConfig 显式声明 authenticated。
 */
@Tag(name = "屏蔽", description = "拉黑 / 解除拉黑 / 已屏蔽用户列表")
@Validated
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class BlockController {

    /** 单用户屏蔽操作频控：每分钟最多 30 次（拉黑 + 解除合并计数） */
    static final int MAX_OPERATIONS_PER_MINUTE = 30;
    static final Duration RATE_LIMIT_WINDOW = Duration.ofMinutes(1);
    private static final String RATE_LIMIT_KEY_PREFIX = "user:";

    private final BlockService blockService;
    private final BlockRateLimiter blockRateLimiter;

    @Operation(summary = "拉黑用户",
            description = "需登录；幂等；自己拉黑自己 400；目标不存在 404；"
                    + "双向阻断私信、关注与内容互动写操作，并自动解除双方既有双向关注；"
                    + "登录态隔离主页/列表/搜索/推荐读路径，单用户最多屏蔽 500 人，限流 30 次/分钟")
    @PostMapping("/{id}/block")
    public ApiResponse<BlockResultResponse> block(@PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
                                                  @AuthenticationPrincipal AuthPrincipal currentUser) {
        acquire(currentUser.userId());
        blockService.block(currentUser.userId(), id);
        return ApiResponse.ok(new BlockResultResponse(true));
    }

    @Operation(summary = "解除拉黑", description = "需登录；未拉黑也返回成功（幂等）")
    @DeleteMapping("/{id}/block")
    public ApiResponse<BlockResultResponse> unblock(@PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
                                                    @AuthenticationPrincipal AuthPrincipal currentUser) {
        acquire(currentUser.userId());
        blockService.unblock(currentUser.userId(), id);
        return ApiResponse.ok(new BlockResultResponse(false));
    }

    @Operation(summary = "已屏蔽用户列表", description = "需登录；按拉黑时间倒序；只含公开字段")
    @GetMapping("/me/blocks")
    public ApiResponse<PageResult<BlockedUserItem>> blockedUsers(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(blockService.pageBlocked(currentUser.userId(), page, pageSize));
    }

    private void acquire(Long userId) {
        if (!blockRateLimiter.tryAcquire(RATE_LIMIT_KEY_PREFIX + userId,
                MAX_OPERATIONS_PER_MINUTE, RATE_LIMIT_WINDOW)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "屏蔽操作过于频繁，请稍后再试");
        }
    }
}
