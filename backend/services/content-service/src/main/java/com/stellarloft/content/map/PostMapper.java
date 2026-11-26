package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.Post;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.stellarloft.content.service.PostViewService;

/**
 * 帖子表 Mapper。仅 content 模块内部使用。
 *
 * <p>计数类 SQL 统一约定：一条语句同时调整「业务计数」与 hot_score，且用
 * GREATEST(..., 0) 兜底不为负，避免「读-改-写」在并发下丢更新。
 */
public interface PostMapper extends BaseMapper<Post> {

    /**
     * 以悲观排他锁读取帖子行。写路径（发布/编辑/删除/审核/隐藏）必须使用本方法，
     * 避免并发状态迁移重复调整板块、标签、作者计数与声望。
     */
    @Select("SELECT * FROM t_post WHERE id = #{postId} AND deleted = 0 FOR UPDATE")
    Post selectByIdForUpdate(@Param("postId") Long postId);

    @Select("SELECT * FROM t_post WHERE id = #{postId} AND deleted = 0 AND ("
            + ContentVisibility.ACTIVE_AUTHOR + " OR author_id = #{viewerId})")
    Post selectVisibleById(@Param("postId") Long postId, @Param("viewerId") Long viewerId);

    /**
     * 浏览数 +1 且热度 +1（仅「当天首次浏览」时由 PostViewService 调用）。
     * 只更新未删除的行：帖子被删后不再计数。
     */
    @Update("UPDATE t_post SET view_count = view_count + 1, hot_score = hot_score + 1 WHERE id = #{postId} AND deleted = 0")
    int incrementViewCountAndHotScore(@Param("postId") Long postId);

    /**
     * 浏览数批量回刷：把 Redis 聚合的当日增量一次性写回，浏览数与热度同时 +delta。
     *
     * <p>与 {@link #incrementViewCountAndHotScore(Long)} 的区别只在于「一次 +N 而不是 +1」，
     * 由 {@code ViewFlushJob} 每几分钟调用一次，把「每次浏览一次 UPDATE」压成「每批一次 UPDATE」。
     */
    @Update("UPDATE t_post SET view_count = view_count + #{delta}, hot_score = hot_score + #{delta} "
            + "WHERE id = #{postId} AND deleted = 0")
    int addViewCountAndHotScore(@Param("postId") Long postId, @Param("delta") long delta);

    /** 评论数调整（含回复），同时热度 += 15 * delta */
    @Update("UPDATE t_post SET comment_count = GREATEST(comment_count + #{delta}, 0), "
            + "hot_score = GREATEST(hot_score + #{delta} * 15, 0) WHERE id = #{postId} AND deleted = 0")
    int adjustCommentCount(@Param("postId") Long postId, @Param("delta") int delta);

    /** 点赞数调整，同时热度 += 5 * delta */
    @Update("UPDATE t_post SET like_count = GREATEST(like_count + #{delta}, 0), "
            + "hot_score = GREATEST(hot_score + #{delta} * 5, 0) WHERE id = #{postId} AND deleted = 0")
    int adjustLikeCount(@Param("postId") Long postId, @Param("delta") int delta);

    /** 收藏数调整，同时热度 += 10 * delta */
    @Update("UPDATE t_post SET favorite_count = GREATEST(favorite_count + #{delta}, 0), "
            + "hot_score = GREATEST(hot_score + #{delta} * 10, 0) WHERE id = #{postId} AND deleted = 0")
    int adjustFavoriteCount(@Param("postId") Long postId, @Param("delta") int delta);

}
