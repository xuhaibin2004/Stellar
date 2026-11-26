package com.stellarloft.mail.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.mail.entity.EmailPreference;

/**
 * 邮件偏好：只按 user_id 读写，无自定义 SQL。
 *
 * <p>唯一键 uk_user 是并发首次写入的最后一道防线；
 * 撞键由 Service 捕获 {@code DuplicateKeyException} 后转条件 UPDATE。
 */
public interface EmailPreferenceMapper extends BaseMapper<EmailPreference> {
}