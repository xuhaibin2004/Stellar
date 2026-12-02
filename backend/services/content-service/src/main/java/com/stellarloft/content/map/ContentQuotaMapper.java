package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;

/**
 * 每日创作配额 Mapper。
 *
 * <p>先条件 UPDATE，未命中再 INSERT；并发下由唯一键兜底，捕获冲突后重试
 * 条件 UPDATE。两步都不使用「先 COUNT 再写」，避免 TOCTOU。
 */
@Mapper
public interface ContentQuotaMapper {

    @Select("""
            SELECT EXISTS (SELECT 1 FROM t_content_daily_quota
              WHERE user_id = #{userId} AND quota_date = #{quotaDate}
                AND quota_type = #{quotaType} AND used >= #{limit})
            """)
    boolean isExhausted(@Param("userId") Long userId, @Param("quotaDate") LocalDate quotaDate,
                        @Param("quotaType") String quotaType, @Param("limit") int limit);

    /** 行已存在且未达上限时原子 +1；返回 1 表示占位成功 */
    @Update("""
            UPDATE t_content_daily_quota
            SET used = used + 1, updated_at = CURRENT_TIMESTAMP
            WHERE user_id = #{userId}
              AND quota_date = #{quotaDate}
              AND quota_type = #{quotaType}
              AND used < #{limit}
            """)
    int incrementIfBelow(@Param("userId") Long userId,
                         @Param("quotaDate") LocalDate quotaDate,
                         @Param("quotaType") String quotaType,
                         @Param("limit") int limit);

    /** 首次占位：并发下由主键唯一约束兜底 */
    @Insert("""
            INSERT INTO t_content_daily_quota (user_id, quota_date, quota_type, used)
            VALUES (#{userId}, #{quotaDate}, #{quotaType}, 1)
            """)
    int insertInitial(@Param("userId") Long userId,
                      @Param("quotaDate") LocalDate quotaDate,
                      @Param("quotaType") String quotaType);

    /** 清理历史配额行 */
    @Delete("DELETE FROM t_content_daily_quota WHERE quota_date < #{before} LIMIT #{limit}")
    int deleteBefore(@Param("before") LocalDate before, @Param("limit") int limit);
}
