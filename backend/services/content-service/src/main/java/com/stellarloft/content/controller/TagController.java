package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.TagFollowResponse;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.content.service.TagFollowService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 标签接口（读接口游客可访问，关注类接口需登录）。
 *
 * <p>路由顺序说明：{@code /following} 是字面量路径，Spring MVC 的路径匹配里字面量优先于
 * {@code /{id}} 模板，因此不会被当成 ID 解析；安全规则也必须把 {@code GET /api/tags/following}
 * 声明在 {@code GET /api/tags/**} 的 permitAll 之前（否则拿不到 {@code currentUser}）。
 */
@Tag(name = "标签", description = "热门标签、标签详情与标签关注")
@Validated
@RestController
@RequestMapping("/api/tags")
@RequiredArgsConstructor
public class TagController {

    private final TagService tagService;
    private final TagFollowService tagFollowService;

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

    @Operation(summary = "我关注的标签",
            description = "需登录；按关注时间倒序，含已停用标签（带 active=false）；pageSize ≤ 50")
    @GetMapping("/following")
    public ApiResponse<PageResult<TagResponse>> following(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "20")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(tagFollowService.pageFollowing(currentUser.userId(), page, pageSize));
    }

    @Operation(summary = "标签详情", description = "不存在返回 404；登录时返回 following，游客为 null")
    @GetMapping("/{id}")
    public ApiResponse<TagResponse> detail(@PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
                                           @AuthenticationPrincipal AuthPrincipal currentUser) {
        // 游客（permitAll）principal 为 null → following 为 null，前端据此隐藏关注按钮
        return ApiResponse.ok(tagService.getById(id, currentUser == null ? null : currentUser.userId()));
    }

    @Operation(summary = "关注标签",
            description = "需登录；幂等。停用标签 → 409/20005；超过 100 个 → 409/20005")
    @PutMapping("/{id}/follow")
    public ApiResponse<TagFollowResponse> follow(@PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
                                                 @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(tagFollowService.follow(currentUser.userId(), id));
    }

    @Operation(summary = "取消关注标签", description = "需登录；幂等，标签不存在时也返回成功")
    @DeleteMapping("/{id}/follow")
    public ApiResponse<TagFollowResponse> unfollow(@PathVariable("id") @Positive(message = "标签 ID 不合法") Long id,
                                                   @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(tagFollowService.unfollow(currentUser.userId(), id));
    }
}
