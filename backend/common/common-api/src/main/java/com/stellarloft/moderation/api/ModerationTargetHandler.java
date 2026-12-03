package com.stellarloft.moderation.api;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 处置目标的扩展点：每种举报 / 处置目标类型由数据所有者实现，治理只依赖本接口。
 *
 * <p>设计意图：治理不再 import 任何内容服务或实体，拆进程时只需把实现换成内部端点客户端。
 * 目标类型取值必须来自 {@link ReportTargetType} 的八个常量，缺一个或重复一个都会在启动期失败。
 *
 * <p>能力矩阵（未覆写的能力走默认实现抛「不支持」）：
 * <table border="1">
 *   <caption>目标类型与能力</caption>
 *   <tr><th>targetType</th><th>snapshot</th><th>adminRef</th><th>flag</th><th>delete</th><th>review</th></tr>
 *   <tr><td>POST</td><td>✓</td><td>✓</td><td>✓</td><td>✓</td><td>✓</td></tr>
 *   <tr><td>QUESTION</td><td>✓</td><td>✓</td><td>✓</td><td>✓</td><td>✓</td></tr>
 *   <tr><td>ANSWER</td><td>✓</td><td>✓</td><td>仅 HIDE</td><td>✓</td><td>✓</td></tr>
 *   <tr><td>COMMENT</td><td>✓</td><td>✓</td><td>—</td><td>✓</td><td>—</td></tr>
 *   <tr><td>ANSWER_COMMENT</td><td>✓</td><td>✓</td><td>—</td><td>✓</td><td>—</td></tr>
 *   <tr><td>QUESTION_COMMENT</td><td>✓</td><td>✓</td><td>—</td><td>✓</td><td>—</td></tr>
 *   <tr><td>MESSAGE</td><td>✓</td><td>✓</td><td>—</td><td>✓</td><td>—</td></tr>
 *   <tr><td>USER</td><td>✓</td><td>—</td><td>—</td><td>—</td><td>—</td></tr>
 * </table>
 */
public interface ModerationTargetHandler {

    /** 取值必须是 {@link ReportTargetType} 的八个常量之一 */
    String targetType();

    /** 举报快照：只放行公开可见目标；不可见抛 20004（口径留在所有者） */
    TargetSnapshot snapshot(Long targetId, Long reporterId);

    /** 后台引用：允许读到 HIDDEN / DRAFT，带状态、标志位与父链（USER 等不支持的类型走默认抛错） */
    default AdminTargetRef adminRef(Long targetId) {
        throw unsupported();
    }

    /**
     * 批量后台引用（治理运营轮次新增）：一次返回多个目标的 {@link AdminTargetRef}，
     * 供治理侧批量审核 / 批量处置做 O(1) 批量预检（消除 N 次单查 RPC）。
     *
     * <p>默认实现逐个调用 {@link #adminRef(Long)}（本地调用无网络成本）；
     * 目标已不存在（20004）的 id 不出现在结果 Map 中（调用方按「缺失 = 目标已删除」处理），
     * 其它异常原样上抛。远程代理实现（如治理侧 Feign 适配）应覆写为真正的批量端点。
     */
    default Map<Long, AdminTargetRef> adminRefs(Collection<Long> targetIds) {
        Map<Long, AdminTargetRef> refs = new LinkedHashMap<>();
        if (targetIds == null || targetIds.isEmpty()) {
            return refs;
        }
        for (Long targetId : targetIds) {
            if (targetId == null || refs.containsKey(targetId)) {
                continue;
            }
            try {
                refs.put(targetId, adminRef(targetId));
            } catch (BizException e) {
                if (e.getErrorCode() != ErrorCode.NOT_FOUND) {
                    throw e;
                }
            }
        }
        return refs;
    }

    /** 处置标志：post / question 覆写；其他类型默认不支持 */
    default AdminTargetRef applyFlag(Long targetId, Flag flag, boolean value) {
        throw unsupported();
    }

