package com.stellarloft.mail.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.mail.vo.EmailPreferenceResponse;
import com.stellarloft.mail.vo.EmailSuppressionResponse;
import com.stellarloft.mail.vo.EmailTestResponse;
import com.stellarloft.mail.vo.EmailUnsubscribeInfoResponse;
import com.stellarloft.mail.dto.EmailUnsubscribeRequest;
import com.stellarloft.mail.vo.EmailUnsubscribeResponse;
import com.stellarloft.mail.dto.UpdateEmailPreferenceRequest;
import com.stellarloft.mail.service.EmailNotificationService;
import com.stellarloft.mail.service.EmailPreferenceService;
import com.stellarloft.mail.service.EmailSuppressionService;
import com.stellarloft.mail.service.EmailUnsubscribeService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 邮件接口（135–139）：偏好读写 / 测试邮件 / 退订信息 / 确认退订。
 *
 * <p>权限口径：
 * <ul>
 *   <li>偏好与测试邮件只认 {@code @AuthenticationPrincipal}，请求体里没有 userId，无法越权；</li>
 *   <li>退订两个接口公开（token 自证），SecurityConfig 必须把
 *       {@code /api/emails/unsubscribe} 的 permitAll 声明在 {@code /api/emails/**} 之前。</li>
 *   <li>RFC 8058 一键退订（183）同样公开：邮件客户端直呼 List-Unsubscribe-Post，
 *       失败返回 200 / unsubscribed=false，不 404 不给枚举信号。</li>
 * </ul>
 */
@Tag(name = "邮件通知", description = "偏好 / 测试邮件 / 退订")
@Validated
@RestController
@RequestMapping("/api/emails")
@RequiredArgsConstructor
public class EmailController {

    private final EmailPreferenceService preferenceService;
    private final EmailNotificationService emailNotificationService;
    private final EmailUnsubscribeService unsubscribeService;
    private final EmailSuppressionService suppressionService;

    @Operation(summary = "读取邮件偏好", description = "需登录；无行返回 enabled=false / 五类 true / 免打扰关闭；不写库")
    @GetMapping("/preferences")
    public ApiResponse<EmailPreferenceResponse> getPreferences(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(preferenceService.get(currentUser.userId()));
    }

    @Operation(summary = "更新邮件偏好",
            description = "需登录；九字段全量覆盖；enabled=true 但无邮箱 → 400/10001；免打扰开始与结束不能相同 → 400/10001")
    @PutMapping("/preferences")
    public ApiResponse<EmailPreferenceResponse> updatePreferences(
            @Valid @RequestBody UpdateEmailPreferenceRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(preferenceService.update(currentUser.userId(), request));
    }

    @Operation(summary = "发送测试邮件",
            description = "需登录；入队后异步投递；无邮箱 400/10001；1 封/分钟、每小时上限 → 429/30002")
    @PostMapping("/test")
    public ApiResponse<EmailTestResponse> test(@AuthenticationPrincipal AuthPrincipal currentUser) {
        emailNotificationService.enqueueTest(currentUser.userId());
        return ApiResponse.ok(new EmailTestResponse(true));
    }

    @Operation(summary = "退订信息", description = "公开；token 无效 / 过期 / 已用都返回 valid=false，不抛 404")
    @GetMapping("/unsubscribe")
    public ApiResponse<EmailUnsubscribeInfoResponse> unsubscribeInfo(
            @RequestParam(name = "token", required = false) String token) {
        return ApiResponse.ok(unsubscribeService.info(token));
    }

    @Operation(summary = "确认退订", description = "公开；scope=CATEGORY（默认）/ ALL；GET 只展示，POST 才生效")
    @PostMapping("/unsubscribe")
    public ApiResponse<EmailUnsubscribeResponse> unsubscribe(
            @Valid @RequestBody EmailUnsubscribeRequest request) {
        return ApiResponse.ok(unsubscribeService.unsubscribe(request.token(), request.scope()));
    }

    @Operation(summary = "RFC 8058 一键退订",
            description = "公开；邮件客户端直呼（List-Unsubscribe-Post）；scope 固定 CATEGORY；"
                    + "无效 / 过期 / 已用 token 返回 unsubscribed=false（200，不 404）；GET 请求返回 405")
    @PostMapping("/one-click-unsubscribe")
    public ApiResponse<EmailUnsubscribeResponse> oneClickUnsubscribe(
            @RequestParam(name = "token", required = false) String token) {
        return ApiResponse.ok(unsubscribeService.unsubscribe(token, "CATEGORY"));
    }

    @Operation(summary = "查询本人邮箱的投递抑制状态",
            description = "需登录；只返回当前登录用户注册邮箱的抑制状态；未抑制返回 suppressed=false")
    @GetMapping("/suppression")
    public ApiResponse<EmailSuppressionResponse> suppression(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(suppressionService.statusOf(currentUser.userId()));
    }
}
