package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.entity.Message;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 消息 Mapper。
 */
@Mapper
public interface MessageMapper extends BaseMapper<Message> {

    /** 先锁会话、再锁消息的固定锁序；用于管理员删除等会话内写路径。 */
    @Select("SELECT * FROM t_message WHERE id = #{messageId} FOR UPDATE")
    Message selectByIdForUpdate(@Param("messageId") Long messageId);

    /**
     * 标记已读：只更新我作为接收者且未读的行，返回实际更新条数（幂等，重复调用为 0）。
     */
    @Update("""
            UPDATE t_message
            SET is_read = 1, read_at = NOW()
            WHERE conversation_id = #{conversationId} AND receiver_id = #{userId} AND is_read = 0
            """)
    int markRead(@Param("conversationId") Long conversationId, @Param("userId") Long userId);

    /**
     * 撤回：status NORMAL → RECALLED 并落撤回时间；原未读则同步置已读——
     * read_at 用 COALESCE 只在原值为空时写撤回时刻，已读消息的 read_at 不被覆盖。
     * WHERE status='NORMAL' 兜底防并发重复撤回（行锁已串行化，双保险）。
     */
    @Update("""
            UPDATE t_message
            SET status = 'RECALLED',
                recalled_at = #{recalledAt},
                is_read = CASE WHEN is_read = 0 THEN 1 ELSE is_read END,
                read_at = COALESCE(read_at, #{recalledAt})
            WHERE id = #{messageId} AND status = 'NORMAL'
            """)
    int markRecalled(@Param("messageId") Long messageId, @Param("recalledAt") LocalDateTime recalledAt);

    /**
     * 单向删除（发送者侧）：只置标记，不改 status/content；
     * {@code AND deleted_by_sender = 0} 幂等守卫，重复删除返回 0。
     */
    @Update("""
            UPDATE t_message
            SET deleted_by_sender = 1
            WHERE id = #{messageId} AND deleted_by_sender = 0
            """)
    int markDeletedBySender(@Param("messageId") Long messageId);

    /**
     * 单向删除（接收者侧）：只置标记，不改 status/content；
     * {@code AND deleted_by_receiver = 0} 幂等守卫，重复删除返回 0。
     */
    @Update("""
            UPDATE t_message
            SET deleted_by_receiver = 1
            WHERE id = #{messageId} AND deleted_by_receiver = 0
            """)
    int markDeletedByReceiver(@Param("messageId") Long messageId);

    /**
     * 单条消息标已读（单向删除本人未读消息时同步执行，维持未读不变量）。
     */
    @Update("""
            UPDATE t_message
            SET is_read = 1, read_at = #{readAt}
            WHERE id = #{messageId} AND is_read = 0
            """)
    int markMessageRead(@Param("messageId") Long messageId, @Param("readAt") LocalDateTime readAt);
}
