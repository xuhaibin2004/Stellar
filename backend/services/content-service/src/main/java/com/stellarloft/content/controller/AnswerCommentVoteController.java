package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.service.answer.command.AnswerCommentVoteCmd;
import com.stellarloft.content.service.answer.command.AnswerCommentVoteCmdExe;
import com.stellarloft.content.vo.AnswerCommentVoteResponse;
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
 * 回答评论投票接口（171–174）：赞同 / 反对 / 取消，全部需登录、幂等，镜像 {@code AnswerVoteController}。
 *
 * <p>四个端点共用 {@link AnswerCommentVoteCmdExe#execute(AnswerCommentVoteCmd)}：动作差异由
 * {@link com.stellarloft.content.service.answer.command.VoteAction} 承载。
 */
@Tag(name = "问答-回答评论投票", description = "回答评论赞同 / 反对与取消（全部需登录；自投 400/10001；幂等 no-op）")
@Validated
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AnswerCommentVoteController {

    private final AnswerCommentVoteCmdExe answerCommentVoteCmdExe;

    @Operation(summary = "赞同回答评论",
            description = "需登录；首次赞同或由反对切换均 200；重复赞同 200 幂等；错误码 10001/10003/10005/20004")
    @PostMapping("/answer-comments/{id}/upvote")
    public ApiResponse<AnswerCommentVoteResponse> upvote(
            @PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerCommentVoteCmdExe.execute(
                AnswerCommentVoteCmd.upvote(id, requireUser(currentUser))));
    }

    @Operation(summary = "取消赞同回答评论",
            description = "需登录；仅删除赞同票，无赞同或当前为反对票 200 幂等；错误码 10001/10003/10005/20004")
    @DeleteMapping("/answer-comments/{id}/upvote")
    public ApiResponse<AnswerCommentVoteResponse> cancelUpvote(
            @PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerCommentVoteCmdExe.execute(
                AnswerCommentVoteCmd.cancelUpvote(id, requireUser(currentUser))));
    }

    @Operation(summary = "反对回答评论",
            description = "需登录；首次反对或由赞同切换均 200（不发通知）；重复反对 200 幂等；错误码 10001/10003/10005/20004")
    @PostMapping("/answer-comments/{id}/downvote")
    public ApiResponse<AnswerCommentVoteResponse> downvote(
            @PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerCommentVoteCmdExe.execute(
                AnswerCommentVoteCmd.downvote(id, requireUser(currentUser))));
    }

    @Operation(summary = "取消反对回答评论",
            description = "需登录；仅删除反对票，无反对或当前为赞同票 200 幂等；错误码 10001/10003/10005/20004")
    @DeleteMapping("/answer-comments/{id}/downvote")
    public ApiResponse<AnswerCommentVoteResponse> cancelDownvote(
            @PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerCommentVoteCmdExe.execute(
                AnswerCommentVoteCmd.cancelDownvote(id, requireUser(currentUser))));
    }

    private static Long requireUser(AuthPrincipal currentUser) {
        if (currentUser == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录态无效或已过期");
        }
        return currentUser.userId();
    }
}