package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.service.AdminLoginAuditService;
import com.stellarloft.identity.vo.AdminLoginAuditItem;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

/**
 * 后台登录审计检索：&lt;b&gt;仅 ADMIN&lt;/b&gt;。排查账号被盗、撞库来源、IP 限流事件，
 * 以及 {@code user_id IS NULL} 的不存在账号探测流水。IP 仅返回脱敏值，绝无完整 {@code client_ip}。
 */
@Tag(name = "治理-登录审计", description = "后台登录审计检索（仅管理员）")
@Validated
@RestController
@RequestMapping("/api/admin/login-audits")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminLoginAuditController {

    private final AdminLoginAuditService adminLoginAuditService;

    @Operation(summary = "登录审计检索",
            description = "仅 ADMIN；支持 userId / unmatchedOnly（user_id IS NULL 撞库探测样本，与 userId 互斥）/ "
                    + "result / reason / clientIp 精确反查 / accountMasked 右前缀匹配；"
                    + "from..to 时间窗默认近 7 天，跨度不超过审计保留窗口；IP 仅返回脱敏值")
    @GetMapping
    public ApiResponse<PageResult<AdminLoginAuditItem>> list(
            @RequestParam(name = "userId", required = false)
            @Positive(message = "userId 不合法") Long userId,
            @RequestParam(name = "unmatchedOnly", defaultValue = "false") boolean unmatchedOnly,
            @RequestParam(name = "result", required = false) String result,
            @RequestParam(name = "reason", required = false)
            @Size(max = 32, message = "reason 最长 32 字符") String reason,
            @RequestParam(name = "clientIp", required = false)
            @Size(max = 45, message = "clientIp 最长 45 字符") String clientIp,
            @RequestParam(name = "accountMasked", required = false)
            @Size(max = 64, message = "accountMasked 最长 64 字符") String accountMasked,
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1") @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(adminLoginAuditService.page(userId, unmatchedOnly, result, reason,
                clientIp, accountMasked, from, to, page, pageSize));
    }
}
