package com.stellarloft.governance.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.governance.entity.Report;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 举报工单 Mapper。仅 moderation 模块内部使用。
 * 待处理去重靠应用层 selectCount（MySQL 无部分唯一索引，无法只对 PENDING 建唯一键）。
 */
public interface ReportMapper extends BaseMapper<Report> {

    /**
     * 锁定同目标其余 PENDING 工单（治理运营轮次新增）：收敛扫表专用。
     * ORDER BY id ASC 保证加锁顺序确定（防并发批与单条交叉死锁）；
     * LIMIT 分批（安全上限，调用方循环批次）；excludeId 传 0 表示不排除任何行。
     */
    @Select("SELECT * FROM t_report WHERE target_type = #{targetType} AND target_id = #{targetId} "
            + "AND status = 'PENDING' AND id <> #{excludeId} ORDER BY id ASC LIMIT #{limit} FOR UPDATE")
    List<Report> lockPendingByTarget(@Param("targetType") String targetType,
                                     @Param("targetId") Long targetId,
                                     @Param("excludeId") Long excludeId,
                                     @Param("limit") int limit);
}
