package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.api.AccountExportBundle;
import com.stellarloft.identity.config.NotificationFeignSupportConfig;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** notification-service 账号数据内部 RPC。 */
@FeignClient(
        name = "stellar-notification",
        contextId = "identityNotificationAccountFeignApi",
        path = "/internal",
        configuration = NotificationFeignSupportConfig.class)
public interface NotificationAccountFeignApi {

    @GetMapping("/account-export/{userId}")
    ApiResponse<AccountExportBundle> export(@PathVariable("userId") Long userId);

    @DeleteMapping("/users/{userId}/notification-data")
    ApiResponse<Void> purge(@PathVariable("userId") Long userId);
}
