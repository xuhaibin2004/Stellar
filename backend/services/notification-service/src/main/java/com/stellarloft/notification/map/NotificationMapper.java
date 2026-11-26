package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.entity.Notification;

/**
 * 通知表 Mapper。仅 notification 模块内部使用。
 *
 * <p>所有查询都必须带 recipient_id = 当前用户（越权防护），
 * 因此不提供任何「按 id 直接查」的便捷方法给上层。
 */
public interface NotificationMapper extends BaseMapper<Notification> {
}