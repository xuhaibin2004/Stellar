package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.vo.LeaderboardItem;
import com.stellarloft.identity.vo.LeaderboardResponse;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.LeaderboardMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.LeaderboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 排行榜实现。
 *
 * <p>三类计数榜（声望 / 发帖 / 回答）走 MyBatis-Plus 查询：
 * {@code deleted = 0（MP 自动附加）AND status <> 'BANNED' AND 指标 > 0}，按指标降序、id 升序稳定排序。
 * 采纳榜走 {@link LeaderboardMapper} 的一条聚合 SQL（模块边界例外见该 Mapper javadoc）。
 * 只取需要的列，不读 email / phone 等隐私字段。
 *
 * <p>缓存 1 分钟：榜单是「大家都盯着看」的页面，没有缓存时每次刷新都要全表扫一遍；
 * 一分钟的陈旧度对排行榜完全可接受，也比任何一次计数变更的可见延迟短得多。
 */
@Service
@RequiredArgsConstructor
public class LeaderboardServiceImpl implements LeaderboardService {

    private static final String CACHE_KEY_PREFIX = "lb:";
    private static final Duration CACHE_TTL = Duration.ofMinutes(1);

    private final UserMapper userMapper;
    private final LeaderboardMapper leaderboardMapper;
    private final JsonCache cache;

    @Override
    public LeaderboardResponse top(String type, int limit) {
        // null 与空白都按默认值 reputation 处理（与控制器 defaultValue 一致）
        String normalized = type == null ? "" : type.trim().toLowerCase();
        if (normalized.isEmpty()) {
            normalized = "reputation";
        }
        requireSupportedType(normalized);
        String cacheKey = CACHE_KEY_PREFIX + normalized + ":" + limit;
        String finalNormalized = normalized;
        return cache.get(cacheKey, LeaderboardResponse.class)
                .orElseGet(() -> {
                    LeaderboardResponse response = computeTop(finalNormalized, limit);
                    cache.put(cacheKey, response, CACHE_TTL);
                    return response;
                });
    }

    private void requireSupportedType(String normalized) {
        switch (normalized) {
            case "reputation", "posts", "answers", "accepted" -> {
                // 支持的类型，交给下面分派
            }
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "type 仅支持 reputation / posts / answers / accepted");
        }
    }

    private LeaderboardResponse computeTop(String normalized, int limit) {
        return switch (normalized) {
            case "reputation" -> new LeaderboardResponse("reputation", countBoard(User::getReputation, limit));
            case "posts" -> new LeaderboardResponse("posts", countBoard(User::getPostCount, limit));
            case "answers" -> new LeaderboardResponse("answers", countBoard(User::getAnswerCount, limit));
            case "accepted" -> new LeaderboardResponse("accepted", acceptedBoard(limit));
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "type 仅支持 reputation / posts / answers / accepted");
        };
    }

    /** 三类计数榜：排除封禁与指标为 0 的用户；名次在 Java 里按 index + 1 连续编号 */
    private List<LeaderboardItem> countBoard(SFunction<User, Integer> metricColumn, int limit) {
        List<User> users = userMapper.selectList(new LambdaQueryWrapper<User>()
                .select(User::getId, User::getNickname, User::getAvatarUrl, User::getRole,
                        User::getReputation, metricColumn)
                .ne(User::getStatus, User.STATUS_BANNED)
                .gt(metricColumn, 0)
                .orderByDesc(metricColumn)
                .orderByAsc(User::getId)
                .last("LIMIT " + limit));
        return toItems(users, metricColumn);
    }

    private List<LeaderboardItem> toItems(List<User> users, SFunction<User, Integer> metricColumn) {
        List<LeaderboardItem> items = new ArrayList<>(users.size());
        for (int i = 0; i < users.size(); i++) {
            User user = users.get(i);
            ReputationLevel level = ReputationLevel.of(user.getReputation() == null ? 0 : user.getReputation());
            Integer metric = metricColumn.apply(user);
            items.add(new LeaderboardItem(i + 1, user.getId(), user.getNickname(), user.getAvatarUrl(),
                    user.getRole(), level.level(), level.label(), metric == null ? 0 : metric));
        }
        return items;
    }

    /** 采纳榜：聚合 SQL 返回的行（userId / nickname / avatarUrl / role / reputation / metric） */
    private List<LeaderboardItem> acceptedBoard(int limit) {
        List<Map<String, Object>> rows = leaderboardMapper.acceptedTop(limit);
        List<LeaderboardItem> items = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            Integer reputation = asInt(row.get("reputation"));
            ReputationLevel level = ReputationLevel.of(reputation == null ? 0 : reputation);
            items.add(new LeaderboardItem(i + 1, asLong(row.get("userId")), (String) row.get("nickname"),
                    (String) row.get("avatarUrl"), (String) row.get("role"),
                    level.level(), level.label(), asInt(row.get("metric"))));
        }
        return items;
    }

    private static Long asLong(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static Integer asInt(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }
}