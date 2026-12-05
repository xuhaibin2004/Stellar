package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.outbox.InboxGuard;
import com.stellarloft.identity.api.MailUserProfile;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.api.UserSearchItem;
import com.stellarloft.identity.api.UserSearchPage;
import com.stellarloft.identity.api.UserSearchQuery;
import com.stellarloft.identity.api.UserSuggestQuery;
import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.service.AuthService;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 服务间内部用户接口：content / governance / notification 通过 Feign 调用，<b>不对外暴露</b>。
 *
 * <p>鉴权只有一层：{@code X-Internal-Token}（见 {@code com.stellarloft.security.InternalTokenFilter}）。
 * 这些路径在 SecurityConfig 里 {@code permitAll}，因为调用方没有终端用户的 JWT；
 * 安全性完全由共享令牌保证，所以令牌缺失时非 dev 环境直接拒绝启动。
 *
 * <p>为什么不用网关暴露：内部接口一旦出现在公网路由上，共享令牌就是唯一防线，
 * 把「泄露即全站用户数据可读写」的风险压到最低的做法是压根不给它外部入口。
 */
@Tag(name = "内部-用户", description = "服务间调用（X-Internal-Token）")
@RestController
@RequestMapping("/internal/users")
@RequiredArgsConstructor
public class InternalUserController {

    /** 单次批量校验屏蔽关系的上限（防止超长 OR 链与请求体膨胀） */
    static final int MAX_BLOCK_PAIRS_PER_REQUEST = 500;
    /** 双向屏蔽关系列表的单次返回上限 */
    static final int MAX_BLOCK_RELATION_LIMIT = 1000;
    /** 批量查角色的单次上限（治理批量审核 / 批量处置预检，防止请求体膨胀） */
    static final int MAX_ROLE_IDS_PER_REQUEST = 500;

    private final UserService userService;
    private final AuthService authService;
    private final BlockService blockService;
    private final InboxGuard inboxGuard;

    @Operation(summary = "校验拉黑关系（通知/私信域代理）")
    @GetMapping("/blocks/check")
    public ApiResponse<Boolean> isBlocked(@RequestParam(required = false) Long blockerId,
                                          @RequestParam(required = false) Long blockedId) {
        return ApiResponse.ok(blockService.isBlocked(blockerId, blockedId));
    }

    @Operation(summary = "封禁凭证核验（申诉系统：无登录态提交封禁申诉前核验账号+密码）",
            description = "与 AuthService.login 同口径安全要求：三维度限流 + 哑哈希防计时侧信道 + 统一 BAD_CREDENTIALS；"
                    + "密码验证通过后才判断封禁态，未封禁/已自动到期解封抛 STATE_NOT_ALLOWED；不签发任何 JWT。")
    @PostMapping("/verify-banned-credentials")
    public ApiResponse<BannedAccountSnapshot> verifyBannedCredentials(
            @RequestBody BannedAccountVerifyRequest request) {
        return ApiResponse.ok(authService.verifyBannedCredentials(request));
    }

    @Operation(summary = "实时处罚态查询（申诉系统：审批 USER_BAN / USER_MUTE 申诉时核对当下真实状态）",
            description = "不走任何缓存，先执行惰性到期检查（封禁/禁言到期自动恢复），再返回当下 status / bannedUntil / "
                    + "mutedUntil / punishReason。")
    @GetMapping("/{userId}/punishment-status")
    public ApiResponse<UserPunishmentSnapshot> punishmentStatus(@PathVariable Long userId) {
        return ApiResponse.ok(userService.punishmentStatus(userId));
    }

