package com.stellarloft.notification.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.api.BlockPair;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Collection;
import java.util.Set;

/**
 * identity 内部拉黑检查 Feign 客户端。
 */
@FeignClient(
        name = "stellar-identity",
        contextId = "notificationBlockFeignApi",
        path = "/internal/users",
        configuration = UserFeignSupportConfig.class)
public interface BlockFeignApi {

    @GetMapping("/blocks/check")
    ApiResponse<Boolean> isBlocked(@RequestParam(value = "blockerId", required = false) Long blockerId,
                                   @RequestParam(value = "blockedId", required = false) Long blockedId);

    @PostMapping("/blocks/batch")
    ApiResponse<Set<BlockPair>> findBlockedPairs(@RequestBody Collection<BlockPair> pairs);
}
