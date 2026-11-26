package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.config.IdentityMailFeignSupportConfig;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.AccountTokenMailRequest;
import com.stellarloft.mail.api.ClearSuppressionByEmailRequest;
import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.mail.api.RegistrationCodeMailRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 账号域邮件内部 RPC Feign 客户端（I1 / I2 / I5 / I6）。
 */
@FeignClient(
        name = "stellar-mail",
        contextId = "identityAccountMailFeignApi",
        path = "/internal/mails",
        configuration = IdentityMailFeignSupportConfig.class)
public interface AccountMailFeignApi {

    @PostMapping("/account-token")
    ApiResponse<MailEnqueueResult> sendAccountToken(@RequestBody AccountTokenMailRequest request);

    /** I7：注册邮箱验证码（账号尚未创建，无 userId / tokenId） */
    @PostMapping("/registration-code")
    ApiResponse<MailEnqueueResult> sendRegistrationCode(@RequestBody RegistrationCodeMailRequest request);

    @PostMapping("/account-notice")
    ApiResponse<MailEnqueueResult> sendAccountNotice(@RequestBody AccountNoticeMailRequest request);

    @DeleteMapping("/users/{userId}")
    ApiResponse<Void> deleteUserMailData(@PathVariable("userId") Long userId);

    @PostMapping("/suppressions/clear-by-email")
    ApiResponse<Void> clearSuppressionByEmail(@RequestBody ClearSuppressionByEmailRequest request);
}
