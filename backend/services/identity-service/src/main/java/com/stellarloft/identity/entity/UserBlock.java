package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 用户屏蔽关系（t_user_block）。
 *
 * <p>屏蔽是「单向记录、双向阻断」：A 拉黑 B 后，B 不能给 A 发私信（对方拒收），
 * A 也不能给 B 发（提示先解除）；双方还不能互相关注、评论、点赞、收藏、投票或 @ 提醒。
 * 拉黑时自动解除双方既有的双向关注关系。
 *
 * <p>登录态读路径同样双向隔离：个人主页（发起方脱敏壳页、被拉黑方 403）、{@code by-username}、
 * 粉丝/关注列表、声望、徽章墙、全站搜索与联想、推荐流与相关推荐、内容列表、三类评论区
 * 以及我的收藏夹。匿名游客（{@code viewerId == null}）不查询拉黑关系。
 * 基础设施：{@code BlockCache}、{@code MAX_BLOCKED = 500}、{@code BlockRateLimiter}（30 次/分钟）、
 * {@code BlockPrimaryReader}（回源主库）。完整口径见 {@code BlockService}。
 *
 * <p>解除拉黑即物理删除（与关注关系同构），因此不加逻辑删除列；
 * 唯一键 uk_blocker_blocked(blocker_id, blocked_id) 是并发幂等的最后一道防线。
 */
@Getter
@Setter
@TableName("t_user_block")
public class UserBlock {

    /** 单用户屏蔽上限（超出时拒绝新的拉黑；已屏蔽列表与缓存均按此上限收敛） */
    public static final int MAX_BLOCKED = 500;

    @TableId
    private Long id;

    /** 拉黑发起人 */
    private Long blockerId;

    /** 被拉黑用户 */
    private Long blockedId;

    /** 拉黑时间（已屏蔽列表按此倒序） */
    private LocalDateTime createdAt;
}
