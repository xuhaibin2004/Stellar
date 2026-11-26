package com.stellarloft.governance.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.governance.entity.Announcement;
import org.apache.ibatis.annotations.Mapper;

/**
 * 公告 Mapper：基础 CRUD 即可覆盖（列表排序用 LambdaQueryWrapper 表达）。
 */
@Mapper
public interface AnnouncementMapper extends BaseMapper<Announcement> {
}