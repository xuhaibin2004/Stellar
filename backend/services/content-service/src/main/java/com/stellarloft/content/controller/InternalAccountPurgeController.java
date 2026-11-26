package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.content.service.ContentAccountPurgeService;
import com.stellarloft.identity.api.ContentPurgeResult;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 内容域账号注销清理内部 RPC。 */
@Hidden
@RestController
@RequestMapping("/internal/users")
public class InternalAccountPurgeController {

    private final ContentAccountPurgeService purgeService;

    public InternalAccountPurgeController(ContentAccountPurgeService purgeService) {
        this.purgeService = purgeService;
    }

    @DeleteMapping("/{userId}/content-data")
    public ApiResponse<ContentPurgeResult> purge(@PathVariable Long userId) {
        ContentPurgeResult result = purgeService.purge(userId);
        purgeService.deleteUploadFiles(result.uploadPaths());
        return ApiResponse.ok(result);
    }
}
