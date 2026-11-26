package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.entity.NotificationDigestItem;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 摘要分组快照。 */
public interface NotificationDigestItemMapper extends BaseMapper<NotificationDigestItem> {

    /** 注销清理：按摘要主表 ID 删除明细（不是按明细主键 id）。 */
    @Delete("""
            <script>
            DELETE FROM t_notification_digest_item WHERE digest_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteByDigestIds(@Param("ids") List<Long> ids);
}
