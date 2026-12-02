package com.stellarloft.governance.support;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CSV 公式注入消毒：Excel 会执行 {@code "=CMD|' /etc/passwd'"}、{@code =1+1}、
 * {@code -1+0}、{@code @SUM}、TAB/CR 前缀的单元格——detail / error 是用户可控内容，
 * 导出前必须逐格消毒。验收口径见文档 10.2 第 2 条。
 */
class CsvCellSanitizerTest {

    @Test
    void formulaTriggersGetSingleQuotePrefix() {
        assertThat(CsvCellSanitizer.escape("=CMD|' /etc/passwd'")).isEqualTo("'=CMD|' /etc/passwd'");
        assertThat(CsvCellSanitizer.escape("+1")).isEqualTo("'+1");
        assertThat(CsvCellSanitizer.escape("-1")).isEqualTo("'-1");
        assertThat(CsvCellSanitizer.escape("@SUM(A1:A9)")).isEqualTo("'@SUM(A1:A9)");
        assertThat(CsvCellSanitizer.escape("\tTAB")).isEqualTo("'\tTAB");
        // 值本身含 CR：先补单引号，再因含回车被 RFC-4180 整格引号包裹
        assertThat(CsvCellSanitizer.escape("\rCR")).isEqualTo("\"'\rCR\"");
    }

    @Test
    void leadingWhitespaceDoesNotHideTheTrigger() {
        // 「去前导空白后观察首字符」：前导空格伪装不出安全值
        assertThat(CsvCellSanitizer.escape("  =1+1")).isEqualTo("'  =1+1");
        assertThat(CsvCellSanitizer.escape("  -1")).isEqualTo("'  -1");
    }

    @Test
    void plainValuesPassThroughUnchanged() {
        assertThat(CsvCellSanitizer.escape("hello")).isEqualTo("hello");
        assertThat(CsvCellSanitizer.escape("123")).isEqualTo("123");
        assertThat(CsvCellSanitizer.escape("删帖理由：灌水")).isEqualTo("删帖理由：灌水");
        assertThat(CsvCellSanitizer.escape("")).isEmpty();
        assertThat(CsvCellSanitizer.escape(null)).isEmpty();
    }

    @Test
    void cellsWithCommasQuotesOrNewlinesAreRfc4180Quoted() {
        assertThat(CsvCellSanitizer.escape("a,b")).isEqualTo("\"a,b\"");
        assertThat(CsvCellSanitizer.escape("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(CsvCellSanitizer.escape("line1\nline2")).isEqualTo("\"line1\nline2\"");
        // 公式触发 + 分隔符同时出现：先补单引号，再整体引号包裹
        assertThat(CsvCellSanitizer.escape("=1+1,2")).isEqualTo("\"'=1+1,2\"");
    }
}
