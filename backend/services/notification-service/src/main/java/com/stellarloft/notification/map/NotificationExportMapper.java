package com.stellarloft.notification.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 通知域账号导出只读 Mapper（notifications 分区）。 */
@Mapper
public interface NotificationExportMapper {

    @Select("""
            SELECT id, actor_id, type, post_id, comment_id, question_id, answer_id,
                   answer_comment_id, question_comment_id, digest_id, content,
                   is_read, read_at, created_at
            FROM t_notification WHERE recipient_id = #{userId} ORDER BY created_at, id
            """)
    List<Map<String, Object>> notifications(@Param("userId") Long userId);
}