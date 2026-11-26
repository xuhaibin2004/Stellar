package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.UserBlock;
import org.apache.ibatis.annotations.Mapper;

/** 屏蔽关系 Mapper（自定义查询用 LambdaQueryWrapper 即可覆盖）。 */
@Mapper
public interface UserBlockMapper extends BaseMapper<UserBlock> {
}