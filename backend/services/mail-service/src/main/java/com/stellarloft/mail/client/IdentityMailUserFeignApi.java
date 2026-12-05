package com.stellarloft.mail.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.api.MailUserProfile;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * mail → identity 的用户目录内部接口。
 *
 * <p>物理拆库后 mail 库没有 {@code t_user}，发信所需的 username / email / nickname
 * 只能由数据所有者返回。路径受 {@code X-Internal-Token} 保护，网关不暴露。
 */
@FeignClient(
        name = "stellar-identity",
        contextId = "mailIdentityUserFeignApi",
        path = "/internal/users",
        configuration = IdentityFeignSupportConfig.class)
public interface IdentityMailUserFeignApi {

    @GetMapping("/{userId}/mail-profile")
    ApiResponse<MailUserProfile> mailProfile(@PathVariable("userId") Long userId);
}
