package com.stellarloft.identity.service;

import com.stellarloft.identity.dto.ChangePasswordRequest;
import com.stellarloft.identity.vo.ChangePasswordResponse;
import com.stellarloft.identity.dto.ForgotPasswordRequest;
import com.stellarloft.identity.vo.ForgotPasswordResponse;
import com.stellarloft.identity.vo.ResetInfoResponse;
import com.stellarloft.identity.dto.ResetPasswordRequest;
import com.stellarloft.identity.dto.SetPasswordRequest;
import com.stellarloft.identity.vo.ResetPasswordResponse;
import com.stellarloft.identity.vo.SetPasswordResponse;

/** 账号安全：找回 / 修改 / 初始设置密码（145–148 + OAuth 设密）。 */
public interface AccountPasswordService {

    /** 防枚举：邮箱不存在 / 已禁用 / 邮箱频控都返回 accepted=true；仅 IP 超限抛 429 */
    ForgotPasswordResponse forgot(ForgotPasswordRequest request, String ip);

    /** GET 只读：不消费令牌、不改库 */
    ResetInfoResponse getResetInfo(String token);

    ResetPasswordResponse reset(ResetPasswordRequest request, String ip);

    ChangePasswordResponse change(Long userId, ChangePasswordRequest request);

    /** 为无密码用户（如第三方 OAuth 首次自动注册账号）设置初始登录密码 */
    SetPasswordResponse setInitialPassword(Long userId, SetPasswordRequest request);
}