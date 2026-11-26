package com.stellarloft.identity.api;

import java.util.Collection;
import java.util.Set;

/**
 * 拉黑关系查询契约（identity 候选服务对外暴露的最小能力）。
 *
 * <p>私信、通知与内容写守卫等跨候选模块只判断「能否互相发消息 / 互动」，不需要拉黑 / 解除 / 列表能力，
 * 因此这里只暴露两个只读方法；写操作留在 {@code BlockService}（identity 内部）。
 *
 * <p>本接口必须保持零框架依赖（{@code ApiPurityTest} 门禁）：只用 {@code java.util} 与同包 DTO。
 */
public interface BlockFacade {

    /**
     * blocker 是否已拉黑 blocked。
     *
     * <p>blocker 为 null（游客）直接返回 false——禁止把 null 传给 LambdaQueryWrapper.eq
     * （eq(col, null) 永不成立，第三轮已踩过）。
     *
     * <p><b>这是单点查询</b>：走 {@code GET /internal/users/blocks/check}（读池）。需要同时判断
     * 双向关系时改用 {@link #findBlockedPairs}，一次批量往返即可，不必串行发两次 RPC。
     */
    boolean isBlocked(Long blockerId, Long blockedId);

    /**
     * 批量查询：返回入参中<b>真实存在</b>的屏蔽关系（可能少于入参）。
     *
     * <p>为什么要有这个批量方法：判断「双方是否互相拉黑」需要 {@code (a→b)} 与 {@code (b→a)} 两条，
     * 用 {@link #isBlocked} 串行发两次会有两个问题——多一次网络往返；更关键的是单点查询走读池，
     * 刚提交的拉黑关系在从库延迟窗口内读不到，会放行本该拦截的请求。批量接口走主库，
     * 且实现方一律 fail-closed（超时 / 5xx / 空响应抛 {@code 50000}，绝不当成「没有拉黑」）。
     *
     * <p>约定：
     * <ul>
     *   <li>入参为 null 或空 → 直接返回空集合，不发 RPC；</li>
     *   <li>任一端为 null 的 Pair 由实现方过滤，不参与查询；</li>
     *   <li>返回值非 null（失败要么抛异常，要么返回空集合）。</li>
     * </ul>
     */
    Set<BlockPair> findBlockedPairs(Collection<BlockPair> pairs);
}
