package com.stellarloft.common.lexicon;

import com.stellarloft.moderation.api.SensitiveWordSnapshot;

import java.util.Optional;

/**
 * 词库快照拉取 SPI：由参与热同步的业务服务各自实现（用已有的 OpenFeign 调治理服务
 * {@code GET /internal/sensitive-words/snapshot}）。
 *
 * <p><b>为什么是 SPI 而不是直接在这里写 Feign 客户端</b>：{@code common-web} 不允许引入
 * Spring Cloud / OpenFeign / Nacos（见 {@code backend/pom.xml} 的模块边界说明），
 * 所以「怎么跨服务调」由各服务决定，「什么时候调、怎么合并、失败怎么兜」统一在这里实现。
 *
 * <p><b>实现约定</b>：
 * <ul>
 *   <li>{@code currentVersion} 是调用方本地的动态版本号。实现应把它作为 {@code afterVersion}
 *       传给治理服务，让服务端在「版本未前进」时只读单行版本表就返回 {@code changed=false}
 *       （O(1)，不扫词条表）。</li>
 *   <li><b>允许抛异常</b>：治理服务不可达、迁移尚未建表、调用超时，直接抛出去即可。
 *       {@link SensitiveWordSyncCoordinator} 会统一捕获、限频记 WARN、保留内存里的旧词库
 *       继续拦截请求，并记一次 {@code failed} 指标——绝不让异常打崩启动或请求线程。</li>
 *   <li>返回 {@link Optional#empty()} 与返回 {@code changed=false} 的快照等价，都表示
 *       「本轮不动内核」。</li>
 * </ul>
 */
@FunctionalInterface
public interface SensitiveWordSnapshotSupplier {

    /**
     * 拉取快照。
     *
     * @param currentVersion 调用方当前的动态词库版本号（无动态词库时为 0）
     * @return 新快照；无可更新内容时返回 {@code Optional.empty()}
     */
    Optional<SensitiveWordSnapshot> fetchIfUpdated(long currentVersion);
}
