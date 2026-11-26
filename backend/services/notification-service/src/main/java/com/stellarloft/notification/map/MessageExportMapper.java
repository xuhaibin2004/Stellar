package com.stellarloft.notification.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 私信域账号导出只读 Mapper（messages 分区，本人参与会话双向过滤）。 */
@Mapper
public interface MessageExportMapper {

    @Select("""
            SELECT c.id AS conversation_id, c.user_a_id, c.user_b_id,
                   c.created_at AS conversation_created_at,
                   m.id AS message_id, m.sender_id, m.receiver_id, m.content,
                   m.is_read, m.status, m.created_at
            FROM t_conversation c
            JOIN t_message m ON m.conversation_id = c.id
            WHERE c.user_a_id = #{userId} OR c.user_b_id = #{userId}
            ORDER BY m.created_at, m.id
            """)
    List<Map<String, Object>> messages(@Param("userId") Long userId);
}