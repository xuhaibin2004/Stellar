package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.service.answer.command.AnswerVoteCmd;
import com.stellarloft.content.service.answer.command.AnswerVoteCmdExe;
import com.stellarloft.content.vo.AnswerVoteResponse;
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
 * 回答投票接口（157-160）。POST 与 DELETE 同形状返回 200；请求无 body。
 *
 * <p>四个端点共用 {@link AnswerVoteCmdExe#execute(AnswerVoteCmd)}：动作差异由
 * {@link AnswerVoteCmd.Action} 承载，Controller 只做「路径 + 方法 → 动作」的翻译。
 *
 * <p>错误码零新增：10001（自投 / 校验）、10003（未登录）、10005（账号状态）、
 * 20004（回答或问题不可见）。重复同票幂等（200），当前是反向票时切换（200）。
 */
@Tag(name = "问答-回答投票", description = "赞同 / 反对与取消（一人一票）")
@Validated
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AnswerVoteController {

    private final AnswerVoteCmdExe answerVoteCmdExe;

    @Operation(summary = "赞同回答", description = "需登录；不能给自己的回答投票（400/10001）；"
            + "重复赞同 200 幂等；当前是反对票时切换为赞同；回答或问题不可见 404/20004；账号禁用 403/10005")
    @PostMapping("/answers/{id}/upvote")
    public ApiResponse<AnswerVoteResponse> upvote(
            @PathVariable("id") @Positive(message = "回答 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerVoteCmdExe.execute(AnswerVoteCmd.upvote(id, requireUser(currentUser))));
    }

    @Operation(summary = "取消赞同", description = "需登录；当前没有赞同票（含反对态）200 幂等；"
            + "取消成功作者声望 -2（0 下限截断）；已落库的通知不撤回")
    @DeleteMapping("/answers/{id}/upvote")
    public ApiResponse<AnswerVoteResponse> cancelUpvote(
            @PathVariable("id") @Positive(message = "回答 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerVoteCmdExe.execute(AnswerVoteCmd.cancelUpvote(id, requireUser(currentUser))));
    }

    @Operation(summary = "反对回答", description = "需登录；不能给自己的回答投票（400/10001）；"
            + "重复反对 200 幂等；当前是赞同票时切换；反对不发通知、不动声望")
    @PostMapping("/answers/{id}/downvote")
    public ApiResponse<AnswerVoteResponse> downvote(
            @PathVariable("id") @Positive(message = "回答 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerVoteCmdExe.execute(AnswerVoteCmd.downvote(id, requireUser(currentUser))));
    }

    @Operation(summary = "取消反对", description = "需登录；当前没有反对票 200 幂等；取消只动计数")
    @DeleteMapping("/answers/{id}/downvote")
    public ApiResponse<AnswerVoteResponse> cancelDownvote(
            @PathVariable("id") @Positive(message = "回答 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(answerVoteCmdExe.execute(AnswerVoteCmd.cancelDownvote(id, requireUser(currentUser))));
    }

    /** anyRequest().authenticated() 兜底下不可能为 null；防御式 401/10003 */
    private static Long requireUser(AuthPrincipal currentUser) {
        if (currentUser == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录态无效或已过期");
        }
        return currentUser.userId();
    }
}