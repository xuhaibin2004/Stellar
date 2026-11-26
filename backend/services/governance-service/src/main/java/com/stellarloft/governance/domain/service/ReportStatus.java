package com.stellarloft.governance.domain.service;

/**
 * 举报工单状态。队列查询额外接受 ALL（不过滤），但 ALL 不会落库。
 */
public final class ReportStatus {

    public static final String PENDING = "PENDING";
    public static final String ACCEPTED = "ACCEPTED";
    public static final String REJECTED = "REJECTED";

    /** 仅用于查询参数 */
    public static final String ALL = "ALL";

    private ReportStatus() {
    }

    public static boolean isQueryValue(String value) {
        return PENDING.equals(value) || ACCEPTED.equals(value) || REJECTED.equals(value) || ALL.equals(value);
    }

    /** 处理结果只允许 ACCEPTED / REJECTED */
    public static boolean isResolveResult(String value) {
        return ACCEPTED.equals(value) || REJECTED.equals(value);
    }
}