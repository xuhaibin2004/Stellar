package com.stellarloft.governance.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.governance.entity.AnnouncementRead;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 公告已读记录 Mapper：批量拼装用户已读 / 确认态与幂等写（唯一键冲突即幂等命中）。
 */
@Mapper
public interface AnnouncementReadMapper extends BaseMapper<AnnouncementRead> {

    /** 批量取某用户对一组公告的已读记录（公开列表 / 横幅 / 详情拼装用户态用，一次查询禁止 N+1） */
    @Select("<script>SELECT * FROM t_announcement_read WHERE user_id = #{userId} "
            + "AND announcement_id IN "
            + "<foreach collection='announcementIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
            + "</script>")
    List<AnnouncementRead> findByUserAndAnnouncementIds(@Param("userId") Long userId,
                                                        @Param("announcementIds") Collection<Long> announcementIds);

    /** 确认强制弹窗：COALESCE 保留最早确认时间，重复确认不覆盖 */
    @Update("UPDATE t_announcement_read SET acknowledged_at = COALESCE(acknowledged_at, #{now}) "
            + "WHERE announcement_id = #{announcementId} AND user_id = #{userId}")
    int acknowledge(@Param("announcementId") Long announcementId, @Param("userId") Long userId,
                    @Param("now") LocalDateTime now);

    @Select("SELECT COUNT(*) FROM t_announcement_read WHERE announcement_id = #{announcementId}")
    long countReadsByAnnouncement(@Param("announcementId") Long announcementId);

    @Select("SELECT COUNT(acknowledged_at) FROM t_announcement_read WHERE announcement_id = #{announcementId}")
    long countAcknowledgedByAnnouncement(@Param("announcementId") Long announcementId);

    /** 账号注销清理：物理删除该用户全部已读 / 确认记录（按用户删除天然幂等） */
    @Delete("DELETE FROM t_announcement_read WHERE user_id = #{userId}")
    int deleteByUserId(@Param("userId") Long userId);
}
