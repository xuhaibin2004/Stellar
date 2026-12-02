package com.stellarloft.governance.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.AdminLogQuery;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.support.AdminLogExportWriter;
import com.stellarloft.governance.vo.AdminLogItem;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 后台操作日志：&lt;b&gt;仅 ADMIN&lt;/b&gt;。版主看不到该入口，也调不动该接口。
 * 日志只读，不提供修改与删除；导出走流式响应（CSV / JSONL），支持按目标 / 状态 / 时间过滤。
 */
@Tag(name = "治理-操作日志", description = "审计日志查询与导出（仅管理员）")
@Validated
@RestController
@RequestMapping("/api/admin/logs")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminLogController {

    private static final String FORMAT_CSV = "csv";
    private static final String FORMAT_JSONL = "jsonl";
    /** 文件名时间戳：白名单固定前缀 + 纯数字时间戳，无用户输入，杜绝 Header 注入 */
    private static final DateTimeFormatter EXPORT_FILE_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final ModerationLogService moderationLogService;
    /** JSONL 序列化复用全局 ObjectMapper（Long→字符串、时间 ISO-8601 与 HTTP 契约同口径） */
    private final ObjectMapper objectMapper;

    @Operation(summary = "操作日志", description = "action 支持类别（REPORT/CONTENT/USER/ANNOUNCEMENT/TAXONOMY/LOG）"
            + "或精确动作名；operatorId=0 表示筛选系统自动解除（到期解封/解禁）；"
            + "targetType+targetId 按目标追溯（校验走 ModerationTargetType 全集，含 BOARD/TAG/ANNOUNCEMENT/LOG）；"
            + "status 默认 SUCCESS，ALL 可看 FAILED/UNKNOWN 对账异常；from..to 过滤；按时间倒序")
    @GetMapping
    public ApiResponse<PageResult<AdminLogItem>> list(
            @RequestParam(name = "action", required = false) String action,
            // 0 是「系统自动」的约定 ID（到期解封/解禁由 identity 的定时任务写入），
            // 因此这里必须是 @Min(0) 而不是 @Positive(>0)，否则系统日志筛不出来
            @RequestParam(name = "operatorId", required = false)
            @Min(value = 0, message = "操作人 ID 不合法") Long operatorId,
            @RequestParam(name = "targetType", required = false) String targetType,
            @RequestParam(name = "targetId", required = false)
            @Positive(message = "目标 ID 不合法") Long targetId,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(moderationLogService.adminPage(
                AdminLogQuery.of(action, operatorId, targetType, targetId, status, from, to), page, pageSize));
    }

    @Operation(summary = "操作日志导出", description = "仅 ADMIN；复用列表筛选参数（不含分页），流式下载不装全量内存；"
            + "format=csv（默认，UTF-8 BOM + 公式注入转义）或 jsonl；未传时间窗默认近 30 天，跨度上限 90 天；"
            + "单次上限 10,000 行，超出时 X-Export-Truncated: true 并在流尾提示；导出行为写 ADMIN_LOG_EXPORT 审计")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "action", required = false) String action,
            @RequestParam(name = "operatorId", required = false)
            @Min(value = 0, message = "操作人 ID 不合法") Long operatorId,
            @RequestParam(name = "targetType", required = false) String targetType,
            @RequestParam(name = "targetId", required = false)
            @Positive(message = "目标 ID 不合法") Long targetId,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(name = "format", defaultValue = FORMAT_CSV) String format) {
        boolean jsonl = FORMAT_JSONL.equalsIgnoreCase(format);
        if (!jsonl && !FORMAT_CSV.equalsIgnoreCase(format)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "format 仅支持 csv 或 jsonl");
        }
        AdminLogQuery query = AdminLogQuery.of(action, operatorId, targetType, targetId, status, from, to);

        long total = moderationLogService.countForExport(query);
        boolean truncated = total > AdminLogExportWriter.MAX_EXPORT_ROWS;
        long exportCount = Math.min(total, AdminLogExportWriter.MAX_EXPORT_ROWS);

        // 先落导出审计（REQUIRES_NEW 写短事务，切回写池），再开始流式响应
        moderationLogService.recordExportAudit(currentUser.userId(),
                exportAuditDetail(query, total, truncated));

        String filename = "moderation-logs-" + EXPORT_FILE_TIMESTAMP.format(LocalDateTime.now(ZONE))
                + (jsonl ? ".jsonl" : ".csv");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .header("X-Export-Count", String.valueOf(exportCount))
                .header("X-Export-Truncated", String.valueOf(truncated))
                .contentType(jsonl
                        ? MediaType.parseMediaType("application/x-ndjson;charset=UTF-8")
                        : new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(out -> stream(query, jsonl, truncated, out));
    }

    /** 流式写出：游标分批（每批 500 行）逐批 flush，绝不把上万行装进内存 */
    private void stream(AdminLogQuery query, boolean jsonl, boolean truncated, OutputStream out) throws IOException {
        AdminLogExportWriter writer = new AdminLogExportWriter(out, jsonl, objectMapper);
        long lastId = Long.MAX_VALUE;
        int written = 0;
        while (written < AdminLogExportWriter.MAX_EXPORT_ROWS) {
            List<AdminLogItem> batch = moderationLogService.exportBatch(query, lastId,
                    AdminLogExportWriter.EXPORT_BATCH_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (AdminLogItem item : batch) {
                writer.write(item);
                written++;
                lastId = item.id();
            }
            writer.flush();
        }
        // 流内 # 提示行仅限 CSV（# 开头行 Excel / 常规解析器不当作数据列）；JSONL 是逐行机器解析流，
        // 尾行非合法 JSON 会打断 NDJSON 解析器——截断信息以 X-Export-Truncated 响应头为准
        if (truncated && !jsonl) {
            writer.writeTruncationHint();
            writer.flush();
        }
    }

    private static String exportAuditDetail(AdminLogQuery query, long total, boolean truncated) {
        StringBuilder detail = new StringBuilder("导出治理日志 ")
                .append(Math.min(total, AdminLogExportWriter.MAX_EXPORT_ROWS))
                .append(" 行");
        if (truncated) {
            detail.append("（已截断，命中 ").append(total).append(" 行）");
        }
        if (StringUtils.hasText(query.targetType())) {
            detail.append(";targetType=").append(query.targetType());
        }
        if (query.targetId() != null) {
            detail.append(";targetId=").append(query.targetId());
        }
        detail.append(";status=").append(query.status());
        if (query.from() != null) {
            detail.append(";from=").append(query.from());
        }
        if (query.to() != null) {
            detail.append(";to=").append(query.to());
        }
        return detail.toString();
    }
}
