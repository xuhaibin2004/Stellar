package com.stellarloft.moderation.api;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 词库快照（{@code GET /internal/sensitive-words/snapshot} 的响应体，零框架依赖）。
 *
 * <p>两个字段共同表达「你要不要覆盖本地词库」：
 * <ul>
 *   <li>{@code changed = false}：请求带的 {@code afterVersion} 已经是最新，{@code words} 必为空列表。
 *       这是周期对账的常态（绝大多数轮次无事发生），治理侧只查单行版本表就返回，不扫词条表。</li>
 *   <li>{@code changed = true}：{@code words} 是<b>当前全部启用规则</b>的全量集合，不是增量。
 *       消费端必须整体替换动态规则（而不是 {@code addAll}），否则停用与删除永远不会生效。</li>
 * </ul>
 *
 * <p>{@code version} 与 {@code words} 由治理侧在同一个只读事务里读出，因此二者严格属于同一
 * 提交快照——不会出现「拿到 v10 的版本号却混进 v11 的半截数据」。
 *
 * @param version   词库版本号（对应 {@code t_sensitive_word_meta.version}；元数据缺失时为 0）
 * @param updatedAt 该版本的最后变更时间；元数据缺失时为 {@code null}
 * @param changed   相对调用方给出的 {@code afterVersion} 是否有变化
 * @param words     全量启用规则；{@code changed = false} 时为空列表
 */
public record SensitiveWordSnapshot(long version, LocalDateTime updatedAt, boolean changed,
        List<SensitiveWordEntry> words) {

    public SensitiveWordSnapshot {
        // 反序列化路径可能传 null（老版本服务、空 body），统一收敛成空列表，
        // 避免调用方在「changed=true 但 words=null」上踩 NPE
        words = words == null ? List.of() : List.copyOf(words);
    }

    /** 无变化的轻量响应：周期对账命中「版本未前进」时用 */
    public static SensitiveWordSnapshot unchanged(long version, LocalDateTime updatedAt) {
        return new SensitiveWordSnapshot(version, updatedAt, false, List.of());
    }
}
