package com.stellarloft.governance.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.remote.RemoteErrors;
import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.UserBrief;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Map;

/**
 * {@link UserFacade} 的 Feign 实现（governance 侧）。
 *
 * <p>策略与 content 侧一致，但更保守：治理域的封禁 / 禁言是命令，
 * 远端失败一律上抛，绝不返回「看起来成功了」的结果——管理员需要知道处置没生效。
 */
public class UserFeignFacade implements UserFacade {

    private static final Logger log = LoggerFactory.getLogger(UserFeignFacade.class);

    private final UserFeignApi api;
    private final ObjectMapper objectMapper;

    public UserFeignFacade(UserFeignApi api, ObjectMapper objectMapper) {
        this.api = api;
        this.objectMapper = objectMapper;
    }

    /**
     * 展示用途的批量摘要：远端失败降级为空 Map，调用方需自行容忍字段缺失。
     *
     * <p>该方法会吞掉 identity 的瞬断 / 超时，绝不能用于权限判断；授权请使用
     * {@link #requireActiveUser(Long)} 或 {@link #roleOf(Long)}。
     */
    @Override
    public Map<Long, UserBrief> findBriefs(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        try {
            return unwrap(api.findBriefs(ids));
        } catch (RuntimeException e) {
            log.warn("身份服务调用降级: op=findBriefs, err={}", e.toString());
            return Map.of();
        }
    }

    /** 授权用：实时校验 ACTIVE 状态，远端失败上抛（fail-closed） */
    @Override
    public UserBrief requireActiveUser(Long userId) {
        return unwrap(call(() -> api.requireActiveUser(userId)));
    }

    @Override
    public PageResult<AdminUserItem> adminPage(String keyword, String status, int page, int pageSize) {
        return unwrap(call(() -> api.adminPage(keyword, status, page, pageSize)));
    }

    @Override
    public AdminUserItem ban(Long operatorId, Long targetId, Integer days, String reason) {
        return unwrap(call(() -> api.ban(targetId, operatorId, days, reason)));
    }

    @Override
    public AdminUserItem unban(Long operatorId, Long targetId) {
        return unwrap(call(() -> api.unban(targetId, operatorId)));
    }

    @Override
    public AdminUserItem mute(Long operatorId, Long targetId, int days, String reason) {
        return unwrap(call(() -> api.mute(targetId, operatorId, days, reason)));
    }

    @Override
    public AdminUserItem unmute(Long operatorId, Long targetId) {
        return unwrap(call(() -> api.unmute(targetId, operatorId)));
    }

    /** 授权用：实时查询角色，用户不存在返回 20004，远端失败上抛（fail-closed） */
    @Override
    public String roleOf(Long userId) {
        return unwrap(call(() -> api.roleOf(userId)));
    }

    /**
     * 授权用：批量查角色（批量审核 / 批量处置预检专用），远端失败上抛，绝不降级空 Map（fail-closed）。
     * 用户不存在 / 已注销的 id 不在结果 Map 中，调用方按「缺失 = 作者已注销」处理。
     */
    @Override
    public Map<Long, String> rolesOf(Collection<Long> userIds) {
        return unwrap(call(() -> api.rolesOf(userIds)));
    }

    @Override
    public AdminUserItem updateRole(Long operatorId, Long targetId, String role) {
        return unwrap(call(() -> api.updateRole(targetId, operatorId, role)));
    }

    @Override
    public AdminUserItem disableUser(Long operatorId, Long targetId, String reason) {
        return unwrap(call(() -> api.disableUser(targetId, operatorId, reason)));
    }

    @Override
    public AdminUserItem enableUser(Long operatorId, Long targetId) {
        return unwrap(call(() -> api.enableUser(targetId, operatorId)));
    }

    @Override
    public AdminReputationAdjustResponse adjustReputationByAdmin(Long operatorId, Long targetId, int delta, String reason) {
        return unwrap(call(() -> api.adjustReputationByAdmin(targetId, operatorId, delta, reason)));
    }

    /**
     * 申诉系统：无登录态封禁凭证核验（{@code POST /api/appeals/ban} 入口）。
     *
     * <p>安全语义全部在 identity 侧（三维度限流 + 哑哈希 + 统一 BAD_CREDENTIALS），本方法只做
     * 透传：<b>不降级、不缓存</b>——账号密码错误必须让申诉人知道，否则无法填写正确凭证。
     */
    @Override
    public BannedAccountSnapshot verifyBannedCredentials(BannedAccountVerifyRequest request) {
        return unwrap(call(() -> api.verifyBannedCredentials(request)));
    }

    /** 申诉系统：实时处罚态快照。不降级、不缓存（处罚状态必须实时）。 */
    @Override
    public UserPunishmentSnapshot punishmentStatus(Long userId) {
        return unwrap(call(() -> api.punishmentStatus(userId)));
    }

    private <T> ApiResponse<T> call(RemoteCall<ApiResponse<T>> call) {
        try {
            return call.execute();
        } catch (FeignException e) {
            throw translate(e);
        }
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务返回空响应");
        }
        if (response.code() != ErrorCode.SUCCESS.getCode()) {
            throw new BizException(ErrorCode.of(response.code()), response.message());
        }
        return response.data();
    }

    private BizException translate(FeignException e) {
        if (e.status() > 0) {
            return RemoteErrors.toBizException(e.status(), e.contentUTF8(), objectMapper);
        }
        log.warn("身份服务不可用: err={}", e.getMessage());
        return new BizException(ErrorCode.INTERNAL_ERROR, "身份服务不可用，请稍后重试");
    }

    @FunctionalInterface
    private interface RemoteCall<T> {
        T execute();
    }
}
