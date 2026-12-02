package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.PostViewDaily;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Delete;
import java.time.LocalDate;

import java.util.List;

/**
 * 帖子按日浏览去重表 Mapper。仅 content 模块内部使用。
 */
public interface PostViewMapper extends BaseMapper<PostViewDaily> {

    @Delete("DELETE FROM t_post_view_daily WHERE view_date < #{before} LIMIT #{limit}")
    int deleteBefore(@Param("before") LocalDate before, @Param("limit") int limit);

    /**
     * 批量落库按日浏览行；唯一键冲突的行静默跳过，供多实例回刷幂等使用。
     */
    @Insert("""
            <script>
            INSERT IGNORE INTO t_post_view_daily (id, post_id, viewer_key, view_date, created_at)
            VALUES
            <foreach collection="rows" item="row" separator=",">
              (#{row.id}, #{row.postId}, #{row.viewerKey}, #{row.viewDate}, #{row.createdAt})
            </foreach>
            </script>
            """)
    int insertIgnoreBatch(@Param("rows") List<PostViewDaily> rows);
}
