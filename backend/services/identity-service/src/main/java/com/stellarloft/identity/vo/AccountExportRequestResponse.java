package com.stellarloft.identity.vo;

/** 接口 190：发起导出。不返回文件路径。 */
public record AccountExportRequestResponse(Long exportId, String status) {
}