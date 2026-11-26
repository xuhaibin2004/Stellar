package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.UserRecoveryCode;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 恢复码 Mapper。这张表没有 deleted 列，不要写 deleted = 0；
 * consume 的条件 UPDATE 是一次性消费的唯一保证。
 */
public interface UserRecoveryCodeMapper extends BaseMapper<UserRecoveryCode> {

    /** 一次性消费：只有未使用的行能置 used_at；返回 0 表示已被并发使用 */
    @Update("""
            UPDATE t_user_recovery_code
            SET used_at = #{usedAt}
            WHERE user_id = #{userId}
              AND code_hash = #{codeHash}
              AND used_at IS NULL
            """)
    int consume(@Param("userId") Long userId,
                @Param("codeHash") String codeHash,
                @Param("usedAt") LocalDateTime usedAt);

    @Select("""
            SELECT COUNT(*)
            FROM t_user_recovery_code
            WHERE user_id = #{userId}
              AND used_at IS NULL
            """)
    int countUnused(@Param("userId") Long userId);

    /** 重生成恢复码：只删未使用行，已使用行保留审计 */
    @Delete("""
            DELETE FROM t_user_recovery_code
            WHERE user_id = #{userId}
              AND used_at IS NULL
            """)
    int deleteUnusedByUserId(@Param("userId") Long userId);

    /** 关闭 2FA：物理删除该用户全部恢复码 */
    @Delete("""
            DELETE FROM t_user_recovery_code
            WHERE user_id = #{userId}
            """)
    int deleteByUserId(@Param("userId") Long userId);
}