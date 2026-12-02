package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.metrics.BlockMetrics;
import com.stellarloft.identity.api.BlockDirection;
import com.stellarloft.identity.dto.AdminBadgeSaveRequest;
import com.stellarloft.identity.dto.AdminBadgeUpdateRequest;
import com.stellarloft.identity.vo.BadgeAdminItem;
import com.stellarloft.identity.vo.BadgeHolderCount;
import com.stellarloft.identity.vo.BadgeView;
import com.stellarloft.identity.converter.BadgeConverter;
import com.stellarloft.identity.converter.UserBadgeConverter;
import com.stellarloft.identity.entity.Badge;
import com.stellarloft.identity.entity.UserBadge;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.map.BadgeMapper;
import com.stellarloft.identity.map.UserBadgeMapper;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetType;
import com.stellarloft.moderation.api.ReportTargetType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 徽章服务实现。
 *
 * <p>依赖约束：只依赖 BadgeMapper / UserBadgeMapper / UserMapper / BlockService / AuditRecorder——
 * <b>禁止</b>依赖 UserService，否则与 {@code UserServiceImpl → BadgeService} 成环。门面（content / qa 用
 * {@code UserService.evaluateBadges / awardBadge}；关注模块在 user 包内可直接注入本 Service）。
 *
 * <p>幂等两层：授予前先查已拥有，唯一键 uk_user_badge 兜底并发（捕获 DuplicateKeyException 视为已拥有，
 * 不报错）。自动授予「只增不撤」：计数下降 / 内容删除都不收回徽章（代表「曾经达成」）；
 * 误颁 / 作弊徽章由管理员经 {@link #revokeManual} 显式撤销（仅 ADMIN，写治理审计）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BadgeServiceImpl implements BadgeService {

    /** 自定义徽章编码规则：大写字母开头，仅大写字母 / 数字 / 下划线，长度 2-32（与 VARCHAR(32) 对齐） */
    private static final Pattern BADGE_CODE_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_]{1,31}$");

    /** 审计明细里 reason 的长度上限（与 t_moderation_log.detail 截断策略一致，先留量） */
    private static final int MAX_REASON_LENGTH = 255;

    private final BadgeMapper badgeMapper;
    private final UserBadgeMapper userBadgeMapper;
    private final UserMapper userMapper;
    private final BlockService blockService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    /** 后台 CRUD / 手颁回收的治理审计出口（Outbox → governance，写失败随业务事务回滚） */
    private final AuditRecorder auditRecorder;

    @Override
    public void evaluate(Long userId) {
        if (userId == null) {
            return;
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            return;
        }
        // 「用户自身计数类」徽章：先内存汇总达成候选列表，避免对未达标/已拥有项做 N 次单查
        List<String> candidates = collectCandidates(user);
        if (candidates.isEmpty()) {
            return;
        }
        List<Badge> matchedDefinitions = badgeMapper.selectList(new LambdaQueryWrapper<Badge>()
                .in(Badge::getCode, candidates));
        if (matchedDefinitions.isEmpty()) {
            return;
        }
        Set<Long> ownedIds = userBadgeMapper.selectList(new LambdaQueryWrapper<UserBadge>()
                        .eq(UserBadge::getUserId, userId)
                        .select(UserBadge::getBadgeId))
                .stream()
                .map(UserBadge::getBadgeId)
                .collect(Collectors.toSet());
        for (Badge badge : matchedDefinitions) {
            if (!ownedIds.contains(badge.getId())) {
                grantInTransaction(userId, badge);
            }
        }
    }

    @Override
    public boolean award(Long userId, String badgeCode) {
        if (userId == null || badgeCode == null) {
            return false;
        }
        Badge badge = badgeMapper.selectOne(new LambdaQueryWrapper<Badge>().eq(Badge::getCode, badgeCode));
        if (badge == null) {
            // 未知编码（定义与代码不同步）：忽略并告警，不影响主流程
            log.warn("未知徽章编码，忽略授予: userId={}, code={}", userId, badgeCode);
            return false;
        }
        if (owned(userId, badge.getId())) {
            return false;
        }
        return grantInTransaction(userId, badge);
    }

    private List<String> collectCandidates(User user) {
        List<String> candidates = new ArrayList<>(7);
        if (ge(user.getPostCount(), 1)) {
            candidates.add("FIRST_POST");
        }
        if (ge(user.getQuestionCount(), 1)) {
            candidates.add("FIRST_QUESTION");
        }
        if (ge(user.getAnswerCount(), 1)) {
            candidates.add("FIRST_ANSWER");
        }
        if (ge(user.getPostCount(), 10)) {
            candidates.add("POSTS_10");
        }
        if (ge(user.getAnswerCount(), 10)) {
            candidates.add("ANSWERS_10");
        }
        if (ge(user.getFollowerCount(), 10)) {
            candidates.add("FOLLOWERS_10");
        }
        if (ge(user.getReputation(), 500)) {
            candidates.add("REPUTATION_500");
        }
        return candidates;
    }

    /**
     * 写库与发布 {@link BadgeAwardedEvent} 必须包在写事务内：
     * {@code NotificationEventForwarder} 使用 {@code AFTER_COMMIT}，无事务将导致 N7 徽章通知静默丢失。
     */
    private boolean grantInTransaction(Long userId, Badge badge) {
        Boolean granted = transactionTemplate.execute(status -> {
            UserBadge userBadge = new UserBadge();
            userBadge.setUserId(userId);
            userBadge.setBadgeId(badge.getId());
            try {
                userBadgeMapper.insert(userBadge);
            } catch (DuplicateKeyException e) {
                // 并发评估撞唯一键：按已拥有处理，不重复授予、不重复发事件
                log.debug("徽章并发冲突，按已拥有处理: userId={}, code={}", userId, badge.getCode());
                return false;
            }
            eventPublisher.publishEvent(
                    new BadgeAwardedEvent(userId, badge.getCode(), badge.getName(), badge.getIcon()));
            log.info("徽章授予: userId={}, code={}", userId, badge.getCode());
            return true;
        });
        return Boolean.TRUE.equals(granted);
    }

    @Override
    public List<BadgeView> listWithOwnership(Long userId) {
        return listWithOwnership(userId, null);
    }

    @Override
    public List<BadgeView> listWithOwnership(Long userId, Long viewerId) {
        if (userMapper.selectById(userId) == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        if (viewerId != null && !viewerId.equals(userId)) {
            BlockDirection direction = blockService.checkDirection(viewerId, userId);
            if (direction != BlockDirection.NONE) {
                BlockMetrics.recordIntercepted("identity", "badges", direction);
                throw new BizException(ErrorCode.FORBIDDEN, "对方已限制查看徽章墙");
            }
        }
        // 两次查询 + 内存合并（禁止 N+1）：启用定义（sort_order 升序）+ 该用户的徽章
        List<Badge> definitions = badgeMapper.selectList(new LambdaQueryWrapper<Badge>()
                .eq(Badge::getIsActive, 1)
                .orderByAsc(Badge::getSortOrder)
                .orderByAsc(Badge::getId));
        Map<Long, UserBadge> owned = userBadgeMapper.selectList(new LambdaQueryWrapper<UserBadge>()
                        .eq(UserBadge::getUserId, userId))
                .stream()
                .collect(Collectors.toMap(UserBadge::getBadgeId, Function.identity()));
        List<BadgeView> views = new ArrayList<>(definitions.size());
        Set<Long> covered = new HashSet<>();
        for (Badge badge : definitions) {
            views.add(UserBadgeConverter.toView(badge, owned.get(badge.getId())));
            covered.add(badge.getId());
        }
        // 并集语义：停用的旧活动徽章对已持有者仍作纪念展示（earned=true），未获得者不再看到灰色占位。
        // 逻辑删的徽章理论不可能出现在 owned 里（有持有者禁删），selectBatchIds 的 @TableLogic 兜底过滤。
        if (!owned.isEmpty()) {
            List<Badge> historical = badgeMapper.selectBatchIds(owned.keySet());
            historical.stream()
                    .filter(badge -> !covered.contains(badge.getId()))
                    .sorted(java.util.Comparator.comparing(Badge::getSortOrder,
                                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                            .thenComparing(Badge::getId))
                    .forEach(badge -> views.add(UserBadgeConverter.toView(badge, owned.get(badge.getId()))));
        }
        return views;
    }

    @Override
    public List<BadgeView> listDefinitions() {
        // 徽章图鉴（游客用）：只展示启用的定义（@TableLogic 自动过滤逻辑删），earned 恒 false
        return badgeMapper.selectList(new LambdaQueryWrapper<Badge>()
                        .eq(Badge::getIsActive, 1)
                        .orderByAsc(Badge::getSortOrder)
                        .orderByAsc(Badge::getId))
                .stream()
                .map(BadgeConverter::toView)
                .toList();
    }

    // ===== 后台 CRUD 与人工颁撤（仅 ADMIN，V48 起） =====

    @Override
    public List<BadgeAdminItem> listAllForAdmin() {
        // 一次 GROUP BY 组装全部持有人数（禁 N+1）；含停用徽章（@TableLogic 过滤逻辑删）
        Map<Long, Integer> holders = userBadgeMapper.countHoldersByBadge().stream()
                .collect(Collectors.toMap(BadgeHolderCount::getBadgeId,
                        count -> count.getHolders() == null ? 0 : count.getHolders().intValue()));
        return badgeMapper.selectList(new LambdaQueryWrapper<Badge>()
                        .orderByAsc(Badge::getSortOrder)
                        .orderByAsc(Badge::getId))
                .stream()
                .map(badge -> BadgeConverter.toAdminItem(badge, holders.getOrDefault(badge.getId(), 0)))
                .toList();
    }

    @Override
    @Transactional
    public BadgeAdminItem createBadge(Long operatorId, AdminBadgeSaveRequest request) {
        String code = request.code() == null ? "" : request.code().trim();
        if (!BADGE_CODE_PATTERN.matcher(code).matches()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "徽章编码须以大写字母开头，仅含大写字母 / 数字 / 下划线，长度 2-32");
        }
        String name = requireText(request.name(), 32, "徽章名称");
        String description = requireText(request.description(), 200, "徽章说明");
        String icon = requireText(request.icon(), 16, "徽章图标");
        int sortOrder = request.sortOrder() == null ? 0 : request.sortOrder();
        if (sortOrder < 0) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "展示序号不能为负");
        }
        boolean active = request.isActive() == null || request.isActive();
        Badge badge = new Badge();
        badge.setCode(code);
        badge.setName(name);
        badge.setDescription(description);
        badge.setIcon(icon);
        badge.setSortOrder(sortOrder);
        // is_system 恒 0：系统内置徽章只能由迁移种子产生（自动发奖代码硬编码依赖其 code）
        badge.setIsSystem(0);
        badge.setIsActive(active ? 1 : 0);
        try {
            badgeMapper.insert(badge);
        } catch (DuplicateKeyException e) {
            // uk_code 在 @TableLogic 逻辑删下仍全局唯一：code 一经创建永久占坑（含已删除徽章）
            throw new BizException(ErrorCode.DUPLICATE_RESOURCE,
                    "徽章编码已存在（编码一经创建永久占用，含已删除徽章）");
        }
        auditRecorder.record(operatorId, ModerationAction.BADGE_CREATE, ModerationTargetType.BADGE,
                badge.getId(), "code=" + code + ", name=" + name + ", sortOrder=" + sortOrder
                        + ", active=" + active);
        log.info("管理员新建徽章: operatorId={}, code={}, id={}", operatorId, code, badge.getId());
        return BadgeConverter.toAdminItem(badge, 0);
    }

    @Override
    @Transactional
    public BadgeAdminItem updateBadge(Long operatorId, Long badgeId, AdminBadgeUpdateRequest request) {
        Badge before = requireBadge(badgeId);
        String name = requireText(request.name(), 32, "徽章名称");
        String description = requireText(request.description(), 200, "徽章说明");
        String icon = requireText(request.icon(), 16, "徽章图标");
        int sortOrder = request.sortOrder() == null ? before.getSortOrder() : request.sortOrder();
        if (sortOrder < 0) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "展示序号不能为负");
        }
        boolean targetActive = request.isActive() == null || request.isActive();
        if (isSystem(before) && !targetActive) {
            // 系统徽章被 collectCandidates / content 模块硬编码依赖，停用会让自动发奖静默失效
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "系统内置徽章不可停用（自动发奖规则会失效）");
        }
        // 更新集显式排除 code（编码是程序判定键，创建后只读）
        badgeMapper.update(null, new LambdaUpdateWrapper<Badge>()
                .eq(Badge::getId, badgeId)
                .set(Badge::getName, name)
                .set(Badge::getDescription, description)
                .set(Badge::getIcon, icon)
                .set(Badge::getSortOrder, sortOrder)
                .set(Badge::getIsActive, targetActive ? 1 : 0));
        String changes = diff("name", before.getName(), name)
                + diff("icon", before.getIcon(), icon)
                + diff("sortOrder", before.getSortOrder(), sortOrder)
                + diff("active", isActive(before) ? 1 : 0, targetActive ? 1 : 0);
        auditRecorder.record(operatorId, ModerationAction.BADGE_UPDATE, ModerationTargetType.BADGE,
                badgeId, "code=" + before.getCode() + (changes.isEmpty() ? ", no change" : changes));
        log.info("管理员修改徽章: operatorId={}, code={}, id={}", operatorId, before.getCode(), badgeId);
        return BadgeConverter.toAdminItem(requireBadge(badgeId),
                (int) userBadgeMapper.countHolders(badgeId));
    }

    @Override
    @Transactional
    public void deleteBadge(Long operatorId, Long badgeId) {
        Badge badge = requireBadge(badgeId);
        if (isSystem(badge)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "系统内置徽章禁止删除");
        }
        if (userBadgeMapper.countHolders(badgeId) > 0) {
            // 只增不撤语义下持有记录代表「曾经达成」：有持有者只能停用（保留徽章墙纪念展示）
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "已有用户获得该徽章，请改为停用");
        }
        // @TableLogic → UPDATE deleted=1；uk_code 仍占坑，故未持有过的自定义徽章才允许走到这里
        badgeMapper.deleteById(badgeId);
        auditRecorder.record(operatorId, ModerationAction.BADGE_DELETE, ModerationTargetType.BADGE,
                badgeId, "code=" + badge.getCode());
        log.info("管理员删除徽章: operatorId={}, code={}, id={}", operatorId, badge.getCode(), badgeId);
    }

    @Override
    @Transactional
    public boolean grantManual(Long operatorId, Long userId, String badgeCode, String reason) {
        if (userMapper.selectById(userId) == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        Badge badge = requireBadgeByCode(badgeCode);
        if (!isActive(badge)) {
            // 停用徽章禁止新授予（防止「已下线的活动徽章」经后台绕过下线语义）
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "徽章已停用，不可新授予");
        }
        boolean granted = grantInTransaction(userId, badge);
        String trimmedReason = reason == null ? "" : reason.trim();
        auditRecorder.record(operatorId, ModerationAction.BADGE_GRANT, ReportTargetType.USER, userId,
                "code=" + badge.getCode() + (granted ? "" : "（已持有，幂等未重复授予）")
                        + (trimmedReason.isEmpty() ? "" : "：" + trimmedReason));
        log.info("管理员手动授予徽章: operatorId={}, userId={}, code={}, granted={}",
                operatorId, userId, badge.getCode(), granted);
        return granted;
    }

    @Override
    @Transactional
    public void revokeManual(Long operatorId, Long userId, String badgeCode, String reason) {
        if (userMapper.selectById(userId) == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        Badge badge = requireBadgeByCode(badgeCode);
        UserBadge held = userBadgeMapper.selectOne(new LambdaQueryWrapper<UserBadge>()
                .eq(UserBadge::getUserId, userId)
                .eq(UserBadge::getBadgeId, badge.getId()));
        if (held == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "该用户未持有此徽章");
        }
        // 物理删持有行（t_user_badge 无逻辑删列）：撤销后徽章墙立即消失，重新授予可再次获得
        userBadgeMapper.deleteById(held.getId());
        String trimmedReason = reason == null ? "" : reason.trim();
        auditRecorder.record(operatorId, ModerationAction.BADGE_REVOKE, ReportTargetType.USER, userId,
                "code=" + badge.getCode() + (trimmedReason.isEmpty() ? "" : "：" + trimmedReason));
        log.info("管理员撤销徽章: operatorId={}, userId={}, code={}", operatorId, userId, badge.getCode());
    }

    /** 后台徽章存在性守卫：@TableLogic 自动过滤已删行，不存在 → 20004 */
    private Badge requireBadge(Long badgeId) {
        return Optional.ofNullable(badgeMapper.selectById(badgeId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "徽章不存在"));
    }

    /** 按 code 取徽章（手动颁撤用）；不存在 → 20004 */
    private Badge requireBadgeByCode(String badgeCode) {
        String normalized = badgeCode == null ? "" : badgeCode.trim();
        Badge badge = badgeMapper.selectOne(new LambdaQueryWrapper<Badge>().eq(Badge::getCode, normalized));
        if (badge == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "徽章不存在");
        }
        return badge;
    }

    private boolean isSystem(Badge badge) {
        return badge.getIsSystem() != null && badge.getIsSystem() == 1;
    }

    private boolean isActive(Badge badge) {
        return badge.getIsActive() == null || badge.getIsActive() == 1;
    }

    /** trim 后 1-max 字符的文本字段校验（与表列宽对齐） */
    private static String requireText(String raw, int max, String label) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > max) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, label + "须为 1-" + max + " 个字符");
        }
        return trimmed;
    }

    /** 审计明细的差异片段：值变化时输出 {@code ", field: before -> after"} */
    private static String diff(String field, Object before, Object after) {
        return java.util.Objects.equals(before, after) ? "" : ", " + field + ": " + before + " -> " + after;
    }

    private boolean owned(Long userId, Long badgeId) {
        return userBadgeMapper.selectCount(new LambdaQueryWrapper<UserBadge>()
                .eq(UserBadge::getUserId, userId)
                .eq(UserBadge::getBadgeId, badgeId)) > 0;
    }

    private static boolean ge(Integer value, int threshold) {
        return value != null && value >= threshold;
    }
}
