package com.stellarloft.notification.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.api.UserBrief;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Collection;
import java.util.Map;

/** identity 内部用户接口的 Feign 声明（notification 侧，只要作者摘要与两个守卫）。 */
@FeignClient(
        name = "stellar-identity",
        contextId = "notificationUserFeignApi",
        path = "/internal/users",
        configuration = UserFeignSupportConfig.class)
public interface UserFeignApi {

    @PostMapping("/briefs")
    ApiResponse<Map<Long, UserBrief>> findBriefs(@RequestBody Collection<Long> ids);

    @GetMapping("/{userId}")
    ApiResponse<UserBrief> requireActiveUser(@PathVariable("userId") Long userId);

    @PostMapping("/{userId}/create-check")
    ApiResponse<Void> assertCanCreateContent(@PathVariable("userId") Long userId);
}
