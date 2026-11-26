package com.stellarloft.mail.api;

/**
 * 定时摘要邮件中的单条分组条目。
 */
public record DigestMailGroupDto(
        String label,
        int count,
        String sampleContent
) {
}