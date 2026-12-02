package com.stellarloft.content.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.metrics.BlockMetrics;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.identity.api.BlockPair;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 内容互动写入口的拉黑守卫（双向拦截、fail-closed）。
 *
 * <p><b>为什么必须双向</b>：只拦被拉黑方会留下「单向霸凌漏洞」——A 拉黑 B 之后仍可以到 B 的帖子下
 * 恶意评论、点踩，而 B 完全无法回复或反制。
 *
 * <p><b>为什么 fail-closed</b>：identity 不可用时放行，等于让拉黑当场失效。这 12 条写路径原本就依赖
 * fail-closed 的 {@code requireActiveUser}，因此不构成新增的故障域。
 *
 * <p><b>调用铁律</b>（违反其中任何一条都会造成真实故障）：
 * <ol>
 *   <li>必须在 {@code TransactionTemplate} <b>之前</b>调用——不能持数据库连接等 Feign 网络 I/O；</li>
 *   <li>必须在 {@code ContentQuotaService.reserve} 与 {@code CommentRateLimiter.tryAcquire}
 *       <b>之前</b>调用——被拦截的请求不该白扣每日创作配额或触发限流惩罚；</li>
 *   <li>必须在「内容存在性 / 可见性」校验<b>之后</b>调用——否则会因拉黑提前泄漏非公开资源的存在性。</li>
 * </ol>
 *
 * <p><b>放行边界</b>：撤回类操作（{@code unlike} / {@code unfavorite} / {@code cancelUpvote} /
 * {@code cancelDownvote} / {@code unfollow}）与删除自己的内容一律不拦截——互黑后用户仍须能清理
 * 历史互动，否则状态永久卡死。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentBlockGuard {

    /** 对方（内容作者 / 被回复者）拉黑了操作者 */
    public static final String TARGET_BLOCKED_MESSAGE = "对方已限制与你的互动";

    /** 操作者拉黑了对方 */
    public static final String ACTOR_BLOCKED_MESSAGE = "你已拉黑对方，请先解除";

    private final UserFacade userFacade;

    /**
     * 校验操作者与目标作者之间不存在任一方向的拉黑关系，命中即抛 409/20005。
     *
     * <p>自己给自己内容的操作（{@code targetUserId} 等于 {@code actorId}）会被过滤掉，
     * 全部目标都被过滤时<b>不发起 RPC</b>——自互动零额外开销。
     *
     * <p>两个方向作为同一次权威查询提交，避免只查一个方向而漏掉另一个。
     * 判定优先级对齐 {@code MessageServiceImpl}：先报「对方限制了你」，再报「你已拉黑对方」。
     *
     * @param actorId        操作者用户 ID
     * @param targetUserIds  需要校验的目标作者（内容作者、被回复父评论作者等），可为 null
     */
    public void assertNotBlocked(Long actorId, Long... targetUserIds) {
        if (actorId == null || targetUserIds == null || targetUserIds.length == 0) {
            return;
        }
        Set<Long> targets = new LinkedHashSet<>();
        for (Long targetUserId : targetUserIds) {
            if (targetUserId != null && !targetUserId.equals(actorId)) {
                targets.add(targetUserId);
            }
        }
        if (targets.isEmpty()) {
            // 自互动：不发 RPC
            return;
        }
        List<BlockPair> pairs = targets.stream()
                .flatMap(targetId -> Stream.of(
                        new BlockPair(targetId, actorId), new BlockPair(actorId, targetId)))
                .toList();
        Set<BlockPair> blocked = userFacade.checkBlockedPairs(pairs);
        if (blocked == null || blocked.isEmpty()) {
            return;
        }
        for (Long targetId : targets) {
            if (blocked.contains(new BlockPair(targetId, actorId))) {
                BlockMetrics.recordIntercepted("content", "write_guard",
                        true, blocked.contains(new BlockPair(actorId, targetId)));
                log.debug("互动被对方拉黑拦截: actorId={}, targetId={}", actorId, targetId);
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, TARGET_BLOCKED_MESSAGE);
            }
        }
        for (Long targetId : targets) {
            if (blocked.contains(new BlockPair(actorId, targetId))) {
                BlockMetrics.recordIntercepted("content", "write_guard", false, true);
                log.debug("互动被自身拉黑拦截: actorId={}, targetId={}", actorId, targetId);
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, ACTOR_BLOCKED_MESSAGE);
            }
        }
    }
}
