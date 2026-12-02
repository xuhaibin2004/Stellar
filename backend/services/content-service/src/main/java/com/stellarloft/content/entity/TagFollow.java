package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 标签关注关系实体（t_tag_follow，标签关注轮次 V52 新增）。
 *
 * <p>单向关系：{@code user_id} 关注 {@code tag_id}，不区分「粉丝 / 关注」两个方向，
 * 也没有关注别人的反向语义（那是 identity 的 {@code t_user_follow}）。
 *
 * <p>两条约束：
 * <ul>
 *   <li><b>幂等</b>：{@code uk_tag_follow(user_id, tag_id)} 是并发重复关注的最后一道防线，
 *       应用层先 {@code SELECT ... FOR UPDATE} 锁住该用户的关注区间再判上限，避免先查后插的 TOCTOU；</li>
 *   <li><b>计数不漂移</b>：只有插入真正成功才给 {@code t_tag.follower_count} +1，
 *       只有删除影响行数为 1 才 -1；合并与账号清理一律用 COUNT 重算兜底。</li>
 * </ul>
 */
@Getter
@Setter
@TableName("t_tag_follow")
public class TagFollow {

    /**
     * 单个用户最多关注的标签数。
     *
     * <p>与 identity 的 {@code UserFollow.MAX_FOLLOWING = 500} 刻意取不同值：标签总量远小于用户总量，
     * 100 个已足够覆盖「关注所有技术方向」，同时让关注流 SQL 的 {@code IN} 参数保持有界。
     */
    public static final int MAX_FOLLOWING = 100;

    @TableId
    private Long id;

    /** 关注者用户 ID */
    private Long userId;

    /** 被关注的标签 ID */
    private Long tagId;

    /** 关注时间（我的关注列表按此倒序；为空时由列默认值填充） */
    private LocalDateTime createdAt;
}
