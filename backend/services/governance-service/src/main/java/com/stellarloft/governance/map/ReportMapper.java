package com.stellarloft.governance.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.governance.entity.Report;

/**
 * 举报工单 Mapper。仅 moderation 模块内部使用。
 * 待处理去重靠应用层 selectCount（MySQL 无部分唯一索引，无法只对 PENDING 建唯一键）。
 */
public interface ReportMapper extends BaseMapper<Report> {
}