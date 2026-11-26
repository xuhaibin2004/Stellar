package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.vo.BoardResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 板块接口（游客可访问）。
 */
@Tag(name = "板块", description = "板块列表与详情（种子数据，无管理入口）")
@Validated
@RestController
@RequestMapping("/api/boards")
@RequiredArgsConstructor
public class BoardController {

    private final BoardService boardService;

    @Operation(summary = "全部板块", description = "按 sort_order 升序")
    @GetMapping
    public ApiResponse<List<BoardResponse>> list() {
        return ApiResponse.ok(boardService.listActive());
    }

    @Operation(summary = "板块详情", description = "按 slug 查询；不存在返回 404")
    @GetMapping("/{slug}")
    public ApiResponse<BoardResponse> detail(
            @PathVariable("slug") @NotBlank(message = "板块 slug 不能为空") @Size(max = 32, message = "板块 slug 不合法") String slug) {
        return ApiResponse.ok(boardService.getBySlug(slug));
    }
}
