package com.stellarloft.mail.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.mail.entity.EmailSuppression;

/**
 * 邮件投递抑制列表。
 *
 * <p>单表等值查询 / 删除由 service 用 {@code LambdaQueryWrapper}（eq email）完成，
 * uk_email 已索引，不写自定义 SQL。
 */
public interface EmailSuppressionMapper extends BaseMapper<EmailSuppression> {
}