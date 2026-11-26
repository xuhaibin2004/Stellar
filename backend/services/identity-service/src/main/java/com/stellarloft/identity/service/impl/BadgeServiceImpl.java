package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.vo.BadgeView;
import com.stellarloft.identity.converter.BadgeConverter;
import com.stellarloft.identity.converter.UserBadgeConverter;
import com.stellarloft.identity.entity.Badge;
import com.stellarloft.identity.entity.UserBadge;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.map.BadgeMapper;
import com.stellarloft.identity.map.UserBadgeMapper;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 徽章服务实现。
 *
 * <p>依赖约束：只依赖 BadgeMapper / UserBadgeMapper / UserMapper——<b>禁止</b>依赖 UserService，
 * 否则与 {@code UserServiceImpl → BadgeService} 成环。门面（content / qa 用
 * {@code UserService.evaluateBadges / awardBadge}；关注模块在 user 包内可直接注入本 Service）。
 *
 * <p>幂等两层：授予前先查已拥有，唯一键 uk_user_badge 兜底并发（捕获 DuplicateKeyException 视为已拥有，
 * 不报错）。只增不撤：计数下降 / 内容删除都不收回徽章（代表「曾经达成」）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BadgeServiceImpl implements BadgeService {

    private final BadgeMapper badgeMapper;
    private final UserBadgeMapper userBadgeMapper;
    private final UserMapper userMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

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
        if (userMapper.selectById(userId) == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        // 两次查询 + 内存合并（禁止 N+1）：全部定义（sort_order 升序）+ 该用户的徽章
        List<Badge> definitions = badgeMapper.selectList(new LambdaQueryWrapper<Badge>()
                .orderByAsc(Badge::getSortOrder)
                .orderByAsc(Badge::getId));
        Map<Long, UserBadge> owned = userBadgeMapper.selectList(new LambdaQueryWrapper<UserBadge>()
                        .eq(UserBadge::getUserId, userId))
                .stream()
                .collect(Collectors.toMap(UserBadge::getBadgeId, Function.identity()));
        return definitions.stream()
                .map(badge -> UserBadgeConverter.toView(badge, owned.get(badge.getId())))
                .toList();
    }

    @Override
    public List<BadgeView> listDefinitions() {
        // 徽章图鉴（游客用）：全部定义按 sort_order 升序，earned 恒 false
        return badgeMapper.selectList(new LambdaQueryWrapper<Badge>()
                        .orderByAsc(Badge::getSortOrder)
                        .orderByAsc(Badge::getId))
                .stream()
                .map(BadgeConverter::toView)
                .toList();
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