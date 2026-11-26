package com.stellarloft.mail.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.mail.vo.EmailSuppressionAdminItem;
import com.stellarloft.mail.vo.SuppressionReleaseResponse;
import com.stellarloft.mail.service.EmailSuppressionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 投递抑制管理端（196 / 197，<b>仅 ADMIN</b>）：只读分页列表 + 按 id 手工解除。
 *
 * <p>写路径唯一性：抑制行的自动写入路径（recordBounce）仍是唯一入口，管理端只有解除没有新增
 * （手工新增 / 编辑明确不做，见 backend/README 取舍 319–321）。列表邮箱一律脱敏（在 Service 内完成），
 * 本类不接触明文地址也不自己脱敏；日志只记 id 与分页参数 —— 邮箱是 PII，全模块一致不打印。
 */
@Slf4j
@Tag(name = "邮件-投递抑制", description = "抑制列表（仅 ADMIN，脱敏）")
@Validated
@RestController
@RequestMapping("/api/admin/suppressions")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminSuppressionController {

    private final EmailSuppressionService suppressionService;

    @Operation(summary = "抑制列表", description = "分页只读，created_at 倒序；邮箱脱敏展示（a***@mail.com 形状）")
    @GetMapping
    public ApiResponse<PageResult<EmailSuppressionAdminItem>> list(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "20")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        PageResult<EmailSuppressionAdminItem> result = suppressionService.adminPage(page, pageSize);
        log.info("抑制列表查询: total={}, page={}, pageSize={}", result.total(), result.page(), result.pageSize());
        return ApiResponse.ok(result);
    }

    @Operation(summary = "手工解除",
            description = "按 id 物理删行（镜像换绑确认语义）；行不存在（含重复解除）→ 404/20004；"
                    + "解除后该地址可正常接收邮件，若再次硬退信会重新进入抑制列表")
    @DeleteMapping("/{id}")
    public ApiResponse<SuppressionReleaseResponse> release(@PathVariable Long id) {
        boolean released = suppressionService.releaseById(id);
        if (!released) {
            throw new BizException(ErrorCode.NOT_FOUND, "抑制记录不存在或已解除");
        }
        log.info("抑制手工解除: id={}", id);
        return ApiResponse.ok(new SuppressionReleaseResponse(true));
    }
}