package com.stellarloft.governance.controller;

import com.stellarloft.governance.service.ModerationService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台私信处置接口。
 *
 * <p>管理员没有浏览会话的接口（隐私第一）：只能通过举报快照触达被举报的那一条，
 * 这里只暴露「删除违规私信」；删除为软删（内容保留供审计），双方会话里显示占位，不发通知。
 */
@Tag(name = "后台私信处置", description = "管理员删除违规私信（软删 + 审计，不发通知）")
@Validated
@RestController
@RequestMapping("/api/admin/messages")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('MODERATOR','ADMIN')")
public class AdminMessageController {

    private final ModerationService moderationService;

    @Operation(summary = "删除违规私信",
            description = "MODERATOR/ADMIN；软删为 DELETED（双方看到「该消息已被删除」）；写审计；不发通知；重复删除 409/20005")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable("id") @Positive(message = "消息 ID 不合法") Long id,
            @RequestParam(name = "reason", required = false) @Size(max = 500, message = "原因最多 500 字") String reason,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        moderationService.deleteMessage(currentUser.userId(), id, reason);
        return ResponseEntity.noContent().build();
    }
}