package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.dto.TagMergeRequest;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.content.service.TagService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.service.TaxonomyAdminService;

/**
 * 标签管理（仅 ADMIN）。编排与审计在 moderation 的 TaxonomyAdminService（同事务）；
 * 合并的 qa 侧关系迁移经 QuestionService，content 侧经 TagService。
 */
@Tag(name = "审核-标签管理", description = "标签分页 / 改名 / 合并 / 删除空标签（仅 ADMIN）")
@Validated
@RestController
@RequestMapping("/api/admin/tags")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminTagController {

    private final TagService tagService;
    private final TaxonomyAdminService taxonomyAdminService;

    @Operation(summary = "后台标签分页", description = "按 post_count + question_count 降序；keyword 匹配名称")
    @GetMapping
    public ApiResponse<PageResult<TagResponse>> list(
            @RequestParam(name = "keyword", required = false) @Size(max = 50, message = "关键词最多 50 个字符")
            String keyword,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(tagService.adminPage(keyword, page, pageSize));
    }

    @Operation(summary = "标签改名", description = "≤20 字符；重名 → 409/20007")
    @PutMapping("/{id}")
    public ApiResponse<TagResponse> rename(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
            @Valid @RequestBody TagRenameRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(taxonomyAdminService.renameTag(currentUser.userId(), id, request.name()));
    }

    @Operation(summary = "合并标签", description = "source 的全部内容并入 target，source 被删除；返回目标标签")
    @PostMapping("/merge")
    public ApiResponse<TagResponse> merge(
            @Valid @RequestBody TagMergeRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(taxonomyAdminService.mergeTags(currentUser.userId(),
                request.sourceTagId(), request.targetTagId()));
    }

    @Operation(summary = "删除空标签", description = "仅 postCount + questionCount = 0 可删；非空 → 409/20005")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        taxonomyAdminService.deleteTag(currentUser.userId(), id);
        return ResponseEntity.noContent().build();
    }

    /** 改名请求体 */
    public record TagRenameRequest(
            @NotNull(message = "标签名不能为空")
            @Size(max = 20, message = "标签名最多 20 个字符")
            String name
    ) {
    }
}
