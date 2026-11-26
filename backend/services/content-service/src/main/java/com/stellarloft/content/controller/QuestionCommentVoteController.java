package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.vo.QuestionCommentVoteResponse;
import com.stellarloft.content.service.QuestionCommentVoteService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 问题评论投票接口（175–178）：赞同 / 反对 / 取消，全部需登录、幂等，镜像 {@code AnswerCommentVoteController}。
 */
@Tag(name = "问答-问题评论投票", description = "问题评论赞同 / 反对与取消（全部需登录；自投 400/10001；幂等 no-op）")
@Validated
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class QuestionCommentVoteController {

    private final QuestionCommentVoteService questionCommentVoteService;

    @Operation(summary = "赞同问题评论",
            description = "需登录；首次赞同或由反对切换均 200；重复赞同 200 幂等；错误码 10001/10003/10005/20004")
    @PostMapping("/question-comments/{id}/upvote")
    public ApiResponse<QuestionCommentVoteResponse> upvote(
            @PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(questionCommentVoteService.upvote(id, requireUser(currentUser)));
    }

    @Operation(summary = "取消赞同问题评论",
            description = "需登录；仅删除赞同票，无赞同或当前为反对票 200 幂等；错误码 10001/10003/10005/20004")
    @DeleteMapping("/question-comments/{id}/upvote")
    public ApiResponse<QuestionCommentVoteResponse> cancelUpvote(
            @PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(questionCommentVoteService.cancelUpvote(id, requireUser(currentUser)));
    }

    @Operation(summary = "反对问题评论",
            description = "需登录；首次反对或由赞同切换均 200（不发通知）；重复反对 200 幂等；错误码 10001/10003/10005/20004")
    @PostMapping("/question-comments/{id}/downvote")
    public ApiResponse<QuestionCommentVoteResponse> downvote(
            @PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(questionCommentVoteService.downvote(id, requireUser(currentUser)));
    }

    @Operation(summary = "取消反对问题评论",
            description = "需登录；仅删除反对票，无反对或当前为赞同票 200 幂等；错误码 10001/10003/10005/20004")
    @DeleteMapping("/question-comments/{id}/downvote")
    public ApiResponse<QuestionCommentVoteResponse> cancelDownvote(
            @PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(questionCommentVoteService.cancelDownvote(id, requireUser(currentUser)));
    }

    private static Long requireUser(AuthPrincipal currentUser) {
        if (currentUser == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录态无效或已过期");
        }
        return currentUser.userId();
    }
}