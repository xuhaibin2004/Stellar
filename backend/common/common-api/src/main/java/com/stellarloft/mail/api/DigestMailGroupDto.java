package com.stellarloft.mail.api;

/**
 * 定时摘要邮件中的单条分组条目。
 *
 * @param linkPath 分组样本的站内相对跳转路径（/ 开头），由通知服务统一生成；可为 null 表示无直达链接
 */
public record DigestMailGroupDto(
        String label,
        int count,
        String sampleContent,
        String linkPath
) {

    /** 兼容旧 3 参签名：无分组直达链接。 */
    public DigestMailGroupDto(String label, int count, String sampleContent) {
        this(label, count, sampleContent, null);
    }
}
