package com.stellarloft.governance.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.governance.entity.Announcement;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 公告 Mapper：基础 CRUD 覆盖后台流转；定时发布扫描与弹窗拉取用条件更新 / 条件查询表达
 * （赢家判定依赖影响行数，不靠先查后写）。
 */
@Mapper
public interface AnnouncementMapper extends BaseMapper<Announcement> {

    /** 到点待发布扫描（游标按 id 升序推进：坏行不阻塞后续，处理失败也会推进游标） */
    @Select("SELECT * FROM t_announcement WHERE status = 'SCHEDULED' AND scheduled_publish_at <= #{now} "
            + "AND deleted = 0 AND id > #{afterId} ORDER BY id ASC LIMIT #{limit}")
    List<Announcement> selectDueScheduled(@Param("now") LocalDateTime now, @Param("afterId") long afterId,
                                          @Param("limit") int limit);

    /**
     * 到点发布的唯一赢家闸门：条件更新只允许一个并发调用者影响 1 行（其余返回 0 行落败）。
     * 不显式更新 updated_at——MySQL 的 ON UPDATE CURRENT_TIMESTAMP 自动维护。
     */
    @Update("UPDATE t_announcement SET status = 'PUBLISHED', published_at = #{now}, scheduled_publish_at = NULL "
            + "WHERE id = #{id} AND status = 'SCHEDULED' AND scheduled_publish_at <= #{now} AND deleted = 0")
    int publishDueById(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 排期：DRAFT / SCHEDULED（调整时间）/ ARCHIVED → SCHEDULED；PUBLISHED 不在条件内（服务层先拦 409） */
    @Update("UPDATE t_announcement SET status = 'SCHEDULED', scheduled_publish_at = #{scheduledPublishAt} "
            + "WHERE id = #{id} AND status IN ('DRAFT', 'SCHEDULED', 'ARCHIVED') AND deleted = 0")
    int scheduleById(@Param("id") Long id, @Param("scheduledPublishAt") LocalDateTime scheduledPublishAt);

    /** 撤销排期：SCHEDULED → DRAFT 并清空定时发布时间；已到点被自动发布则影响 0 行（服务层转 409） */
    @Update("UPDATE t_announcement SET status = 'DRAFT', scheduled_publish_at = NULL "
            + "WHERE id = #{id} AND status = 'SCHEDULED' AND deleted = 0")
    int cancelScheduleById(@Param("id") Long id);

    /**
     * 待确认强制弹窗：PUBLISHED + force_popup + 弹窗窗口内，且该用户未确认过
     * （{@code acknowledged_at IS NOT NULL} 视为已确认，纯已读不算确认）。
     * 排序与公开列表同口径：置顶优先 → 发布时间倒序 → id 倒序。
     */
    @Select("SELECT a.* FROM t_announcement a WHERE a.status = 'PUBLISHED' AND a.deleted = 0 AND a.force_popup = 1 "
            + "AND (a.popup_expires_at IS NULL OR a.popup_expires_at > #{now}) "
            + "AND NOT EXISTS (SELECT 1 FROM t_announcement_read r WHERE r.announcement_id = a.id "
            + "AND r.user_id = #{userId} AND r.acknowledged_at IS NOT NULL) "
            + "ORDER BY a.is_pinned DESC, a.published_at DESC, a.id DESC LIMIT #{limit}")
    List<Announcement> selectPendingPopups(@Param("now") LocalDateTime now, @Param("userId") Long userId,
                                           @Param("limit") int limit);
}
