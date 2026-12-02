package com.stellarloft.notification.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 私信域账号导出只读 Mapper（messages 分区）。
 *
 * <p>隐私口径（防「借数据导出读回已删/已撤回内容」）：
 * <ul>
 *   <li>content 只导出 NORMAL 状态原文；RECALLED（发送者撤回）与 DELETED（管理员删除）
 *       一律投影空串——原文仅保留在库内供治理取证；</li>
 *   <li>本人已单向删除的消息不导出（按操作方侧别过滤 deleted_by_*）；</li>
 *   <li>清屏水位（cleared_before_id）以下的老历史不导出（隐藏/清屏对本人即「已不存在」）。</li>
 * </ul>
 */
@Mapper
public interface MessageExportMapper {

    @Select("""
            SELECT c.id AS conversation_id, c.user_a_id, c.user_b_id,
                   c.created_at AS conversation_created_at,
                   m.id AS message_id, m.sender_id, m.receiver_id,
                   CASE WHEN m.status = 'NORMAL' THEN m.content ELSE '' END AS content,
                   m.is_read, m.status, m.recalled_at, m.created_at
            FROM t_conversation c
            JOIN t_message m ON m.conversation_id = c.id
            WHERE (c.user_a_id = #{userId}
                       AND ((m.sender_id = #{userId} AND m.deleted_by_sender = 0)
                            OR (m.receiver_id = #{userId} AND m.deleted_by_receiver = 0))
                       AND (c.a_cleared_before_id IS NULL OR m.id > c.a_cleared_before_id))
               OR (c.user_b_id = #{userId}
                       AND ((m.sender_id = #{userId} AND m.deleted_by_sender = 0)
                            OR (m.receiver_id = #{userId} AND m.deleted_by_receiver = 0))
                       AND (c.b_cleared_before_id IS NULL OR m.id > c.b_cleared_before_id))
            ORDER BY m.created_at, m.id
            """)
    List<Map<String, Object>> messages(@Param("userId") Long userId);
}