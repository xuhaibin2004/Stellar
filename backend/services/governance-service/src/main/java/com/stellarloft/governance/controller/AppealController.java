package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.util.IpUtils;
import com.stellarloft.governance.domain.service.AppealStatus;
import com.stellarloft.governance.domain.service.AppealType;
import com.stellarloft.governance.dto.AppealCreateRequest;
import com.stellarloft.governance.dto.BanAppealCreateRequest;
import com.stellarloft.governance.dto.BanAppealStatusRequest;
import com.stellarloft.governance.service.AppealService;
import com.stellarloft.governance.vo.AppealCreatedResponse;
import com.stellarloft.governance.vo.AppealDetailResponse;
import com.stellarloft.governance.vo.AppealItem;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;

/**
 * 用户侧申诉接口：提交 / 封禁申诉（无登录态）/ 进度查询 / 我的申诉 / 详情 / 撤回。
 *
 * <p><b>两个匿名端点</b>（{@code /ban}、{@code /ban/status}）是刻意开放的：被封禁用户拿不到 JWT，
 * 只能用账号密码走无登录态通道。安全边界由 identity 侧承担（三维度限流 + 哑哈希 +
 * 统一 {@code BAD_CREDENTIALS} + 不签发 token），并在 {@code SecurityConfig} 里显式
 * {@code permitAll}（顺序必须排在 {@code /api/appeals/**} 的 {@code authenticated()} 之前）。
 */
@Tag(name = "治理-申诉", description = "提交申诉 / 封禁申诉 / 我的申诉")
@Validated
@RestController
@RequestMapping("/api/appeals")
@RequiredArgsConstructor
public class AppealController {

    private final AppealService appealService;

    @Operation(summary = "提交申诉（登录态）",
            description = "支持 USER_MUTE / CONTENT_HIDE / CONTENT_REJECT / CONTENT_DELETE；"
                    + "同一处罚在途重复 409/20005；30 天内最多 2 次；1 分钟 2 次 / 24 小时 5 次频控")
    @PostMapping
    public ResponseEntity<ApiResponse<AppealCreatedResponse>> create(
            @Valid @RequestBody AppealCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        AppealCreatedResponse created = appealService.create(currentUser.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(created));
    }

    @Operation(summary = "提交封禁申诉（无登录态）",
            description = "账号密码核验通过且确为 BANNED 才受理；不签发任何 token；"
                    + "错误凭证 401/10002、超限 429/30002、未封禁 409/20005")
    @PostMapping("/ban")
    public ResponseEntity<ApiResponse<AppealCreatedResponse>> createBan(
            HttpServletRequest httpRequest,
            @Valid @RequestBody BanAppealCreateRequest request) {
        AppealCreatedResponse created = appealService.createBanAppeal(
                IpUtils.getClientIp(httpRequest), httpRequest.getHeader("User-Agent"), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(created));
    }

    @Operation(summary = "封禁申诉进度（无登录态）",
            description = "最近 5 条；仍需账号密码（进度含申诉理由与审理备注）。"
                    + "与提交入口共用 identity 限流桶，前端轮询间隔必须 ≥ 60 秒")
    @PostMapping("/ban/status")
    public ApiResponse<List<AppealItem>> banStatus(
            HttpServletRequest httpRequest,
            @Valid @RequestBody BanAppealStatusRequest request) {
        return ApiResponse.ok(appealService.listBanAppeals(
                IpUtils.getClientIp(httpRequest), httpRequest.getHeader("User-Agent"), request));
    }

    @Operation(summary = "我的申诉", description = "需登录；仅本人，按提交时间倒序；status 支持 ALL")
    @GetMapping("/mine")
    public ApiResponse<PageResult<AppealItem>> mine(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "appealType", required = false) String appealType,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        // 归一化大小写（参照 AdminLogQuery.of）：避免 pending/Pending 等大小写变体被误判非法
        String normalizedStatus = StringUtils.hasText(status) ? status.trim().toUpperCase(Locale.ROOT) : null;
        String normalizedAppealType = StringUtils.hasText(appealType)
                ? appealType.trim().toUpperCase(Locale.ROOT) : null;
        if (normalizedStatus != null && !AppealStatus.isQueryValue(normalizedStatus)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "status 仅支持 PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN / ALL");
        }
        if (normalizedAppealType != null && !AppealType.isValid(normalizedAppealType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "appealType 不合法");
        }
        return ApiResponse.ok(appealService.pageMine(
                currentUser.userId(), normalizedStatus, normalizedAppealType, page, pageSize));
    }

    @Operation(summary = "申诉详情", description = "仅本人；非本人一律 404（防 ID 遍历）")
    @GetMapping("/{id}")
    public ApiResponse<AppealDetailResponse> detail(
            @PathVariable("id") @Positive(message = "申诉 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(appealService.getMine(currentUser.userId(), id));
    }

    @Operation(summary = "撤回申诉", description = "仅本人且仅 PENDING；已处理 409/20005")
    @PostMapping("/{id}/withdraw")
    public ApiResponse<AppealItem> withdraw(
            @PathVariable("id") @Positive(message = "申诉 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(appealService.withdraw(currentUser.userId(), id));
    }
}
