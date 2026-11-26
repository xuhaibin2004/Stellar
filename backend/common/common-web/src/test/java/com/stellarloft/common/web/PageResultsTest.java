package com.stellarloft.common.web;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.PageResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PageResultsTest {

    @Test
    @DisplayName("IPage → PageResult：records / total / current / size 一一对应")
    void fromCopiesPageMetadata() {
        Page<String> page = new Page<>(2, 10);
        page.setRecords(List.of("甲", "乙"));
        page.setTotal(25);

        PageResult<String> result = PageResults.from(page);

        assertThat(result.list()).containsExactly("甲", "乙");
        assertThat(result.total()).isEqualTo(25);
        assertThat(result.page()).isEqualTo(2);
        assertThat(result.pageSize()).isEqualTo(10);
    }

    @Test
    @DisplayName("空页：列表为空但分页元数据保留")
    void fromEmptyPage() {
        Page<String> page = new Page<>(3, 50);
        page.setRecords(List.of());
        page.setTotal(0);

        PageResult<String> result = PageResults.from(page);

        assertThat(result.list()).isEmpty();
        assertThat(result.total()).isZero();
        assertThat(result.page()).isEqualTo(3);
        assertThat(result.pageSize()).isEqualTo(50);
    }
}
