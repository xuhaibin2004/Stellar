package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.AccountToken;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 账号令牌 Mapper。
 *
 * <p>所有「消费 / 作废」都是条件 UPDATE，靠影响行数判断是否抢到；
 * 不要写成「先 select 再 update」，并发下会双消费。
 */
public interface AccountTokenMapper extends BaseMapper<AccountToken> {

    /** 消费：只有未使用且未过期才能置 used_at；返回 0 表示已被并发消费或已过期 */
    @Update("""
            UPDATE t_account_token
            SET used_at = #{now},
                updated_at = #{now}
            WHERE id = #{id}
              AND used_at IS NULL
              AND expires_at > #{now}
            """)
    int consume(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 签发新令牌前作废同用户同用途的旧令牌（used_at 语义包含「被新链接替换」） */
    @Update("""
            UPDATE t_account_token
            SET used_at = #{now},
                updated_at = #{now}
            WHERE user_id = #{userId}
              AND purpose = #{purpose}
              AND used_at IS NULL
            """)
    int invalidateUnused(@Param("userId") Long userId,
                         @Param("purpose") String purpose,
                         @Param("now") LocalDateTime now);

    /** 最近一条仍可用的令牌（账号安全页展示待确认换绑） */
    @Select("""
            SELECT *
            FROM t_account_token
            WHERE user_id = #{userId}
              AND purpose = #{purpose}
              AND used_at IS NULL
              AND expires_at > #{now}
            ORDER BY created_at DESC, id DESC
            LIMIT 1
            """)
    AccountToken findLatestPending(@Param("userId") Long userId,
                                   @Param("purpose") String purpose,
                                   @Param("now") LocalDateTime now);
}
