package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.util.IpUtils;
import com.stellarloft.content.dto.QuestionCreateRequest;
import com.stellarloft.content.vo.QuestionDetailResponse;
import com.stellarloft.content.vo.QuestionListItemResponse;
import com.stellarloft.content.dto.query.QuestionListQuery;
import com.stellarloft.content.dto.QuestionUpdateRequest;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

/**
 * 问题接口（读 + 写）。
 * Controller 只做参数校验与组装；归属校验、计数与热度在 QuestionService。
 * 注意：/mine 必须声明在 /{id} 之前语义（Spring MVC 字面量优先），安全规则同样先具体后通配。
 */
@Slf4j
@Tag(name = "问答-问题", description = "提问 / 编辑 / 删除 / 列表 / 详情（含浏览去重与热度）")
@Validated
@RestController
@RequestMapping("/api/questions")
@RequiredArgsConstructor
public class QuestionController {

    private final QuestionService questionService;

    // ===== 读路径 =====

    @Operation(summary = "问题列表（游客）",
            description = "仅已发布；支持板块/标签/作者过滤、关键词搜索、最新/热门排序、已回答与已解决筛选；"
                    + "following=true 只看关注的人（需登录，未登录返回 401）；"
                    + "followingTags=true 只看我关注标签的问题（需登录，与 following 互斥）")
    @GetMapping
    public ApiResponse<PageResult<QuestionListItemResponse>> list(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @RequestParam(name = "boardId", required = false)
            @Positive(message = "boardId 不合法") Long boardId,
            @RequestParam(name = "tagId", required = false)
            @Positive(message = "tagId 不合法") Long tagId,
            @RequestParam(name = "authorId", required = false)
            @Positive(message = "authorId 不合法") Long authorId,
            @RequestParam(name = "keyword", required = false)
            @Size(max = 50, message = "关键词最多 50 个字符") String keyword,
            @RequestParam(name = "sort", defaultValue = "latest")
            @Pattern(regexp = "latest|hot", message = "sort 仅支持 latest / hot") String sort,
            @RequestParam(name = "answered", required = false) Boolean answered,
            @RequestParam(name = "solved", required = false) Boolean solved,
            @RequestParam(name = "following", defaultValue = "false") boolean following,
            @RequestParam(name = "followingTags", defaultValue = "false") boolean followingTags,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        QuestionListQuery query = new QuestionListQuery(page, pageSize, boardId, tagId, authorId, keyword, sort,
                answered, solved, following, followingTags, currentUser == null ? null : currentUser.userId());
        return ApiResponse.ok(questionService.pagePublished(query));
    }

    @Operation(summary = "我的问题",
            description = "需登录；status=ALL|PUBLISHED|PENDING|REJECTED（默认 ALL），按创建时间倒序")
    @GetMapping("/mine")
    public ApiResponse<PageResult<QuestionListItemResponse>> mine(
            @RequestParam(name = "status", defaultValue = "ALL")
            @Pattern(regexp = "ALL|PUBLISHED|PENDING|REJECTED",
                    message = "status 仅支持 ALL / PUBLISHED / PENDING / REJECTED") String status,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(questionService.pageMine(currentUser.userId(), status, page, pageSize));
    }

    @Operation(summary = "问题详情（游客）",
            description = "已发布问题任何人可见，浏览按「问题 + 查看者 + 自然日」去重后 +1；"
                    + "待审/未通过仅提问者可见（带 reviewNote）；隐藏/已删除返回 404")
    @GetMapping("/{id}")
    public ApiResponse<QuestionDetailResponse> detail(@PathVariable("id") @Positive(message = "问题 ID 不合法") Long id,
                                                      @AuthenticationPrincipal AuthPrincipal currentUser,
                                                      HttpServletRequest request) {
        // 游客访问（permitAll）时 principal 为 null；游客浏览去重需要 IP 作为查看者 key
        return ApiResponse.ok(questionService.getDetail(id,
                currentUser == null ? null : currentUser.userId(), IpUtils.getClientIp(request)));
    }

    // ===== 写路径 =====

    @Operation(summary = "提问", description = "需登录；提问即发布（无草稿）；标签 1-5 个")
    @PostMapping
    public ResponseEntity<ApiResponse<QuestionDetailResponse>> create(
            @Valid @RequestBody QuestionCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        QuestionDetailResponse detail = questionService.create(currentUser.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(detail));
    }

    @Operation(summary = "编辑问题", description = "需登录且为提问者；标签全量覆盖；板块变更做计数差集调整")
    @PutMapping("/{id}")
    public ApiResponse<QuestionDetailResponse> update(@PathVariable("id") @Positive(message = "问题 ID 不合法") Long id,
                                                      @Valid @RequestBody QuestionUpdateRequest request,
                                                      @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(questionService.update(id, currentUser.userId(), request));
    }

    @Operation(summary = "删除问题", description = "需登录且为提问者；级联删除其下回答并同步各类计数")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") @Positive(message = "问题 ID 不合法") Long id,
                                       @AuthenticationPrincipal AuthPrincipal currentUser) {
        questionService.delete(id, currentUser.userId());
        return ResponseEntity.noContent().build();
    }
}