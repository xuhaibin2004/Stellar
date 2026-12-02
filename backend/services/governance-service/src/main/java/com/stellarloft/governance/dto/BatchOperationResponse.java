package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 批量操作汇总结果：逐项独立执行，失败项不影响同批其它项。
 */
@Schema(description = "批量操作汇总结果")
public record BatchOperationResponse(int total, int succeeded, int converged, int failed,
                                     List<BatchItemOutcome> items) {
}
