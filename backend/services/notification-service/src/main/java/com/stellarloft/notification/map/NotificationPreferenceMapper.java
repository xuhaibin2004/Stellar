package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.entity.NotificationPreference;

/**
 * 通知偏好 Mapper：只用 MyBatis-Plus 通用方法，无手写 SQL、无联表。
 * 本表没有 deleted 列，也不需要 deleted 条件。
 */
public interface NotificationPreferenceMapper extends BaseMapper<NotificationPreference> {
}