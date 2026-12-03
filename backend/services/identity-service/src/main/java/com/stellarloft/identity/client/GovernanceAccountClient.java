package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** governance-service 内部调用门面。远端幂等，注销失败可用同一 token 重试。 */
@Component
@RequiredArgsConstructor
public class GovernanceAccountClient {

    private final GovernanceAccountFeignApi api;

    public void purgeAnnouncementData(Long userId) {
        ApiResponse<Void> response = api.purgeAnnouncementData(userId);
        if (response == null || response.code() != 0) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "公告数据清理失败");
        }
    }

    /**
     * 收敛该用户全部在途申诉（PENDING / PROCESSING → WITHDRAWN），历史终态行保留。
     *
     * <p>幂等：重复调用返回 0。返回条数仅用于日志，不参与业务判断。
     */
    public void purgeAppealData(Long userId) {
        ApiResponse<Integer> response = api.purgeAppealData(userId);
        if (response == null || response.code() != 0) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "申诉数据清理失败");
        }
    }
}
