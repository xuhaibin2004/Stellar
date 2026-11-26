package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.content.service.TagService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 标签接口（游客可访问）。
 */
@Tag(name = "标签", description = "热门标签与标签详情")
@Validated
@RestController
@RequestMapping("/api/tags")
@RequiredArgsConstructor
public class TagController {

    private final TagService tagService;

    @Operation(summary = "热门标签列表", description = "按 post_count 降序；keyword 用于发帖时联想（≤20 字符）")
    @GetMapping
    public ApiResponse<List<TagResponse>> list(
            @RequestParam(name = "limit", defaultValue = "20")
            @Min(value = 1, message = "limit 至少为 1")
            @Max(value = 50, message = "limit 最多 50") int limit,
            @RequestParam(name = "keyword", required = false)
            @Size(max = 20, message = "关键词最多 20 个字符") String keyword) {
        return ApiResponse.ok(tagService.listHot(limit, keyword));
    }

    @Operation(summary = "标签详情", description = "不存在返回 404")
    @GetMapping("/{id}")
    public ApiResponse<TagResponse> detail(@PathVariable("id") @Positive(message = "标签 ID 不合法") Long id) {
        return ApiResponse.ok(tagService.getById(id));
    }
}