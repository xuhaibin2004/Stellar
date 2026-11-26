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
 * <p>读路径隔离（主页、粉丝列表、搜索、推荐、内容列表）尚未实现，见 {@code BlockService} 的说明。
 *
 * <p>解除拉黑即物理删除（与关注关系同构），因此不加逻辑删除列；
 * 唯一键 uk_blocker_blocked(blocker_id, blocked_id) 是并发幂等的最后一道防线。
 */
@Getter
@Setter
@TableName("t_user_block")
public class UserBlock {

    @TableId
    private Long id;

    /** 拉黑发起人 */
    private Long blockerId;

    /** 被拉黑用户 */
    private Long blockedId;

    /** 拉黑时间（已屏蔽列表按此倒序） */
    private LocalDateTime createdAt;
}