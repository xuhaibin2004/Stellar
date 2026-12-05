package com.stellarloft.content.map;

import com.stellarloft.content.entity.ContentUserProjection;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 用户投影表 Mapper。
 *
 * <p>写入采用「先插（不存在时）+ 再按 version 条件更新」两条语句，而不是
 * {@code ON DUPLICATE KEY UPDATE}：后者在 MySQL 8 与 H2 {@code MODE=MySQL} 的
 * {@code VALUES(col)} 语义差异较大，两条标准 SQL 在双库上行为完全一致。
 *
 * <p>{@code version} 条件更新保证乱序到达的旧事件不会覆盖新状态（幂等 + 单调）。
 */
@Mapper
public interface ContentUserProjectionMapper {

    /**
     * 不存在时插入；已存在则静默跳过（是否覆盖由 {@link #updateIfNewer} 按 version 决定）。
     *
     * <p>为什么不是 {@code INSERT ... SELECT ... WHERE NOT EXISTS}：MySQL 8.0 不允许
     * 缺少 {@code FROM} 子句的 {@code SELECT} 直接带 {@code WHERE}，该写法必然报
     * ERROR 1064；即使补上 {@code FROM DUAL}，两个并发事件同时通过 {@code NOT EXISTS}
     * 检查后再提交也会撞主键抛 {@code DuplicateKeyException}。
     *
     * <p>{@code INSERT IGNORE} 把「不存在才插」下沉为单条原子语句，主键冲突退化为
     * 0 行受影响，MySQL 8.0 与 H2 {@code MODE=MySQL} 行为一致（同
     * {@code OutboxMapper} 的用法）。
     */
    @Insert("""
            INSERT IGNORE INTO t_content_user_projection
                (user_id, username, nickname, avatar_url, role, status, deleted, version, updated_at)
            VALUES
                (#{p.userId}, #{p.username}, #{p.nickname}, #{p.avatarUrl}, #{p.role},
                 #{p.status}, #{p.deleted}, #{p.version}, #{p.updatedAt})
            """)
    int insertIfAbsent(@Param("p") ContentUserProjection projection);

    @Update("""
            UPDATE t_content_user_projection
            SET username = #{p.username},
                nickname = #{p.nickname},
                avatar_url = #{p.avatarUrl},
                role = #{p.role},
                status = #{p.status},
                deleted = #{p.deleted},
                version = #{p.version},
                updated_at = #{p.updatedAt}
            WHERE user_id = #{p.userId} AND version < #{p.version}
            """)
    int updateIfNewer(@Param("p") ContentUserProjection projection);

    @Select("SELECT * FROM t_content_user_projection WHERE user_id = #{userId}")
    ContentUserProjection selectByUserId(@Param("userId") Long userId);

    @Select("SELECT * FROM t_content_user_projection ORDER BY user_id LIMIT #{limit}")
    List<ContentUserProjection> selectAll(@Param("limit") int limit);
}
