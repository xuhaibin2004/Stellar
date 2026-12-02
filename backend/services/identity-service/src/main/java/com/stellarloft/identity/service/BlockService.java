package com.stellarloft.identity.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.identity.api.BlockDirection;
import com.stellarloft.identity.vo.BlockedUserItem;

import java.util.List;

/**
 * 屏蔽服务：单向记录、双向阻断。
 *
 * <p>「双向阻断」的完整口径（P0 写路径）：
 * <ul>
 *   <li>私信发送（{@code MessageServiceImpl}，fail-closed）；</li>
 *   <li>关注（{@link FollowService#follow}，持用户行锁后校验）；</li>
 *   <li>内容互动写共 12 处——评论 / 回复 / 回答 / 点赞 / 收藏 / 投票 / 采纳等，
 *       由 content 侧的 {@code ContentBlockGuard} 通过
 *       {@code /internal/users/blocks/batch} 校验（fail-closed）；</li>
 *   <li>站内社交通知与邮件镜像（{@code NotificationServiceImpl.persist}，治理/安全类豁免）。</li>
 * </ul>
 *
 * <p>拉黑时会在同一事务内自动解除双方既有的双向关注关系，避免「幽灵粉丝」。
 *
 * <p>「登录态双向读隔离」（P1）已全量落地：
 * <ul>
 *   <li>个人主页与 {@code by-username}：发起方看到脱敏壳页，被拉黑方访问返回 403；</li>
 *   <li>粉丝/关注列表、声望、徽章墙；</li>
 *   <li>全站搜索与联想、推荐流与相关推荐；</li>
 *   <li>帖子/问题/回答等内容列表，以及三类评论区（顶级评论、预览回复、回复分页与
 *       {@code replyCount}）；</li>
 *   <li>我的收藏夹。</li>
 * </ul>
 * 以上读路径统一经 {@code UserFacade.listBlockedRelationIds} 过滤。
 *
 * <p>匿名边界：{@code viewerId == null} 的游客不查询拉黑关系，公开内容仍按原样可读。
 *
 * <p>基础设施：{@code BlockCache} 缓存双向方向判定，{@code UserBlock.MAX_BLOCKED = 500}
 * 限制单用户屏蔽上限，{@code BlockRateLimiter} 限制屏蔽操作 30 次/分钟，
 * {@code BlockPrimaryReader} 以 {@code readOnly = false} 回源主库规避主从延迟。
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

    /**
     * 查询 actor 与 target 之间的屏蔽方向（走 {@code BlockCache}）。
     *
     * <p>任一端为 null 或双方相同 → {@link BlockDirection#NONE}。
     */
    BlockDirection checkDirection(Long actorId, Long targetId);

    /**
     * 合并去重「我拉黑的」与「拉黑我的」用户 ID，{@code out} 优先保留，总数不超过 {@code limit}。
     *
     * <p>{@code userId == null || limit <= 0} 返回空列表。
     */
    List<Long> listBlockedRelationIds(Long userId, int limit);
}
