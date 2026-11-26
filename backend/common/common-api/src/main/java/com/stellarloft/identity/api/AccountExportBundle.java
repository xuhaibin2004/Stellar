package com.stellarloft.identity.api;

import java.util.List;

/** 一个数据所有者服务返回的全部导出分区。 */
public record AccountExportBundle(
        List<AccountExportPartition> partitions
) {
}
