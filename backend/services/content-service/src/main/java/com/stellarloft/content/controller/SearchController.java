package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.content.vo.SearchOverviewResponse;
import com.stellarloft.content.vo.SearchPageResponse;
import com.stellarloft.content.vo.SearchSuggestionResponse;
import com.stellarloft.content.service.SearchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "搜索", description = "全站搜索：概览 / 分类型分页 / 联想（游客可读）")
@Validated
@RestController
@RequestMapping("/api/search")
@RequiredArgsConstructor
public class SearchController {

    private final SearchService searchService;

    @Operation(summary = "搜索概览（游客）",
            description = "五种类型各返回前 limit 条与总数；不做跨类型混排；q 必填、最长 50")
    @GetMapping
    public ApiResponse<SearchOverviewResponse> overview(
            @RequestParam("q") @NotBlank(message = "搜索词不能为空")
            @Size(max = 50, message = "搜索词最多 50 个字符") String q,
            @RequestParam(name = "limit", defaultValue = "5")
            @Min(value = 1, message = "limit 至少为 1")
            @Max(value = 10, message = "limit 最多 10") int limit) {
        return ApiResponse.ok(searchService.overview(q, limit));
    }

    @Operation(summary = "搜索联想（游客）",
            description = "标签 / 用户 / 帖子标题 / 问题标题混合联想；limit 1-10，默认 8")
    @GetMapping("/suggest")
    public ApiResponse<List<SearchSuggestionResponse>> suggest(
            @RequestParam("q") @NotBlank(message = "搜索词不能为空")
            @Size(max = 50, message = "搜索词最多 50 个字符") String q,
            @RequestParam(name = "limit", defaultValue = "8")
            @Min(value = 1, message = "limit 至少为 1")
            @Max(value = 10, message = "limit 最多 10") int limit) {
        return ApiResponse.ok(searchService.suggest(q, limit));
    }

    @Operation(summary = "分类型搜索（游客）",
            description = "type=post|question|answer|user|tag；page 从 1 开始；pageSize 1-20；"
                    + "sort=relevance|latest")
    @GetMapping("/{type}")
    public ApiResponse<SearchPageResponse> search(
            @PathVariable("type")
            @Pattern(regexp = "post|question|answer|user|tag",
                    message = "type 仅支持 post / question / answer / user / tag") String type,
            @RequestParam("q") @NotBlank(message = "搜索词不能为空")
            @Size(max = 50, message = "搜索词最多 50 个字符") String q,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 20, message = "pageSize 最多 20") int pageSize,
            @RequestParam(name = "sort", defaultValue = "relevance")
            @Pattern(regexp = "relevance|latest", message = "sort 仅支持 relevance / latest") String sort) {
        return ApiResponse.ok(searchService.search(q, type, page, pageSize, sort));
    }
}