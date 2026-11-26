package com.stellarloft.mail.dto;

/**
 * 邮件摘要分组条目（中性 DTO，不依赖 notification 模块）。
 */
public record DigestMailGroup(String label, int count, String sampleContent) {
}