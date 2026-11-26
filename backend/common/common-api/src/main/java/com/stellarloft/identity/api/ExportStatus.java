package com.stellarloft.identity.api;

/** 导出状态字面量。SQL 与状态判断必须逐字一致。 */
public final class ExportStatus {

    public static final String PENDING = "PENDING";
    public static final String RUNNING = "RUNNING";
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";

    private ExportStatus() {
    }
}