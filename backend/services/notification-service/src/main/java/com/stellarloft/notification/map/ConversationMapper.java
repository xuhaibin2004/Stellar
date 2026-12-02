package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.entity.Conversation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会话 Mapper：未读与最后消息的更新全部走原子 SQL，禁止「读-改-写」计数器。
 * 按侧可见性（隐藏/清屏水位/末条覆写）沿用 {@code CASE WHEN user_a_id = #{userId} ...}
 * 的单语句侧别范式：一条 UPDATE 只写操作方一侧的字段，对方列零改动；
 * 统一用 CASE WHEN（而非 MySQL 方言 IF），保证 MySQL 8 与 H2 MODE=MySQL 双兼容。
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
            SET a_unread = a_unread + CASE WHEN user_a_id = #{receiverId} THEN 1 ELSE 0 END,
                b_unread = b_unread + CASE WHEN user_b_id = #{receiverId} THEN 1 ELSE 0 END
            WHERE id = #{conversationId}
            """)
    int incrementUnread(@Param("conversationId") Long conversationId,
                        @Param("receiverId") Long receiverId);

    /**
     * 仅在消息 ID 更新时覆盖末条摘要，并复位双方会话可见状态：
     * hidden 归 0（对方发来新消息或本人再次发送时自动浮出）、按侧末条覆写清空
     * （恢复共享口径，且本侧清屏水位不受影响，老历史不会重新冒出）。
     * 新消息必然持更大 ID，守卫保证「复位」与「新末条落库」原子同拍。
     */
    @Update("""
            UPDATE t_conversation
            SET last_message_id                 = #{messageId},
                last_message_at                 = #{createdAt},
                last_message_preview            = #{preview},
                last_message_sender_id          = #{senderId},
                last_message_status             = #{status},
                a_hidden                        = 0,
                b_hidden                        = 0,
                a_override_last_message_id      = NULL,
                a_override_last_message_at      = NULL,
                a_override_last_message_preview = NULL,
                b_override_last_message_id      = NULL,
                b_override_last_message_at      = NULL,
                b_override_last_message_preview = NULL
            WHERE id = #{conversationId}
              AND (last_message_id IS NULL OR last_message_id < #{messageId})
            """)
    int updateLastMessageIfNewer(@Param("conversationId") Long conversationId,
                                 @Param("messageId") Long messageId,
                                 @Param("createdAt") LocalDateTime createdAt,
                                 @Param("preview") String preview,
                                 @Param("senderId") Long senderId,
                                 @Param("status") String status);

    /**
     * 标记已读：清零我在本会话这一侧的未读计数（幂等）。
     */
    @Update("""
            UPDATE t_conversation
            SET a_unread = CASE WHEN user_a_id = #{userId} THEN 0 ELSE a_unread END,
                b_unread = CASE WHEN user_b_id = #{userId} THEN 0 ELSE b_unread END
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
     * 撤回 / 管理员删除最后一条消息时同步改预览为占位文案并记录状态
     * （条件带 last_message_id 防并发误改；未读数不动，口径按 is_read）。
     */
    @Update("""
            UPDATE t_conversation
            SET last_message_preview = #{preview},
                last_message_status  = #{status}
            WHERE id = #{conversationId} AND last_message_id = #{messageId}
            """)
    int fixPreviewStatusIfLast(@Param("conversationId") Long conversationId,
                               @Param("messageId") Long messageId,
                               @Param("preview") String preview,
                               @Param("status") String status);

    /**
     * 撤回 / 管理员删除的消息若恰是某一侧覆写视图的末条，其覆写预览同样改为占位文案，
     * 防止对方此前单向删了更新一条后、覆写列残留已撤回消息原文。
     */
    @Update("""
            UPDATE t_conversation
            SET a_override_last_message_preview = CASE WHEN a_override_last_message_id = #{messageId} THEN #{preview} ELSE a_override_last_message_preview END,
                b_override_last_message_preview = CASE WHEN b_override_last_message_id = #{messageId} THEN #{preview} ELSE b_override_last_message_preview END
            WHERE id = #{conversationId}
              AND (a_override_last_message_id = #{messageId} OR b_override_last_message_id = #{messageId})
            """)
    int fixOverridePreviewIfLast(@Param("conversationId") Long conversationId,
                                 @Param("messageId") Long messageId,
                                 @Param("preview") String preview);

    /**
     * 接收者未读原子 -1（撤回未读消息 / 单向删除本人未读消息时同步扣减）。
     * GREATEST 下限钳制防负数（与 content-service 计数器同习语）。
     */
    @Update("""
            UPDATE t_conversation
            SET a_unread = CASE WHEN user_a_id = #{userId} THEN GREATEST(a_unread - #{delta}, 0) ELSE a_unread END,
                b_unread = CASE WHEN user_b_id = #{userId} THEN GREATEST(b_unread - #{delta}, 0) ELSE b_unread END
            WHERE id = #{conversationId}
            """)
    int decrementUnread(@Param("conversationId") Long conversationId,
                        @Param("userId") Long userId,
                        @Param("delta") int delta);

    /**
     * 我方隐藏会话（单向）：仅置本侧 hidden=1，对方列表不受影响。
     */
    @Update("""
            UPDATE t_conversation
            SET a_hidden = CASE WHEN user_a_id = #{userId} THEN 1 ELSE a_hidden END,
                b_hidden = CASE WHEN user_b_id = #{userId} THEN 1 ELSE b_hidden END
            WHERE id = #{conversationId}
            """)
    int markHidden(@Param("conversationId") Long conversationId,
                   @Param("userId") Long userId);

    /**
     * 推进我方清屏水位（值由服务在锁行上取 GREATEST 后传入，只进不退）：
     * id <= 水位的老消息对本人永久隐藏，对对方无影响。
     */
    @Update("""
            UPDATE t_conversation
            SET a_cleared_before_id = CASE WHEN user_a_id = #{userId} THEN #{watermark} ELSE a_cleared_before_id END,
                b_cleared_before_id = CASE WHEN user_b_id = #{userId} THEN #{watermark} ELSE b_cleared_before_id END
            WHERE id = #{conversationId}
            """)
    int advanceClearedWatermark(@Param("conversationId") Long conversationId,
                                @Param("userId") Long userId,
                                @Param("watermark") Long watermark);

    /**
     * 写入我方局部覆写末条（单向删除回退 / 清屏复位）：只改我方一侧字段，
     * 对方任何列零改动。messageId=0 + 空串预览表示该侧已无可见消息。
     */
    @Update("""
            UPDATE t_conversation
            SET a_override_last_message_id      = CASE WHEN user_a_id = #{userId} THEN #{messageId} ELSE a_override_last_message_id END,
                a_override_last_message_at      = CASE WHEN user_a_id = #{userId} THEN #{messageAt} ELSE a_override_last_message_at END,
                a_override_last_message_preview = CASE WHEN user_a_id = #{userId} THEN #{preview} ELSE a_override_last_message_preview END,
                b_override_last_message_id      = CASE WHEN user_b_id = #{userId} THEN #{messageId} ELSE b_override_last_message_id END,
                b_override_last_message_at      = CASE WHEN user_b_id = #{userId} THEN #{messageAt} ELSE b_override_last_message_at END,
                b_override_last_message_preview = CASE WHEN user_b_id = #{userId} THEN #{preview} ELSE b_override_last_message_preview END
            WHERE id = #{conversationId}
            """)
    int updateMyOverrideLastMessage(@Param("conversationId") Long conversationId,
                                    @Param("userId") Long userId,
                                    @Param("messageId") Long messageId,
                                    @Param("messageAt") LocalDateTime messageAt,
                                    @Param("preview") String preview);

    /**
     * 我可见（未被本侧隐藏）的会话总数：两分支 COUNT 相加，
     * 配合 {@link #listVisibleConversations} 手工分页（UNION ALL 不走 MyBatis-Plus 分页插件，
     * 避免其对 UNION ALL 的 SQL 解析兼容风险）。
     */
    @Select("""
            SELECT (SELECT COUNT(*) FROM t_conversation WHERE user_a_id = #{userId} AND a_hidden = 0)
                 + (SELECT COUNT(*) FROM t_conversation WHERE user_b_id = #{userId} AND b_hidden = 0)
            """)
    int countVisibleConversations(@Param("userId") Long userId);

    /**
     * 我可见的会话列表（显式 UNION ALL 双路，分别命中 idx_a_visible_time / idx_b_visible_time）：
     * 排序时间取本侧有效末条时间（覆写优先，回退共享列），同刻按 id 倒序稳定分页。
     * 派生表多出的 my_visible_at 列不映射实体，由 MyBatis 自动映射忽略。
     */
    @Select("""
            SELECT * FROM (
                SELECT c.*, COALESCE(c.a_override_last_message_at, c.last_message_at) AS my_visible_at
                FROM t_conversation c
                WHERE c.user_a_id = #{userId} AND c.a_hidden = 0
                UNION ALL
                SELECT c.*, COALESCE(c.b_override_last_message_at, c.last_message_at) AS my_visible_at
                FROM t_conversation c
                WHERE c.user_b_id = #{userId} AND c.b_hidden = 0
            ) v
            ORDER BY v.my_visible_at DESC, v.id DESC
            LIMIT #{offset}, #{pageSize}
            """)
    List<Conversation> listVisibleConversations(@Param("userId") Long userId,
                                                @Param("offset") int offset,
                                                @Param("pageSize") int pageSize);
}
