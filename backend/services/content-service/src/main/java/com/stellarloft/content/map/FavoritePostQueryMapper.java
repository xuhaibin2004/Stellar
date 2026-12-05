package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 我的收藏的只读联表查询。
 *
 * <p><b>边界例外（刻意保留）</b>：本 Mapper 会 JOIN 到 content 模块的 t_post，
 * 但**只做 SELECT、不修改 content 表**。这样做的原因是：
 * 收藏关系在 interaction、帖子组装在 content，若把联表放到 content 就会让
 * content 反向依赖 interaction，破坏「content 不得反向依赖评论/互动/通知」的单向依赖。
 *
 * <p>分页与总数由 MyBatis-Plus 的分页插件在这条 SQL 上完成（一次查询取一页 ID + 一次 count）。
 */
public interface FavoritePostQueryMapper {

    /**
     * 取某用户收藏的、仍公开可见的帖子 ID，按收藏时间倒序。
     * 已删除或转草稿的帖子自动不出现（status / deleted 两个条件都在 SQL 里）。
     */
    @Select("<script>"
            + "SELECT p.id FROM t_post_favorite f "
            + "JOIN t_post p ON p.id = f.post_id "
            + "WHERE f.user_id = #{userId} AND p.status = 'PUBLISHED' AND p.deleted = 0 "
            + "AND NOT EXISTS (SELECT 1 FROM t_content_user_projection au WHERE au.user_id = p.author_id "
            + "AND (au.deleted = 1 OR au.status IN ('BANNED','DISABLED'))) "
            + "<if test=\"blockedIds != null and blockedIds.size() > 0\">"
            + "AND p.author_id NOT IN "
            + "<foreach collection=\"blockedIds\" item=\"blockedId\" open=\"(\" separator=\",\" close=\")\">"
            + "#{blockedId}"
            + "</foreach>"
            + "</if>"
            + " ORDER BY f.created_at DESC, f.id DESC"
            + "</script>")
    IPage<Long> selectFavoritePostIds(IPage<Long> page, @Param("userId") Long userId,
                                      @Param("blockedIds") List<Long> blockedIds);

    /** 兼容旧调用：不追加拉黑过滤。 */
    default IPage<Long> selectFavoritePostIds(IPage<Long> page, Long userId) {
        return selectFavoritePostIds(page, userId, List.of());
    }
}
