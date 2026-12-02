package com.stellarloft.governance.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.stellarloft.governance.dto.AdminLogQuery;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.support.AdminLogExportWriter;
import com.stellarloft.governance.vo.AdminLogItem;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 治理日志流式导出：UTF-8 BOM、公式注入转义、X-Export-* 头、10,000 行截断与 JSONL。
 * 游标批查的 SQL 语义由 {@code ModerationLogServiceImplSqlTest} 在 H2 层验证。
 */
class AdminLogControllerExportTest {

    private static final LocalDateTime TIME = LocalDateTime.of(2026, 11, 29, 11, 58);
    private final ModerationLogService service = mock(ModerationLogService.class);
    /** 生产注入的是 Spring Boot 自动配置的 ObjectMapper（带 JSR310 + ISO 时间），测试用同口径替身 */
    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final AdminLogController controller = new AdminLogController(service, objectMapper);
    private final AuthPrincipal admin = new AuthPrincipal(9L, "ADMIN");

    @Test
    void csvExportWritesBomHeaderEscapedCellsAndAuditRow() throws Exception {
        AdminReportItem.UserSummary operator = new AdminReportItem.UserSummary(9L, "管理员", null);
        AdminLogItem formula = new AdminLogItem(5L, operator, "POST_HIDE", "POST", 20L,
                "=CMD|' /etc/passwd'", TIME);
        AdminLogItem quoted = new AdminLogItem(3L, operator, "REPORT_RESOLVE", "REPORT", 30L,
                "a,b", TIME, "FAILED", "e1,e2\nline2");
        when(service.countForExport(any())).thenReturn(2L);
        // 首批返回两行，其后一律空批（游标推进后查不到更早的行）
        when(service.exportBatch(any(), anyLong(), anyInt()))
                .thenReturn(List.of(formula, quoted), List.of());

        ResponseEntity<StreamingResponseBody> response = controller.export(admin,
                null, null, null, null, null, null, null, "csv");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        String csv = out.toString(StandardCharsets.UTF_8);

        // 流首 UTF-8 BOM + 列头
        assertThat(csv).startsWith("\uFEFFid,createdAt,operatorId,operatorNickname,action,"
                + "targetType,targetId,status,detail,error");
        // 公式注入转义：'=CMD|...
        assertThat(csv).contains("'=CMD|' /etc/passwd'");
        // RFC-4180：含逗号 / 换行的 detail / error 整格引号包裹、内部引号翻倍
        assertThat(csv).contains("\"a,b\"");
        assertThat(csv).contains("\"e1,e2\nline2\"");
        // 时间列 ISO-8601
        assertThat(csv).contains("2026-11-29T11:58");
        // 响应头
        assertThat(response.getHeaders().getFirst("X-Export-Count")).isEqualTo("2");
        assertThat(response.getHeaders().getFirst("X-Export-Truncated")).isEqualTo("false");
        assertThat(response.getHeaders().getFirst("Content-Disposition"))
                .contains("attachment; filename=\"moderation-logs-");
        assertThat(String.valueOf(response.getHeaders().getContentType())).contains("text/csv");
        // 导出审计：ADMIN_LOG_EXPORT，操作人是请求管理员
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(service).recordExportAudit(eq(9L), detail.capture());
        assertThat(detail.getValue()).contains("导出治理日志 2 行").contains("status=SUCCESS");
    }

