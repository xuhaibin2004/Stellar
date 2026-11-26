package com.stellarloft.identity.api;

import java.util.List;
import java.util.Map;

/**
 * 单个账号导出分区。{@code rows} 的列形状由数据所有者维护，编排方只负责按 order 写入 ZIP。
 */
public record AccountExportPartition(
        String partition,
        int order,
        List<Map<String, Object>> rows
) {
}
