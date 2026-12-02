package com.stellarloft.governance.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.governance.vo.AdminLogItem;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;

/**
 * 后台操作日志导出的行渲染器（CSV / JSONL 双格式）。
 *
 * <p>CSV 安全纪律：流首写 UTF-8 BOM（Excel 直接打开中文不乱码）；每个单元格先经
 * {@link CsvCellSanitizer#escape} 消毒（防公式注入）再按 RFC-4180 转义；行分隔符 CRLF。
 * 列（固定顺序，无敏感字段）：{@code id,createdAt,operatorId,operatorNickname,action,
 * targetType,targetId,status,detail,error}。
 *
 * <p>JSONL（NDJSON）逐行输出 {@link AdminLogItem} 的 JSON，复用全局 ObjectMapper
 * （Long→字符串、时间 ISO-8601 等契约序列化与 HTTP 响应同口径）。
 */
public final class AdminLogExportWriter {

    /** 单次导出行数硬上限：超出即停止读取，由 {@code X-Export-Truncated: true} 响应头与 CSV 流尾提示行告知前端 */
    public static final int MAX_EXPORT_ROWS = 10_000;

    /** 游标分批大小（{@code id < lastId + ORDER BY id DESC + LIMIT}，禁一次性 selectList 全量装内存） */
    public static final int EXPORT_BATCH_SIZE = 500;

    private static final String CSV_HEADER = "id,createdAt,operatorId,operatorNickname,action,"
            + "targetType,targetId,status,detail,error";
    private static final String TRUNCATION_HINT =
            "# 已达单次导出上限 " + MAX_EXPORT_ROWS + " 条，请缩小时间范围分批导出";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final Writer out;
    private final ObjectMapper objectMapper;
    private final boolean jsonl;

    /** 构造即写格式头：CSV 流首为 BOM + 列头 */
    public AdminLogExportWriter(OutputStream out, boolean jsonl, ObjectMapper objectMapper) throws IOException {
        this.out = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        this.jsonl = jsonl;
        this.objectMapper = objectMapper;
        if (!jsonl) {
            this.out.write('\uFEFF');
            this.out.write(CSV_HEADER);
            this.out.write('\r');
            this.out.write('\n');
        }
    }

    public void write(AdminLogItem item) throws IOException {
        if (jsonl) {
            out.write(objectMapper.writeValueAsString(item));
        } else {
            out.write(csvLine(item));
        }
        out.write('\r');
        out.write('\n');
    }

    /** 截断时在流尾写提示行（# 开头，Excel / 常规解析器不当作数据列）。仅限 CSV 流调用：JSONL 流尾必须保持逐行合法 JSON，截断以 {@code X-Export-Truncated} 响应头为准 */
    public void writeTruncationHint() throws IOException {
        out.write(TRUNCATION_HINT);
        out.write('\r');
        out.write('\n');
    }

    public void flush() throws IOException {
        out.flush();
    }

    private static String csvLine(AdminLogItem item) {
        return join(
                item.id() == null ? "" : String.valueOf(item.id()),
                item.createdAt() == null ? "" : TIMESTAMP.format(item.createdAt()),
                item.operator() == null || item.operator().id() == null
                        ? "" : String.valueOf(item.operator().id()),
                item.operator() == null ? "" : nullToEmpty(item.operator().nickname()),
                item.action(),
                item.targetType(),
                item.targetId() == null ? "" : String.valueOf(item.targetId()),
                item.status(),
                item.detail(),
                item.error());
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String join(String... cells) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                line.append(',');
            }
            line.append(CsvCellSanitizer.escape(cells[i]));
        }
        return line.toString();
    }
}
