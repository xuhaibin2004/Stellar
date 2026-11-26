package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.ReputationLog;

/**
 * 声望明细账本 Mapper。仅 user 模块内部使用（跨模块禁止直接注入）。
 */
public interface ReputationLogMapper extends BaseMapper<ReputationLog> {
}