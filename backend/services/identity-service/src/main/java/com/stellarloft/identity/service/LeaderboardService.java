package com.stellarloft.identity.service;

import com.stellarloft.identity.vo.LeaderboardResponse;

/**
 * 排行榜（总榜，不衰减、无周榜/月榜；无缓存、不做分页，只取前 N）。
 * 排除封禁用户；指标为 0 的用户不上榜。
 */
public interface LeaderboardService {

    /**
     * 取某类榜单前 N 名。
     *
     * @param type  reputation（默认）/ posts / answers / accepted；非法 → 400/10001
     * @param limit 1-50（由控制器校验），名次从 1 连续（Java 里 index + 1）
     */
    LeaderboardResponse top(String type, int limit);
}