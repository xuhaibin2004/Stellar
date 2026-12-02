package com.stellarloft.mail.dto;

/**
 * 邮件摘要分组条目（中性 DTO，不依赖 notification 模块）。
 *
 * @param linkPath 分组样本的站内相对跳转路径（/ 开头）；可为 null 表示无直达链接
 */
public record DigestMailGroup(String label, int count, String sampleContent, String linkPath) {

    /** 兼容旧 3 参签名：无分组直达链接。 */
    public DigestMailGroup(String label, int count, String sampleContent) {
        this(label, count, sampleContent, null);
    }
}
