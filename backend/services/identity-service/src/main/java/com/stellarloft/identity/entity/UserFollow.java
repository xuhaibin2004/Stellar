package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 用户关注关系（t_user_follow）。
 *
 * <p>关注关系是「当前事实」，取消关注即物理删除（便于再次关注），因此不加逻辑删除列；
 * 唯一键 uk_follow(follower_id, followee_id) 是并发幂等的最后一道防线。
 */
@Getter
@Setter
@TableName("t_user_follow")
public class UserFollow {

    /** 单用户关注上限（超出时拒绝新的关注；关注流过滤也按此上限取最近 500） */
    public static final int MAX_FOLLOWING = 500;

    @TableId
    private Long id;

    /** 关注者用户 ID */
    private Long followerId;

    /** 被关注者用户 ID */
    private Long followeeId;

    /** 关注时间（粉丝 / 关注列表按此倒序） */
    private LocalDateTime createdAt;
}