package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.entity.Conversation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 会话 Mapper：未读与最后消息的更新全部走原子 SQL，禁止「读-改-写」计数器。
 */
@Mapper
public interface ConversationMapper extends BaseMapper<Conversation> {

    /** 以悲观排他锁读取会话行，串行化「标记已读」与并发发送的未读计数。 */
    @Select("SELECT * FROM t_conversation WHERE id = #{conversationId} FOR UPDATE")
    Conversation selectByIdForUpdate(@Param("conversationId") Long conversationId);

    /**
     * 并发首条消息撞 {@code uk_pair} 后，用锁定读拿到赢家已提交的会话。
     * REPEATABLE READ 下普通 SELECT 仍读事务起始快照，不能用于冲突恢复。
     */
    @Select("""
            SELECT * FROM t_conversation
            WHERE user_a_id = #{userAId} AND user_b_id = #{userBId}
            FOR UPDATE
            """)
    Conversation selectPairForUpdate(@Param("userAId") Long userAId,
                                     @Param("userBId") Long userBId);

    /**
     * 接收者未读 +1。与预览更新分开，保证乱序消息仍正确累计未读。
     */
    @Update("""
            UPDATE t_conversation
            SET a_unread = a_unread + IF(user_a_id = #{receiverId}, 1, 0),
                b_unread = b_unread + IF(user_b_id = #{receiverId}, 1, 0)
            WHERE id = #{conversationId}
            """)
    int incrementUnread(@Param("conversationId") Long conversationId,
                        @Param("receiverId") Long receiverId);

    /**
     * 仅在消息 ID 更新时覆盖末条预览，防止并发发送乱序回退列表摘要。
     */
    @Update("""
            UPDATE t_conversation
            SET last_message_id      = #{messageId},
                last_message_at      = #{createdAt},
                last_message_preview = #{preview}
            WHERE id = #{conversationId}
              AND (last_message_id IS NULL OR last_message_id < #{messageId})
            """)
    int updateLastMessageIfNewer(@Param("conversationId") Long conversationId,
                                 @Param("messageId") Long messageId,
                                 @Param("createdAt") LocalDateTime createdAt,
                                 @Param("preview") String preview);

    /**
     * 标记已读：清零我在本会话这一侧的未读计数（幂等）。
     */
    @Update("""
            UPDATE t_conversation
            SET a_unread = IF(user_a_id = #{userId}, 0, a_unread),
                b_unread = IF(user_b_id = #{userId}, 0, b_unread)
            WHERE id = #{conversationId}
            """)
    int clearUnread(@Param("conversationId") Long conversationId, @Param("userId") Long userId);

    /**
     * 我的全站私信未读总数 = 各会话我这一侧计数之和。
     */
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN user_a_id = #{userId} THEN a_unread ELSE b_unread END), 0)
            FROM t_conversation
            WHERE user_a_id = #{userId} OR user_b_id = #{userId}
            """)
    int sumUnread(@Param("userId") Long userId);

    /**
     * 管理员删除最后一条消息时同步改预览为占位文案（条件带 last_message_id 防并发误改）。
     */
    @Update("""
            UPDATE t_conversation
            SET last_message_preview = #{preview}
            WHERE id = #{conversationId} AND last_message_id = #{messageId}
            """)
    int fixPreviewIfLast(@Param("conversationId") Long conversationId,
                         @Param("messageId") Long messageId,
                         @Param("preview") String preview);
}
