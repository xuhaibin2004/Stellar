package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.dto.AnswerCreateRequest;
import com.stellarloft.content.dto.AnswerUpdateRequest;
import com.stellarloft.content.vo.AnswerView;
import com.stellarloft.content.service.AnswerService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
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
 * 回答接口（读 + 写 + 采纳）。
 *
 * <p>路径前缀故意是 /api（不是 /api/answers）：列表与创建挂在问题下
 * （/api/questions/{id}/answers），编辑 / 删除 / 采纳落在回答自身（/api/answers/{id}）。
 */
@Slf4j
@Tag(name = "问答-回答", description = "回答 / 编辑 / 删除 / 采纳 / 列表")
@Validated
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AnswerController {

    private final AnswerService answerService;

    @Operation(summary = "问题下的回答列表（游客）",
            description = "sort=default（采纳置顶 + 得分降序 + 时间升序，第十七轮行为变更）/ oldest / newest；"
                    + "登录用户额外能看到自己的待审/未通过回答（带状态与 reviewNote）")
    @GetMapping("/questions/{id}/answers")
    public ApiResponse<PageResult<AnswerView>> list(
            @PathVariable("id") @Positive(message = "问题 ID 不合法") Long questionId,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @RequestParam(name = "sort", defaultValue = "default")
            @Pattern(regexp = "default|oldest|newest", message = "sort 仅支持 default / oldest / newest") String sort,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerService.pageByQuestionForViewer(questionId, page, pageSize, sort,
                currentUser == null ? null : currentUser.userId()));
    }

    @Operation(summary = "写回答", description = "需登录；只能回答已发布的问题；内容 1-20000 字符")
    @PostMapping("/questions/{id}/answers")
    public ResponseEntity<ApiResponse<AnswerView>> create(
            @PathVariable("id") @Positive(message = "问题 ID 不合法") Long questionId,
            @Valid @RequestBody AnswerCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        AnswerView view = answerService.create(questionId, currentUser.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    @Operation(summary = "编辑回答", description = "需登录且为回答作者")
    @PutMapping("/answers/{id}")
    public ApiResponse<AnswerView> update(@PathVariable("id") @Positive(message = "回答 ID 不合法") Long id,
                                          @Valid @RequestBody AnswerUpdateRequest request,
                                          @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerService.update(id, currentUser.userId(), request));
    }

    @Operation(summary = "删除回答", description = "需登录且为回答作者；若已采纳则问题回到未解决并扣回热度")
    @DeleteMapping("/answers/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") @Positive(message = "回答 ID 不合法") Long id,
                                       @AuthenticationPrincipal AuthPrincipal currentUser) {
        answerService.delete(id, currentUser.userId());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "采纳回答", description = "仅提问者；重复采纳同一回答幂等；切换采纳时旧回答复位")
    @PostMapping("/answers/{id}/accept")
    public ApiResponse<AnswerView> accept(@PathVariable("id") @Positive(message = "回答 ID 不合法") Long id,
                                          @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerService.accept(id, currentUser.userId()));
    }
}