    @Test
    void exportStopsAtHardRowCapWithTruncationHeadersAndHint() throws Exception {
        // 命中 12,000 行：只导出最新 10,000 行（20 批 × 500）+ 截断头 + 流尾提示行
        when(service.countForExport(any())).thenReturn(12_000L);
        AtomicLong nextId = new AtomicLong(500_000);
        when(service.exportBatch(any(), anyLong(), anyInt())).thenAnswer(invocation -> {
            List<AdminLogItem> batch = new ArrayList<>(AdminLogExportWriter.EXPORT_BATCH_SIZE);
            for (int i = 0; i < AdminLogExportWriter.EXPORT_BATCH_SIZE; i++) {
                batch.add(new AdminLogItem(nextId.getAndDecrement(), null, "POST_HIDE", "POST",
                        20L, "detail-" + nextId.get(), TIME));
            }
            return batch;
        });

        ResponseEntity<StreamingResponseBody> response = controller.export(admin,
                null, null, null, null, null, null, null, "csv");

        assertThat(response.getHeaders().getFirst("X-Export-Truncated")).isEqualTo("true");
        assertThat(response.getHeaders().getFirst("X-Export-Count"))
                .isEqualTo(String.valueOf(AdminLogExportWriter.MAX_EXPORT_ROWS));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        String csv = out.toString(StandardCharsets.UTF_8);

        String[] lines = csv.split("\r\n");
        // BOM+列头 1 行 + 数据 10,000 行 + 截断提示 1 行
        assertThat(lines).hasSize(AdminLogExportWriter.MAX_EXPORT_ROWS + 2);
        assertThat(lines[lines.length - 1])
                .isEqualTo("# 已达单次导出上限 " + AdminLogExportWriter.MAX_EXPORT_ROWS + " 条，请缩小时间范围分批导出");
        // 游标严格按 id 倒序翻批：首行是最新的 500000，最后一行数据是 490001
        assertThat(lines[1]).startsWith("500000,");
        assertThat(lines[AdminLogExportWriter.MAX_EXPORT_ROWS]).startsWith("490001,");
        verify(service).recordExportAudit(eq(9L), any());
    }

    @Test
    void jsonlFormatEmitsOneJsonObjectPerRow() throws Exception {
        AdminReportItem.UserSummary operator = new AdminReportItem.UserSummary(9L, "管理员", null);
        AdminLogItem item = new AdminLogItem(5L, operator, "POST_HIDE", "POST", 20L, "=CMD", TIME,
                "FAILED", "boom");
        when(service.countForExport(any())).thenReturn(1L);
        when(service.exportBatch(any(), anyLong(), anyInt())).thenReturn(List.of(item), List.of());

        ResponseEntity<StreamingResponseBody> response = controller.export(admin,
                null, null, null, null, null, null, null, "jsonl");

        assertThat(String.valueOf(response.getHeaders().getContentType())).contains("application/x-ndjson");
        assertThat(response.getHeaders().getFirst("Content-Disposition")).contains(".jsonl");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        String[] lines = out.toString(StandardCharsets.UTF_8).split("\r\n");
        assertThat(lines).hasSize(1);
        // 逐行可反序列化，且契约序列化与 HTTP 同口径（Long→字符串）
        var node = new ObjectMapper().readTree(lines[0]);
        assertThat(node.get("id").asText()).isEqualTo("5");
        assertThat(node.get("status").asText()).isEqualTo("FAILED");
        assertThat(node.get("error").asText()).isEqualTo("boom");
    }

    @Test
    void jsonlTruncationKeepsEveryLineMachineParseable() throws Exception {
        // 截断提示行仅限 CSV：JSONL 是逐行机器解析流，尾行非合法 JSON 会打断 NDJSON 解析器，
        // 截断信息由 X-Export-Truncated 响应头承载
        when(service.countForExport(any())).thenReturn(12_000L);
        AtomicLong nextId = new AtomicLong(500_000);
        when(service.exportBatch(any(), anyLong(), anyInt())).thenAnswer(invocation -> {
            List<AdminLogItem> batch = new ArrayList<>(AdminLogExportWriter.EXPORT_BATCH_SIZE);
            for (int i = 0; i < AdminLogExportWriter.EXPORT_BATCH_SIZE; i++) {
                batch.add(new AdminLogItem(nextId.getAndDecrement(), null, "POST_HIDE", "POST",
                        20L, "detail-" + nextId.get(), TIME));
            }
            return batch;
        });

        ResponseEntity<StreamingResponseBody> response = controller.export(admin,
                null, null, null, null, null, null, null, "jsonl");

        assertThat(response.getHeaders().getFirst("X-Export-Truncated")).isEqualTo("true");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        String[] lines = out.toString(StandardCharsets.UTF_8).split("\r\n");

        // 无 BOM / 列头 / # 提示行：恰好 10,000 行，每行都以 { 开头（机器解析器不报错）
        assertThat(lines).hasSize(AdminLogExportWriter.MAX_EXPORT_ROWS);
        assertThat(lines[lines.length - 1]).as("流尾不得出现 # 提示行").startsWith("{");
        for (String line : lines) {
            assertThat(line).startsWith("{");
        }
        var lastNode = new ObjectMapper().readTree(lines[lines.length - 1]);
        assertThat(lastNode.get("id").asText()).isEqualTo("490001");
    }
}
