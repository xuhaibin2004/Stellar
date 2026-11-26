package com.stellarloft.identity.converter;

import com.stellarloft.identity.vo.RecoveryCodesResponse;

import java.util.List;

/** 恢复码明文列表 → 重生成恢复码响应。 */
public final class UserRecoveryCodeConverter {

    private UserRecoveryCodeConverter() {
    }

    public static RecoveryCodesResponse toResponse(List<String> codes) {
        int count = codes == null ? 0 : codes.size();
        return new RecoveryCodesResponse(codes, count);
    }
}
