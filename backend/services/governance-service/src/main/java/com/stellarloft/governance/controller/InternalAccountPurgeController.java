package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.governance.service.AnnouncementService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 治理域账号注销清理内部 RPC：物理删除 t_announcement_read 中该用户的
 * 已读 / 弹窗确认记录（公告本体是运营内容不随用户注销删除）。
 *
 * <p>经 {@code X-Internal-Token} 鉴权（{@code /internal/**} permitAll +
 * InternalTokenFilter 独立校验，网关不向外暴露），由 identity 的注销编排调用；
 * 按用户删除天然幂等，可安全重试。
 */
@Hidden
@RestController
@RequestMapping("/internal/users")
@RequiredArgsConstructor
public class InternalAccountPurgeController {

    private final AnnouncementService announcementService;

    @DeleteMapping("/{userId}/announcement-data")
    public ApiResponse<Void> purge(@PathVariable("userId") Long userId) {
        announcementService.purgeUserData(userId);
        return ApiResponse.ok();
    }
}
