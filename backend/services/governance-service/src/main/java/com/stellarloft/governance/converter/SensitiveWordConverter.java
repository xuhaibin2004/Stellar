package com.stellarloft.governance.converter;

import com.stellarloft.governance.entity.SensitiveWord;
import com.stellarloft.governance.vo.AdminSensitiveWordItem;
import com.stellarloft.moderation.api.SensitiveWordEntry;

/**
 * {@link SensitiveWord} 的 Entity ↔ VO / 契约转换。
 *
 * <p>两条出口刻意收在不同方法里，因为它们的<b>可见面</b>完全不同：
 * <ul>
 *   <li>{@link #toAdminItem}：后台管理面，ADMIN 才能看，含原文 / 分类 / 备注 / 操作人；</li>
 *   <li>{@link #toEntry}：下发给全站消费端的规则，<b>只有归一化词与匹配模式</b>。
 *       原始录入文本、分类、备注、操作人一律不带——快照要过 Feign 反序列化、可能被日志框架
 *       打印、可能被链路追踪采样，多带一个字段就多一条泄露路径。</li>
 * </ul>
 */
public final class SensitiveWordConverter {

    private SensitiveWordConverter() {
    }

    /** 后台词条项（仅 ADMIN 可见） */
    public static AdminSensitiveWordItem toAdminItem(SensitiveWord row) {
        return new AdminSensitiveWordItem(
                row.getId(),
                row.getWord(),
                row.getNormalizedWord(),
                row.getCategory(),
                row.getMatchMode(),
                isActive(row),
                row.getSource(),
                row.getRemark(),
                row.getCreatedBy(),
                row.getUpdatedBy(),
                row.getCreatedAt(),
                row.getUpdatedAt());
    }

    /**
     * 下发给消费端的规则（最小面）。
     *
     * @throws IllegalArgumentException 归一化词为空（脏行）；调用方应逐条兜住，
     *                                  一条坏数据不该让整份快照失败
     */
    public static SensitiveWordEntry toEntry(SensitiveWord row) {
        return new SensitiveWordEntry(row.getNormalizedWord(), row.getMatchMode());
    }

    /** {@code is_active} 为 {@code 1} 才算启用；{@code null} 按停用处理（脏数据不放大拦截面） */
    public static boolean isActive(SensitiveWord row) {
        return row.getIsActive() != null && row.getIsActive() == 1;
    }
}
