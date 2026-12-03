package com.stellarloft.governance.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.UserBrief;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Collection;
import java.util.Map;

/**
 * identity 内部用户接口的 Feign 声明（governance 侧）。
 *
 * <p>治理域的封禁 / 禁言是「命令」，失败必须让操作者知道，所以这些方法不做降级。
 */
@FeignClient(
        name = "stellar-identity",
        contextId = "governanceUserFeignApi",
        path = "/internal/users",
        configuration = UserFeignSupportConfig.class)
public interface UserFeignApi {

    @PostMapping("/briefs")
    ApiResponse<Map<Long, UserBrief>> findBriefs(@RequestBody Collection<Long> ids);

    @GetMapping("/{userId}")
    ApiResponse<UserBrief> requireActiveUser(@PathVariable("userId") Long userId);

    @GetMapping("/{userId}/role")
    ApiResponse<String> roleOf(@PathVariable("userId") Long userId);

    /** 批量查角色（治理批量审核 / 批量处置预检专用，fail-closed） */
    @PostMapping("/roles")
    ApiResponse<Map<Long, String>> rolesOf(@RequestBody Collection<Long> userIds);

    @GetMapping("/admin")
    ApiResponse<PageResult<AdminUserItem>> adminPage(@RequestParam(value = "keyword", required = false) String keyword,
                                                     @RequestParam(value = "status", required = false) String status,
                                                     @RequestParam("page") int page,
                                                     @RequestParam("pageSize") int pageSize);

    @PostMapping("/{userId}/ban")
    ApiResponse<AdminUserItem> ban(@PathVariable("userId") Long userId,
                                   @RequestParam("operatorId") Long operatorId,
                                   @RequestParam(value = "days", required = false) Integer days,
                                   @RequestParam(value = "reason", required = false) String reason);

    @PostMapping("/{userId}/unban")
    ApiResponse<AdminUserItem> unban(@PathVariable("userId") Long userId,
                                     @RequestParam("operatorId") Long operatorId);

    @PostMapping("/{userId}/mute")
    ApiResponse<AdminUserItem> mute(@PathVariable("userId") Long userId,
                                    @RequestParam("operatorId") Long operatorId,
                                    @RequestParam("days") int days,
                                    @RequestParam(value = "reason", required = false) String reason);

    @PostMapping("/{userId}/unmute")
    ApiResponse<AdminUserItem> unmute(@PathVariable("userId") Long userId,
                                      @RequestParam("operatorId") Long operatorId);

    @PutMapping("/{userId}/role")
    ApiResponse<AdminUserItem> updateRole(@PathVariable("userId") Long userId,
                                          @RequestParam("operatorId") Long operatorId,
                                          @RequestParam("role") String role);

    @PostMapping("/{userId}/disable")
    ApiResponse<AdminUserItem> disableUser(@PathVariable("userId") Long userId,
                                           @RequestParam("operatorId") Long operatorId,
                                           @RequestParam("reason") String reason);

    @PostMapping("/{userId}/enable")
    ApiResponse<AdminUserItem> enableUser(@PathVariable("userId") Long userId,
                                          @RequestParam("operatorId") Long operatorId);

    /** 管理员人工调分：与系统自动调分（POST /{userId}/reputation 按 action）分路径，显式 delta + 原因 */
    @PostMapping("/{userId}/reputation/admin")
    ApiResponse<AdminReputationAdjustResponse> adjustReputationByAdmin(@PathVariable("userId") Long userId,
                                                                       @RequestParam("operatorId") Long operatorId,
                                                                       @RequestParam("delta") Integer delta,
                                                                       @RequestParam("reason") String reason);

    // ===== 申诉系统（Phase 2）=====

    /**
     * 无登录态封禁凭证核验：{@code @FeignClient.path} 已是 {@code /internal/users}，
     * 方法路径不得重复写 {@code /internal}。
     */
    @PostMapping("/verify-banned-credentials")
    ApiResponse<BannedAccountSnapshot> verifyBannedCredentials(@RequestBody BannedAccountVerifyRequest request);

    /** 实时处罚态快照（不走缓存 + 惰性到期） */
    @GetMapping("/{userId}/punishment-status")
    ApiResponse<UserPunishmentSnapshot> punishmentStatus(@PathVariable("userId") Long userId);
}
