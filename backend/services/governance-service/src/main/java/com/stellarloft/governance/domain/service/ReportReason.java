package com.stellarloft.governance.domain.service;

import java.util.List;

/**
 * 举报原因（与前端单选项一一对应）。
 * SPAM 垃圾广告 / ADVERTISEMENT 广告推广 / ABUSE 辱骂攻击 /
 * PORNOGRAPHY 色情低俗 / ILLEGAL 违法违规 / OTHER 其他。
 */
public final class ReportReason {

    public static final String SPAM = "SPAM";
    public static final String ADVERTISEMENT = "ADVERTISEMENT";
    public static final String ABUSE = "ABUSE";
    public static final String PORNOGRAPHY = "PORNOGRAPHY";
    public static final String ILLEGAL = "ILLEGAL";
    public static final String OTHER = "OTHER";

    public static final List<String> ALL = List.of(SPAM, ADVERTISEMENT, ABUSE, PORNOGRAPHY, ILLEGAL, OTHER);

    private ReportReason() {
    }

    public static boolean isValid(String value) {
        return ALL.contains(value);
    }
}