package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.SensitiveWordBatchImportRequest;
import com.stellarloft.governance.dto.SensitiveWordBatchStatusRequest;
import com.stellarloft.governance.dto.SensitiveWordCreateRequest;
import com.stellarloft.governance.dto.SensitiveWordDeactivateRequest;
import com.stellarloft.governance.dto.SensitiveWordDryRunRequest;
import com.stellarloft.governance.dto.SensitiveWordQuery;
import com.stellarloft.governance.dto.SensitiveWordUpdateRequest;
import com.stellarloft.governance.service.SensitiveWordService;
import com.stellarloft.governance.vo.AdminSensitiveWordItem;
import com.stellarloft.governance.vo.SensitiveWordBatchImportResponse;
import com.stellarloft.governance.vo.SensitiveWordBatchStatusResponse;
import com.stellarloft.governance.vo.SensitiveWordDryRunResponse;
import com.stellarloft.governance.vo.SensitiveWordLexiconStatusResponse;
import com.stellarloft.moderation.api.SensitiveWordConstants;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台敏感词词库管理（仅 ADMIN）。
 *
 * <p>URL 规则（{@code /api/admin/**} → MODERATOR/ADMIN）之外，类级再收紧到 ADMIN：
 * 词库是全站文本防线的核心资产，版主可以处置内容但不该能改「什么算违规」。
 *
 * <p><b>为什么 {@code /status} 声明在 {@code /{id}} 之前</b>：Spring 6 的
 * {@code PathPatternParser} 本身会让字面量段优先于变量段，顺序其实不影响路由结果；
 * 但把字面量放前面能让读代码的人一眼确认「{@code /status} 不会被 {@code /{id}} 抢走」，
 * 不必去脑内执行一次匹配算法。
 *
 * <p><b>响应纪律</b>：这里没有任何「命中词」或「命中位置」字段。管理员试词只回答
 * 命中与否与命中分类，与业务侧 {@code 400/10001} 的保密口径完全一致。
 */
@Tag(name = "治理-敏感词词库", description = "动态敏感词词条 CRUD / 批量导入与启停 / 试词 / 状态巡检 / 手动重载（仅 ADMIN）")
@Validated
@RestController
@RequestMapping("/api/admin/sensitive-words")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminSensitiveWordController {

    private final SensitiveWordService sensitiveWordService;

    @Operation(summary = "词库状态巡检",
            description = "并排给出数据库版本与本机内核版本：两者不等表示本机尚未追平（等待广播或 30s 对账）")
    @GetMapping("/status")
    public ApiResponse<SensitiveWordLexiconStatusResponse> status() {
        return ApiResponse.ok(sensitiveWordService.status());
    }

    @Operation(summary = "后台词库列表",
            description = "keyword 同时匹配录入原文与归一化词（% _ \\ 已被剥离，无法通配符放大结果集）；"
                    + "category / matchMode 支持 ALL；active 可空；按 updated_at 倒序")
    @GetMapping
    public ApiResponse<PageResult<AdminSensitiveWordItem>> list(
            @RequestParam(name = "keyword", required = false)
            @Size(max = SensitiveWordConstants.MAX_WORD_LENGTH, message = "关键词最多 64 个字符")
            String keyword,
            @RequestParam(name = "category", required = false) String category,
            @RequestParam(name = "active", required = false) Boolean active,
            @RequestParam(name = "matchMode", required = false) String matchMode,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(sensitiveWordService.adminPage(
                SensitiveWordQuery.of(keyword, category, active, matchMode), page, pageSize));
    }

    @Operation(summary = "词条详情", description = "不存在返回 404/20004")
    @GetMapping("/{id}")
    public ApiResponse<AdminSensitiveWordItem> detail(
            @PathVariable("id") @Positive(message = "词条 ID 不合法") Long id) {
        return ApiResponse.ok(sensitiveWordService.detail(id));
    }

    @Operation(summary = "新建词条",
            description = "归一化后撞唯一键返回 409/20007；空白或超长（原文与归一化后都查）返回 400/10001；"
                    + "提交后本机立即生效并广播版本号")
    @PostMapping
    public ResponseEntity<ApiResponse<AdminSensitiveWordItem>> create(
            @Valid @RequestBody SensitiveWordCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(sensitiveWordService.create(currentUser.userId(), request)));
    }

    @Operation(summary = "编辑词条",
            description = "覆盖词面 / 分类 / 匹配模式 / 备注（null = 保持原值，空串备注 = 清空）；"
                    + "归一化撞其它行返回 409/20007；不改启用状态")
    @PutMapping("/{id}")
    public ApiResponse<AdminSensitiveWordItem> update(
            @PathVariable("id") @Positive(message = "词条 ID 不合法") Long id,
            @Valid @RequestBody SensitiveWordUpdateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(sensitiveWordService.update(currentUser.userId(), id, request));
    }

    @Operation(summary = "启用词条", description = "幂等：已是启用态时不递增版本、不写审计、不广播")
    @PostMapping("/{id}/activate")
    public ApiResponse<AdminSensitiveWordItem> activate(
            @PathVariable("id") @Positive(message = "词条 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(sensitiveWordService.activate(currentUser.userId(), id));
    }

    @Operation(summary = "停用词条",
            description = "幂等；停用后不参与拦截但记录保留（仍占唯一键）；可选 reason 写入审计 detail")
    @PostMapping("/{id}/deactivate")
    public ApiResponse<AdminSensitiveWordItem> deactivate(
            @PathVariable("id") @Positive(message = "词条 ID 不合法") Long id,
            @RequestBody(required = false) @Valid SensitiveWordDeactivateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(sensitiveWordService.deactivate(currentUser.userId(), id, request));
    }

    @Operation(summary = "删除词条",
            description = "物理删除并释放唯一键（同名词之后可重新录入）；完整轨迹留在 t_moderation_log")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(
            @PathVariable("id") @Positive(message = "词条 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        sensitiveWordService.delete(currentUser.userId(), id);
        return ApiResponse.ok();
    }

    @Operation(summary = "批量导入",
            description = "单事务：整批最多递增一次版本、写一条审计、广播一次；"
                    + "skipDuplicates=false 时只要有一条已存在就整批 409/20007；含非法词条整批 400/10001")
    @PostMapping("/batch-import")
    public ApiResponse<SensitiveWordBatchImportResponse> batchImport(
            @Valid @RequestBody SensitiveWordBatchImportRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(sensitiveWordService.batchImport(currentUser.userId(), request));
    }

    @Operation(summary = "批量启停",
            description = "仅状态真正翻转的行计入 updated；updated=0 时不递增版本、不写审计、不广播")
    @PostMapping("/batch-status")
    public ApiResponse<SensitiveWordBatchStatusResponse> batchStatus(
            @Valid @RequestBody SensitiveWordBatchStatusRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(sensitiveWordService.batchStatus(currentUser.userId(), request));
    }

    @Operation(summary = "管理员试词",
            description = "只读诊断：不落库、不写日志；只回答命中与否与命中分类，绝不回显命中词或位置")
    @PostMapping("/test")
    public ApiResponse<SensitiveWordDryRunResponse> dryRun(
            @Valid @RequestBody SensitiveWordDryRunRequest request) {
        return ApiResponse.ok(sensitiveWordService.dryRun(request.text()));
    }

    @Operation(summary = "手动重载词库",
            description = "本机强制重建自动机（版本号没变也重建）→ 广播当前数据库版本 → 写 SENSITIVE_WORD_RELOAD 审计")
    @PostMapping("/reload")
    public ApiResponse<SensitiveWordLexiconStatusResponse> reload(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(sensitiveWordService.reload(currentUser.userId()));
    }
}