    @Operation(summary = "批量校验拉黑关系（一次查询）")
    @PostMapping("/blocks/batch")
    public ApiResponse<Set<BlockPair>> findBlockedPairs(@RequestBody Collection<BlockPair> pairs) {
        if (pairs != null && pairs.size() > MAX_BLOCK_PAIRS_PER_REQUEST) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "单次最多校验 " + MAX_BLOCK_PAIRS_PER_REQUEST + " 对屏蔽关系");
        }
        return ApiResponse.ok(blockService.findBlockedPairs(pairs));
    }

    @Operation(summary = "双向屏蔽关系 ID（合并 out / in，供读路径过滤）")
    @GetMapping("/{userId}/block-relations")
    public ApiResponse<List<Long>> listBlockedRelationIds(
            @PathVariable Long userId,
            @RequestParam(name = "limit", defaultValue = "1000") int limit) {
        int clamped = Math.max(1, Math.min(MAX_BLOCK_RELATION_LIMIT, limit));
        return ApiResponse.ok(blockService.listBlockedRelationIds(userId, clamped));
    }

    @Operation(summary = "取作者摘要（要求 ACTIVE）")
    @GetMapping("/{userId}")
    public ApiResponse<UserBrief> requireActiveUser(@PathVariable Long userId) {
        return ApiResponse.ok(userService.requireActiveUser(userId));
    }

    @Operation(summary = "校验是否允许创建内容（封禁 / 禁言）")
    @PostMapping("/{userId}/create-check")
    public ApiResponse<Void> assertCanCreateContent(@PathVariable Long userId) {
        userService.assertCanCreateContent(userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "声望等级")
    @GetMapping("/{userId}/level")
    public ApiResponse<ReputationLevel> levelOf(@PathVariable Long userId) {
        return ApiResponse.ok(userService.levelOf(userId));
    }

    @Operation(summary = "作者快照（角色 / 注册天数 / 已发布内容数）")
    @GetMapping("/{userId}/snapshot")
    public ApiResponse<AuthorSnapshot> authorSnapshot(@PathVariable Long userId) {
        return ApiResponse.ok(userService.authorSnapshot(userId));
    }

    @Operation(summary = "用户角色")
    @GetMapping("/{userId}/role")
    public ApiResponse<String> roleOf(@PathVariable Long userId) {
        return ApiResponse.ok(userService.roleOf(userId));
    }

    @Operation(summary = "关注列表（最多 500 个）")
    @GetMapping("/{userId}/followees")
    public ApiResponse<List<Long>> listFolloweeIds(@PathVariable Long userId) {
        return ApiResponse.ok(userService.listFolloweeIds(userId));
    }

    @Operation(summary = "批量取作者摘要")
    @PostMapping("/briefs")
    public ApiResponse<Map<Long, UserBrief>> findBriefs(@RequestBody Collection<Long> ids) {
        return ApiResponse.ok(userService.findBriefs(ids));
    }

    @Operation(summary = "批量查角色", description = "治理批量审核 / 批量处置预检专用 fail-closed 查询；已注销 / 不存在的 id 不在结果中")
    @PostMapping("/roles")
    public ApiResponse<Map<Long, String>> rolesOf(@RequestBody Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty() || userIds.size() > MAX_ROLE_IDS_PER_REQUEST) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "单次最多查询 500 个用户角色");
        }
        return ApiResponse.ok(userService.rolesOf(userIds));
    }

    @Operation(summary = "批量把用户名解析为存活用户 ID")
    @PostMapping("/ids-by-usernames")
    public ApiResponse<Map<String, Long>> findActiveUserIdsByUsernames(@RequestBody Collection<String> usernames) {
        return ApiResponse.ok(userService.findActiveUserIdsByUsernames(usernames));
    }

    @Operation(summary = "邮件域用户目录（mail-service 专用：替代其直查 t_user）",
            description = "返回 username / email / nickname；已注销或不存在统一 404 / 20004，"
                    + "由调用方转为 Optional.empty()（SKIPPED USER_NOT_FOUND）。不过滤 status："
                    + "封禁用户仍需接收账号安全邮件。")
    @GetMapping("/{userId}/mail-profile")
    public ApiResponse<MailUserProfile> mailProfile(@PathVariable Long userId) {
        return ApiResponse.ok(userService.mailProfile(userId));
    }

    @Operation(summary = "用户搜索（content 搜索迁入：用户数据所有权归属 identity）",
            description = "只返回存活且 ACTIVE 的用户；excludeUserIds 为双向拉黑过滤；"
                    + "patterns 为已归一化的 LIKE 模式（逐词 AND、词内 username/nickname OR）。"
                    + "请求体走 POST JSON：excludeUserIds 可达上千个雪花 ID，GET Query 会撞 8KB 请求头上限，"
                    + "且 List 参数会被逗号拆分改写 LIKE 语义。")
    @PostMapping("/search")
    public ApiResponse<UserSearchPage> searchUsers(@RequestBody UserSearchQuery query) {
        return ApiResponse.ok(userService.searchUsers(query.patterns(), query.q(), query.prefix(),
                query.sort(), query.offset(), query.limit(), query.excludeUserIds()));
    }

    @Operation(summary = "用户搜索联想（POST JSON：同 /search，规避 Query 超限与逗号拆词）")
    @PostMapping("/suggest")
    public ApiResponse<List<UserSearchItem>> suggestUsers(@RequestBody UserSuggestQuery query) {
        return ApiResponse.ok(userService.suggestUsers(query.q(), query.prefix(), query.pattern(),
                query.limit(), query.excludeUserIds()));
    }

    @Operation(summary = "用户投影回填游标（运维：按 id 升序导出，content 初始化投影表）")
    @GetMapping("/projection-page")
    public ApiResponse<List<UserProfileSyncedEvent>> projectionPage(
            @RequestParam(defaultValue = "0") long afterId,
            @RequestParam(defaultValue = "500") int limit) {
        return ApiResponse.ok(userService.projectionPage(afterId, limit));
    }

    @Operation(summary = "调整发帖数")
    @PostMapping("/{userId}/counters/posts")
    public ApiResponse<Void> adjustPostCount(@PathVariable Long userId, @RequestParam int delta,
                                             @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("identity", eventId, () -> userService.adjustPostCount(userId, delta));
        return ApiResponse.ok();
    }

    @Operation(summary = "调整获赞数")
    @PostMapping("/{userId}/counters/likes")
    public ApiResponse<Void> adjustLikeReceivedCount(@PathVariable Long userId, @RequestParam int delta,
                                                     @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("identity", eventId, () -> userService.adjustLikeReceivedCount(userId, delta));
        return ApiResponse.ok();
    }

    @Operation(summary = "调整回答数")
    @PostMapping("/{userId}/counters/answers")
    public ApiResponse<Void> adjustAnswerCount(@PathVariable Long userId, @RequestParam int delta,
                                               @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("identity", eventId, () -> userService.adjustAnswerCount(userId, delta));
        return ApiResponse.ok();
    }

    @Operation(summary = "调整被采纳回答数（采纳榜解耦：内容域采纳/取消采纳/删除已采纳回答时同步）")
    @PostMapping("/{userId}/counters/accepted-answers")
    public ApiResponse<Void> adjustAcceptedAnswerCount(@PathVariable Long userId, @RequestParam int delta,
                                                       @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("identity", eventId, () -> userService.adjustAcceptedAnswerCount(userId, delta));
        return ApiResponse.ok();
    }

    @Operation(summary = "调整提问数")    @PostMapping("/{userId}/counters/questions")
    public ApiResponse<Void> adjustQuestionCount(@PathVariable Long userId, @RequestParam int delta,
                                                 @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("identity", eventId, () -> userService.adjustQuestionCount(userId, delta));
        return ApiResponse.ok();
    }

    @Operation(summary = "调整声望（写账本）")
    @PostMapping("/{userId}/reputation")
    public ApiResponse<Void> adjustReputation(@PathVariable Long userId,
                                             @RequestParam String action,
                                             @RequestParam(required = false) String targetType,
                                             @RequestParam(required = false) Long targetId,
                                             @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("identity", eventId,
                () -> userService.adjustReputation(userId, parseAction(action), targetType, targetId));
        return ApiResponse.ok();
    }

    @Operation(summary = "帖子删除时追回互动声望")
    @PostMapping("/{userId}/revoke/post")
    public ApiResponse<Void> revokePostInteractions(@PathVariable Long userId,
                                                   @RequestParam Long postId,
                                                   @RequestParam int likeCount,
                                                   @RequestParam int favoriteCount,
                                                   @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("identity", eventId,
                () -> userService.revokePostInteractions(userId, postId, likeCount, favoriteCount));
        return ApiResponse.ok();
    }

    @Operation(summary = "回答删除时追回赞同声望")
    @PostMapping("/{userId}/revoke/answer")
    public ApiResponse<Void> revokeAnswerInteractions(@PathVariable Long userId,
                                                     @RequestParam Long answerId,
                                                     @RequestParam int upvoteCount,
                                                     @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("identity", eventId,
                () -> userService.revokeAnswerInteractions(userId, answerId, upvoteCount));
        return ApiResponse.ok();
    }

    @Operation(summary = "授予徽章（幂等）")
    @PostMapping("/{userId}/badges")
    public ApiResponse<Void> awardBadge(@PathVariable Long userId, @RequestParam String badgeCode,
                                        @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("identity", eventId, () -> userService.awardBadge(userId, badgeCode));
        return ApiResponse.ok();
    }

    @Operation(summary = "后台用户分页（治理域代理）")
    @GetMapping("/admin")
    public ApiResponse<PageResult<AdminUserItem>> adminPage(@RequestParam(required = false) String keyword,
                                                           @RequestParam(required = false) String status,
                                                           @RequestParam(defaultValue = "1") int page,
                                                           @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(userService.adminPage(keyword, status, page, pageSize));
    }

    @Operation(summary = "封禁用户（治理域代理）")
    @PostMapping("/{userId}/ban")
    public ApiResponse<AdminUserItem> ban(@PathVariable Long userId,
                                          @RequestParam Long operatorId,
                                          @RequestParam(required = false) Integer days,
                                          @RequestParam(required = false) String reason,
                                          @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        return ApiResponse.ok(inboxGuard.execute("identity", eventId,
                () -> userService.ban(operatorId, userId, days, reason)));
    }

    @Operation(summary = "解封用户（治理域代理）")
    @PostMapping("/{userId}/unban")
    public ApiResponse<AdminUserItem> unban(@PathVariable Long userId, @RequestParam Long operatorId,
                                            @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        return ApiResponse.ok(inboxGuard.execute("identity", eventId,
                () -> userService.unban(operatorId, userId)));
    }

    @Operation(summary = "禁言用户（治理域代理）")
    @PostMapping("/{userId}/mute")
    public ApiResponse<AdminUserItem> mute(@PathVariable Long userId,
                                           @RequestParam Long operatorId,
                                           @RequestParam int days,
                                           @RequestParam(required = false) String reason,
                                           @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        return ApiResponse.ok(inboxGuard.execute("identity", eventId,
                () -> userService.mute(operatorId, userId, days, reason)));
    }

    @Operation(summary = "解除禁言（治理域代理）")
    @PostMapping("/{userId}/unmute")
    public ApiResponse<AdminUserItem> unmute(@PathVariable Long userId, @RequestParam Long operatorId,
                                             @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        return ApiResponse.ok(inboxGuard.execute("identity", eventId,
                () -> userService.unmute(operatorId, userId)));
    }

    @Operation(summary = "角色升降（治理域代理，identity 复核操作者 ADMIN；变更即吊销全部令牌）")
    @PutMapping("/{userId}/role")
    public ApiResponse<AdminUserItem> updateRole(@PathVariable Long userId,
                                                 @RequestParam Long operatorId,
                                                 @RequestParam String role,
                                                 @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        return ApiResponse.ok(inboxGuard.execute("identity", eventId,
                () -> userService.updateRole(operatorId, userId, role)));
    }

    @Operation(summary = "停用账号（治理域代理；DISABLED 不携带任何处罚到期时间）")
    @PostMapping("/{userId}/disable")
    public ApiResponse<AdminUserItem> disableUser(@PathVariable Long userId,
                                                  @RequestParam Long operatorId,
                                                  @RequestParam String reason,
                                                  @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        return ApiResponse.ok(inboxGuard.execute("identity", eventId,
                () -> userService.disableUser(operatorId, userId, reason)));
    }

    @Operation(summary = "启用账号（治理域代理；BANNED 严禁经此路径恢复）")
    @PostMapping("/{userId}/enable")
    public ApiResponse<AdminUserItem> enableUser(@PathVariable Long userId,
                                                 @RequestParam Long operatorId,
                                                 @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        return ApiResponse.ok(inboxGuard.execute("identity", eventId,
                () -> userService.enableUser(operatorId, userId)));
    }

    @Operation(summary = "管理员人工调分（治理域代理；与按 action 的系统调分分路径）")
    @PostMapping("/{userId}/reputation/admin")
    public ApiResponse<AdminReputationAdjustResponse> adjustReputationByAdmin(
            @PathVariable Long userId,
            @RequestParam Long operatorId,
            @RequestParam Integer delta,
            @RequestParam String reason,
            @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        return ApiResponse.ok(inboxGuard.execute("identity", eventId,
                () -> userService.adjustReputationByAdmin(operatorId, userId, delta, reason)));
    }

    /** 枚举名非法属于调用方参数错误，翻译成 10001 而不是 500 */
    private static ReputationAction parseAction(String action) {
        try {
            return ReputationAction.valueOf(action);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "未知的声望动作: " + action);
        }
    }
}
