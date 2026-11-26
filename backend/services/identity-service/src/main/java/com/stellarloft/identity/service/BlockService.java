package com.stellarloft.identity.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.identity.vo.BlockedUserItem;

/**
 * 屏蔽服务：单向记录、双向阻断。
 *
 * <p>「双向阻断」的完整口径（本轮 P0）：
 * <ul>
 *   <li>私信发送（{@code MessageServiceImpl}，fail-closed）；</li>
 *   <li>关注（{@link FollowService#follow}，持用户行锁后校验）；</li>
 *   <li>内容互动写操作——评论 / 回复 / 回答 / 点赞 / 收藏 / 投票 / 采纳，
 *       由 content 侧的 {@code ContentBlockGuard} 通过
 *       {@code /internal/users/blocks/batch} 校验（fail-closed）；</li>
 *   <li>站内通知与邮件镜像（{@code NotificationServiceImpl.persist}，治理/安全类豁免）。</li>
 * </ul>
 *
 * <p>拉黑时会在同一事务内自动解除双方既有的双向关注关系，避免「幽灵粉丝」。
 *
 * <p><b>尚未实现（P1）</b>：个人主页、粉丝/关注列表、声望、徽章墙、全站搜索与联想、
 * 推荐流、内容列表与评论区的读路径隔离。这些路径目前仍按原样返回，
 * 被拉黑方在登录态下仍可读取对方的公开主页与作品。
 *
 * <p>只读能力 {@link BlockFacade#isBlocked} 与 {@link BlockFacade#findBlockedPairs} 由本接口继承，
 * 跨候选模块只依赖契约层。
 */
public interface BlockService extends BlockFacade {

    /**
     * 拉黑：幂等（重复拉黑直接成功）；参数为 null 或自己拉黑自己 → 400；
     * <b>发起方或目标用户</b>不存在 → 404（发起方并发注销时不允许留下孤儿拉黑行）。
     *
     * <p>同一事务内自动解除双方既有的双向关注关系并回扣粉丝/关注计数。
     */
    void block(Long blockerId, Long blockedId);

    /**
     * 解除拉黑：幂等（未拉黑也返回成功）。参数为 null 或自己解除自己 → 400。
     * 不恢复拉黑时被解除的关注关系。
     */
    void unblock(Long blockerId, Long blockedId);

    /**
     * 我拉黑的用户列表（按拉黑时间倒序）。
     */
    PageResult<BlockedUserItem> pageBlocked(Long userId, int page, int pageSize);
}
