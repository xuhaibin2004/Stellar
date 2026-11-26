package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.vo.QuestionListItemResponse;
import com.stellarloft.content.service.QuestionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台内容只读列表（从治理控制器迁入 content.admin，保持路径 / DTO / Swagger Tag 不变）。
 */
@Tag(name = "治理-后台内容", description = "内容列表 / 置顶 / 加精 / 隐藏 / 锁定 / 删除")
@Validated
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasAnyRole('MODERATOR','ADMIN')")
@RequiredArgsConstructor
public class AdminContentListController {

    private final PostService postService;
    private final QuestionService questionService;

    @Operation(summary = "后台帖子列表", description = "status=ALL|PUBLISHED|DRAFT|HIDDEN，keyword 匹配标题与正文")
    @GetMapping("/content/posts")
    public ApiResponse<PageResult<PostListItemResponse>> posts(
            @RequestParam(name = "status", defaultValue = "ALL") String status,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        requirePostStatus(status);
        return ApiResponse.ok(postService.adminPage(status, keyword, page, pageSize));
    }

    @Operation(summary = "后台问题列表", description = "status=ALL|PUBLISHED|PENDING|REJECTED|HIDDEN，keyword 匹配标题与正文")
    @GetMapping("/content/questions")
    public ApiResponse<PageResult<QuestionListItemResponse>> questions(
            @RequestParam(name = "status", defaultValue = "ALL") String status,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        if (!"ALL".equals(status) && !"PUBLISHED".equals(status) && !"PENDING".equals(status)
                && !"REJECTED".equals(status) && !"HIDDEN".equals(status)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "status 仅支持 ALL / PUBLISHED / PENDING / REJECTED / HIDDEN");
        }
        return ApiResponse.ok(questionService.adminPage(status, keyword, page, pageSize));
    }

    private static void requirePostStatus(String status) {
        if (!"ALL".equals(status) && !"PUBLISHED".equals(status) && !"DRAFT".equals(status)
                && !"PENDING".equals(status) && !"REJECTED".equals(status) && !"HIDDEN".equals(status)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "status 仅支持 ALL / PUBLISHED / DRAFT / PENDING / REJECTED / HIDDEN");
        }
    }
}