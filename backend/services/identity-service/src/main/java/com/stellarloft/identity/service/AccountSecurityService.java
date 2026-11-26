package com.stellarloft.identity.service;

import com.stellarloft.identity.vo.AccountSecurityResponse;
import com.stellarloft.identity.dto.ChangeEmailRequest;
import com.stellarloft.identity.vo.EmailConfirmInfoResponse;
import com.stellarloft.identity.vo.EmailConfirmResponse;
import com.stellarloft.identity.vo.EmailVerificationResponse;

/** 账号安全：邮箱验证 / 换绑（140–144）。 */
public interface AccountSecurityService {

    AccountSecurityResponse getSecurity(Long userId);

    EmailVerificationResponse requestEmailVerification(Long userId);

    EmailVerificationResponse requestEmailChange(Long userId, ChangeEmailRequest request);

    /** GET 只读：不消费令牌、不改库（邮件客户端预取链接不会误验证） */
    EmailConfirmInfoResponse getEmailConfirm(String token);

    EmailConfirmResponse confirmEmail(String token);
}