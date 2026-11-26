package com.stellarloft.identity.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 用户域账号导出只读 Mapper（profile 与 reputation 分区）。
 * 只允许 SELECT，按本人 userId 过滤，不返回 password_hash / totp_secret / token_hash 等凭证字段。
 */
@Mapper
public interface UserExportMapper {

    @Select("""
            SELECT id, username, nickname, avatar_url, bio, role, status,
                   post_count, answer_count, question_count,
                   follower_count, following_count, like_received_count,
                   reputation, created_at
            FROM t_user WHERE id = #{userId} AND deleted = 0
            """)
    List<Map<String, Object>> profile(@Param("userId") Long userId);

    @Select("""
            SELECT id, action, delta, target_type, target_id, created_at
            FROM t_reputation_log WHERE user_id = #{userId} ORDER BY created_at, id
            """)
    List<Map<String, Object>> reputation(@Param("userId") Long userId);
}