    /** 删除：post / question / answer / comment / 两类评论 / message 覆写；USER 不支持 */
    default void delete(Long targetId) {
        throw unsupported();
    }

    /** 审核队列：post / question / answer 覆写 */
    default ModerationQueuePage reviewPage(int page, int pageSize) {
        throw unsupported();
    }

    default int countPendingReview() {
        throw unsupported();
    }

    default AdminTargetRef approve(Long targetId) {
        throw unsupported();
    }

    default AdminTargetRef reject(Long targetId, String note) {
        throw unsupported();
    }

    /**
     * 申诉通过后恢复发布：仅允许 REJECTED → PUBLISHED，非 REJECTED 抛 409 STATE_NOT_ALLOWED。
     * 默认实现未支持；post / question / answer 需覆写（见 approveRejectedFromAppeal 对接）。
     */
    default AdminTargetRef approveRejected(Long targetId) {
        throw unsupported();
    }

    /**
     * 含软删行的归属查询：返回目标作者，目标物理不存在返回 {@code null}。
     *
     * <p><b>与 {@link #adminRef(Long)} 的区别</b>：{@code adminRef} 走常规查询，被
     * {@code @TableLogic} 过滤，逻辑删除后必然 404；本方法由数据所有者用显式 SQL
     * 绕过逻辑删除，只暴露「作者 + 是否已删除」这两个申诉取证必需字段，
     * 不返回标题、状态、父链等任何正文信息。
     *
     * <p>用途：{@code CONTENT_DELETE} 申诉必须证明「目标确实是本人作品」——
     * 内容删除后已不可读，若拿不到作者就只能放任任意登录用户替他人内容刷申诉，
     * 并借申诉详情泄露他人的原删除理由。
     *
     * <p>实现方必须只读，且不得把本方法当作内容可读性判断（{@code deleted=true} 时内容已不可见）。
     */
    default TargetOwnership ownership(Long targetId) {
        throw unsupported();
    }

    /**
     * 未实现的能力被调用时的显式失败。
     *
     * <p>正常路径不可达（治理只对支持该能力的类型调用）；保留它是为了让新增目标类型时
     * 「忘了实现」变成显式错误，而不是静默空操作。
     */
    default BizException unsupported() {
        return new BizException(ErrorCode.VALIDATION_FAILED, "该目标类型不支持此操作");
    }

    /** 处置标志位 */
    enum Flag {
        PIN, FEATURE, HIDE, LOCK
    }

    /** 举报快照：作者 / 摘要 / 父内容 ID */
    record TargetSnapshot(Long authorId, String title, Long contextId) {
    }

    /** 后台引用：允许读到 HIDDEN / DRAFT，携带跳转通知所需的六维父链 */
    record AdminTargetRef(Long id, Long authorId, String title, String status,
                          Boolean pinned, Boolean featured, Boolean locked,
                          TargetParents parents) {
    }

    /**
     * 含软删行的归属快照（申诉取证专用，最小暴露面）。
     *
     * @param targetId 目标 ID
     * @param authorId 作者用户 ID
     * @param deleted  是否已逻辑删除（{@code true} 表示内容已不对用户可见）
     */
    record TargetOwnership(Long targetId, Long authorId, boolean deleted) {
    }

    /** 处置通知事件（ContentModeratedEvent）所需的 6 个定位 ID（对应字段缺失传 null） */
    record TargetParents(Long postId, Long questionId, Long answerId,
                         Long commentId, Long answerCommentId, Long questionCommentId) {
    }

    /** 队列项作者 */
    record AuthorRef(Long id, String nickname, String avatarUrl, String role) {
    }

    /** 审核队列分页 */
    record ModerationQueuePage(List<ModerationQueueItem> items, int total, int page, int pageSize) {
    }

    /** 审核队列项 */
    record ModerationQueueItem(String targetType, Long id, String title, String summary,
                               AuthorRef author, LocalDateTime createdAt) {
    }
}
