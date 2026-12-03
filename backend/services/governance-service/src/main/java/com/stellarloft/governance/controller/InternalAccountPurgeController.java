package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.governance.service.AppealService;
import com.stellarloft.governance.service.AnnouncementService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 治理域账号注销清理内部 RPC。
 *
 * <p>两个清理步骤互相独立、均幂等：
 * <ul>
 *   <li>{@code announcement-data}：物理删除 t_announcement_read 中该用户的已读 / 弹窗确认记录
 *       （公告本体是运营内容，不随用户注销删除）；</li>
 *   <li>{@code appeal-data}：本人全部在途申诉（PENDING / PROCESSING）收敛为 WITHDRAWN，
 *       <b>保留历史终态行</b>——申诉是治理凭证，注销不能抹掉「谁因什么被处置过」。</li>
 * </ul>
 *
 * <p>经 {@code X-Internal-Token} 鉴权（{@code /internal/**} permitAll +
 * InternalTokenFilter 独立校验，网关不向外暴露），由 identity 的注销编排调用；
 * 两者都按用户操作，天然幂等，可安全重试。
 */
@Hidden
@RestController
@RequestMapping("/internal/users")
@RequiredArgsConstructor
public class InternalAccountPurgeController {

    private final AnnouncementService announcementService;
    private final AppealService appealService;

    @DeleteMapping("/{userId}/announcement-data")
    public ApiResponse<Void> purge(@PathVariable("userId") Long userId) {
        announcementService.purgeUserData(userId);
        return ApiResponse.ok();
    }

    /** @return 本次收敛的在途申诉条数（幂等：重复调用返回 0） */
    @DeleteMapping("/{userId}/appeal-data")
    public ApiResponse<Integer> purgeAppealData(@PathVariable("userId") Long userId) {
        return ApiResponse.ok(appealService.purgeUserPendingAppeals(userId));
    }
}
