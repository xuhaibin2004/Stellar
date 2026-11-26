package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.dto.BoardCreateRequest;
import com.stellarloft.content.vo.BoardResponse;
import com.stellarloft.content.dto.BoardUpdateRequest;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.stellarloft.content.service.TaxonomyAdminService;

/**
 * 板块管理（仅 ADMIN）。编排与审计在 moderation 的 TaxonomyAdminService（同事务），
 * 数据操作统一委托 BoardService。
 */
@Tag(name = "审核-板块管理", description = "板块列表 / 新建 / 编辑 / 启停（仅 ADMIN）")
@Validated
@RestController
@RequestMapping("/api/admin/boards")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminBoardController {

    private final BoardService boardService;
    private final TaxonomyAdminService taxonomyAdminService;

    @Operation(summary = "后台板块列表", description = "含停用板块，按 sortOrder、id 升序")
    @GetMapping
    public ApiResponse<List<BoardResponse>> list() {
        return ApiResponse.ok(boardService.listAll());
    }

    @Operation(summary = "新建板块", description = "slug 创建后不可改；重复 → 409/20007")
    @PostMapping
    public ResponseEntity<ApiResponse<BoardResponse>> create(
            @Valid @RequestBody BoardCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(taxonomyAdminService.createBoard(currentUser.userId(), request)));
    }

    @Operation(summary = "编辑板块", description = "仅名称/简介/排序（不接收 slug）")
    @PutMapping("/{id}")
    public ApiResponse<BoardResponse> update(
            @PathVariable("id") @Positive(message = "板块 ID 不合法") Long id,
            @Valid @RequestBody BoardUpdateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(taxonomyAdminService.updateBoard(currentUser.userId(), id, request));
    }

    @Operation(summary = "启用板块", description = "幂等")
    @PostMapping("/{id}/activate")
    public ApiResponse<BoardResponse> activate(
            @PathVariable("id") @Positive(message = "板块 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(taxonomyAdminService.activateBoard(currentUser.userId(), id));
    }

    @Operation(summary = "停用板块", description = "幂等；停用后前台不可见、新内容不可选，既有内容仍可访问")
    @PostMapping("/{id}/deactivate")
    public ApiResponse<BoardResponse> deactivate(
            @PathVariable("id") @Positive(message = "板块 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(taxonomyAdminService.deactivateBoard(currentUser.userId(), id));
    }
}
