package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.dto.TagAliasCreateRequest;
import com.stellarloft.content.dto.TagCreateRequest;
import com.stellarloft.content.dto.TagDeactivateRequest;
import com.stellarloft.content.dto.TagMergeRequest;
import com.stellarloft.content.dto.TagUpdateRequest;
import com.stellarloft.content.vo.AdminTagResponse;
import com.stellarloft.content.vo.TagAliasItem;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.content.service.TagService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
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
import com.stellarloft.content.service.TaxonomyAdminService;

import java.util.List;

/**
 * 标签管理（仅 ADMIN）。编排与审计在 moderation 的 TaxonomyAdminService（同事务）；
 * 合并的 qa 侧关系迁移经 QuestionService，content 侧经 TagService。
 *
 * <p>标签治理轮次（V51）新增：新建 / 启停 / 别名增删查；分页支持 {@code active} 过滤，
 * keyword 同时匹配名称与别名。所有路径都在网关既有的 {@code /api/admin/tags/**} 路由下，网关不用改。
 */
@Tag(name = "审核-标签管理", description = "标签分页 / 新建 / 改名 / 启停 / 别名 / 合并 / 删除空标签（仅 ADMIN）")
@Validated
@RestController
@RequestMapping("/api/admin/tags")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminTagController {

    private final TagService tagService;
    private final TaxonomyAdminService taxonomyAdminService;

    @Operation(summary = "后台标签分页",
            description = "按 post_count + question_count 降序；keyword 同时匹配名称与别名；active 不传表示全部")
    @GetMapping
    public ApiResponse<PageResult<AdminTagResponse>> list(
            @RequestParam(name = "keyword", required = false) @Size(max = 50, message = "关键词最多 50 个字符")
            String keyword,
            @RequestParam(name = "active", required = false) Boolean active,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(tagService.adminPage(keyword, active, page, pageSize));
    }

    @Operation(summary = "标签详情", description = "含别名列表")
    @GetMapping("/{id}")
    public ApiResponse<AdminTagResponse> detail(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id) {
        return ApiResponse.ok(tagService.adminDetail(id));
    }

    @Operation(summary = "新建标签", description = "名称与别名都走归一化与敏感词校验；重名或撞别名 → 409/20007")
    @PostMapping
    public ResponseEntity<ApiResponse<AdminTagResponse>> create(
            @Valid @RequestBody TagCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(taxonomyAdminService.createTag(currentUser.userId(), request)));
    }

    @Operation(summary = "标签编辑", description = "改名（可保留旧名为别名）与改简介；重名或撞别名 → 409/20007")
    @PutMapping("/{id}")
    public ApiResponse<AdminTagResponse> update(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
            @Valid @RequestBody TagUpdateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(taxonomyAdminService.updateTag(currentUser.userId(), id, request));
    }

    @Operation(summary = "启用标签", description = "幂等；启用后重新出现在热门与联想中")
    @PostMapping("/{id}/activate")
    public ApiResponse<AdminTagResponse> activate(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(taxonomyAdminService.activateTag(currentUser.userId(), id));
    }

    @Operation(summary = "停用标签", description = "幂等；停用后前台不推荐、新内容不可选，既有内容仍可访问")
    @PostMapping("/{id}/deactivate")
    public ApiResponse<AdminTagResponse> deactivate(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
            @Valid @RequestBody(required = false) TagDeactivateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(taxonomyAdminService.deactivateTag(currentUser.userId(), id,
                request == null ? null : request.reason()));
    }

    @Operation(summary = "标签别名列表", description = "含 source 与 mergedFromTagId")
    @GetMapping("/{id}/aliases")
    public ApiResponse<List<TagAliasItem>> listAliases(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id) {
        return ApiResponse.ok(tagService.listAliases(id));
    }

    @Operation(summary = "新增标签别名", description = "与标签名或其它别名冲突 → 409/20007")
    @PostMapping("/{id}/aliases")
    public ResponseEntity<ApiResponse<TagAliasItem>> addAlias(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
            @Valid @RequestBody TagAliasCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(taxonomyAdminService.addTagAlias(currentUser.userId(), id, request.alias())));
    }

    @Operation(summary = "删除标签别名", description = "别名不属于该标签 → 404/20004；成功返回 204")
    @DeleteMapping("/{id}/aliases/{aliasId}")
    public ResponseEntity<Void> removeAlias(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
            @PathVariable("aliasId") @Positive(message = "别名 ID 不合法") Long aliasId,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        taxonomyAdminService.removeTagAlias(currentUser.userId(), id, aliasId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "合并标签", description = "source 的全部内容并入 target，source 被删除且名字转为 target 的别名；"
            + "目标停用 → 409/20005")
    @PostMapping("/merge")
    public ApiResponse<TagResponse> merge(
            @Valid @RequestBody TagMergeRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(taxonomyAdminService.mergeTags(currentUser.userId(),
                request.sourceTagId(), request.targetTagId()));
    }

    @Operation(summary = "删除空标签", description = "仅 postCount + questionCount = 0 可删；非空 → 409/20005；别名一并删除")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        taxonomyAdminService.deleteTag(currentUser.userId(), id);
        return ResponseEntity.noContent().build();
    }
}
