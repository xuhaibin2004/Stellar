package com.stellarloft.identity.api;

import java.util.List;
import java.util.Map;

/**
 * 账号数据导出的分区提供者（数据所有者实现）。
 *
 * <p>导出编排方（{@code AccountExportProcessor}）按 {@link #order()} 升序把各分区的 JSON
 * 写进同一个 ZIP，条目名为 {@code <partition>.json}；SQL 与列形状由数据所有者维护，
 * 编排方不再持有跨域只读 Mapper。
 *
 * <p>约束：
 * <ul>
 *   <li>分区名必须唯一且稳定，顺序决定 ZIP 内条目顺序。</li>
 *   <li>返回的行是有序的 {@code Map} 列表，键为列名；调用方按 {@code writerWithDefaultPrettyPrinter} 序列化。</li>
 *   <li>SQL 只读、只按 {@code userId} 过滤，不得返回凭证类列。</li>
 * </ul>
 */
public interface AccountExportPartitionProvider {

    /** ZIP 内条目名（不含 .json） */
    String partition();

    /** 写出顺序，升序 */
    int order();

    /** 导出该用户在此分区的数据行 */
    List<Map<String, Object>> export(Long userId);
}
