package com.stellarloft.mail.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.mail.entity.EmailUnsubscribeToken;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 退订 token：按 token 精确查找 / 复用同用户同类别的未使用 token / 一次性消费。
 *
 * <p>所有 SQL 都是普通 @Select / @Update 文本块（不以 script 标签开头），小于号可以直接写。
 */
public interface EmailUnsubscribeTokenMapper extends BaseMapper<EmailUnsubscribeToken> {

    @Select("""
            SELECT *
            FROM t_email_unsubscribe_token
            WHERE token = #{token}
            """)
    EmailUnsubscribeToken findByToken(@Param("token") String token);

    /** 复用同一用户同一类别的未使用、未过期 token；没有则新建，避免每封邮件都插入一行 */
    @Select("""
            SELECT *
            FROM t_email_unsubscribe_token
            WHERE user_id = #{userId}
              AND category = #{category}
              AND used_at IS NULL
              AND expires_at > #{now}
            ORDER BY id DESC
            LIMIT 1
            """)
    EmailUnsubscribeToken findReusable(@Param("userId") Long userId,
                                       @Param("category") String category,
                                       @Param("now") LocalDateTime now);

    /** 一次性消费：并发双击只有一个能成功（返回 1），其余返回 0 */
    @Update("""
            UPDATE t_email_unsubscribe_token
            SET used_at = #{now}
            WHERE id = #{id}
              AND used_at IS NULL
            """)
    int markUsed(@Param("id") Long id, @Param("now") LocalDateTime now);
}