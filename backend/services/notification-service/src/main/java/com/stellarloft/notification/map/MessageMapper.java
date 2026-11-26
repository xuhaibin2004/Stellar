package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.entity.Message;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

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
}
